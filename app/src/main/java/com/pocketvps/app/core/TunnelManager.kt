package com.pocketvps.app.core

import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.ShellResult
import com.pocketvps.app.model.TunnelMode
import com.pocketvps.app.model.TunnelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TunnelManager(
    private val chroot: ChrootManager,
    private val prefs: VpsPrefs,
    private val logs: LogStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunnelJob: Job? = null

    private val _state = MutableStateFlow(TunnelState(targetUrl = prefs.tunnelTargetUrl))
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    suspend fun installCloudflared(onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            onLine("==> [1/3] Memastikan chroot ter-mount...")
            val mountRes = chroot.mount(onLine)
            if (!mountRes.isSuccess) return@withContext mountRes
            val arch = chroot.detectCloudflaredArch()
            val url = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-$arch"
            logs.info(TAG, "Memasang cloudflared ($arch) di dalam chroot...")
            val cmd = """
                set -e
                echo "==> [2/3] Menyiapkan curl & ca-certificates..."
                if command -v apk >/dev/null 2>&1; then
                    apk update --no-progress >/dev/null 2>&1 || true
                    apk add --no-cache --no-progress ca-certificates curl wget || true
                fi
                if command -v cloudflared >/dev/null 2>&1; then
                    echo "OK: cloudflared sudah terpasang:"
                    cloudflared --version
                    exit 0
                fi
                echo "==> [3/3] Mengunduh cloudflared-linux-$arch dari GitHub Releases..."
                if command -v curl >/dev/null 2>&1; then
                    curl -fSL --show-error --retry 2 -o /usr/local/bin/cloudflared ${RootShell.shellQuote(url)}
                else
                    wget -O /usr/local/bin/cloudflared ${RootShell.shellQuote(url)}
                fi
                chmod +x /usr/local/bin/cloudflared
                echo "Memverifikasi binary cloudflared..."
                /usr/local/bin/cloudflared --version
                echo "OK: cloudflared berhasil dipasang!"
            """.trimIndent()
            val res = chroot.execInChroot(cmd, timeoutSec = 240, onLine = onLine)
            if (res.isSuccess) {
                logs.ok(TAG, "cloudflared terpasang: ${res.stdout.trim()}")
            } else {
                onLine("ERROR: Gagal memasang cloudflared (exit ${res.exitCode})")
                logs.error(TAG, "Gagal pasang cloudflared: ${res.combined.takeLast(250)}")
            }
            res
        }

    fun startQuickTunnel(targetUrl: String = prefs.tunnelTargetUrl) {
        stopTunnel()
        prefs.tunnelTargetUrl = targetUrl
        _state.value = _state.value.copy(
            running = true,
            mode = TunnelMode.QUICK,
            targetUrl = targetUrl,
            publicUrl = "",
            statusText = "Menghubungkan Quick Tunnel...",
        )
        logs.info(TAG, "Memulai Cloudflare Quick Tunnel -> $targetUrl")

        tunnelJob = scope.launch {
            val mountRes = chroot.mount()
            if (!mountRes.isSuccess) {
                _state.value = _state.value.copy(running = false, statusText = "Gagal mount chroot")
                return@launch
            }
            val cmd = """
                BIN=$(command -v cloudflared || echo /usr/local/bin/cloudflared)
                if [ ! -x "${'$'}BIN" ]; then
                    echo "cloudflared belum terpasang" >&2
                    exit 127
                fi
                exec "${'$'}BIN" tunnel --no-autoupdate --url ${RootShell.shellQuote(targetUrl)}
            """.trimIndent()
            val res = chroot.execInChroot(cmd, timeoutSec = 86_400) { line ->
                val url = parseTryCloudflareUrl(line)
                if (url != null) {
                    _state.value = _state.value.copy(
                        running = true,
                        publicUrl = url,
                        statusText = "Online (HTTPS publik aktif)",
                    )
                    logs.ok(TAG, "Cloudflare Tunnel aktif: $url")
                } else if (line.contains("ERR", ignoreCase = true) || line.contains("failed", ignoreCase = true)) {
                    logs.warn(TAG, line.take(200))
                }
            }
            if (_state.value.running) {
                _state.value = _state.value.copy(
                    running = false,
                    statusText = if (res.exitCode == 127) "cloudflared belum terpasang" else "Terputus (exit ${res.exitCode})",
                )
            }
        }
    }

    fun startNamedTunnel(token: String) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            _state.value = _state.value.copy(statusText = "Token Cloudflare kosong")
            return
        }
        stopTunnel()
        prefs.cloudflareToken = cleanToken
        _state.value = _state.value.copy(
            running = true,
            mode = TunnelMode.NAMED,
            publicUrl = "",
            statusText = "Menghubungkan Named Tunnel...",
        )
        logs.info(TAG, "Memulai Cloudflare Named Tunnel...")

        tunnelJob = scope.launch {
            val mountRes = chroot.mount()
            if (!mountRes.isSuccess) {
                _state.value = _state.value.copy(running = false, statusText = "Gagal mount chroot")
                return@launch
            }
            val cmd = """
                BIN=$(command -v cloudflared || echo /usr/local/bin/cloudflared)
                if [ ! -x "${'$'}BIN" ]; then
                    echo "cloudflared belum terpasang" >&2
                    exit 127
                fi
                exec "${'$'}BIN" tunnel --no-autoupdate run --token ${RootShell.shellQuote(cleanToken)}
            """.trimIndent()
            val res = chroot.execInChroot(cmd, timeoutSec = 86_400) { line ->
                if (line.contains("Registered tunnel connection", ignoreCase = true)) {
                    _state.value = _state.value.copy(
                        running = true,
                        statusText = "Terhubung ke Cloudflare Edge",
                    )
                    logs.ok(TAG, "Named Tunnel terhubung ke Cloudflare Edge")
                } else if (line.contains("ERR", ignoreCase = true)) {
                    logs.warn(TAG, line.take(200))
                }
            }
            if (_state.value.running) {
                _state.value = _state.value.copy(
                    running = false,
                    statusText = if (res.exitCode == 127) "cloudflared belum terpasang" else "Terputus (exit ${res.exitCode})",
                )
            }
        }
    }

    fun stopTunnel() {
        tunnelJob?.cancel()
        tunnelJob = null
        scope.launch {
            RootShell.exec("pkill -f 'cloudflared tunnel' 2>/dev/null || true", timeoutSec = 10)
        }
        if (_state.value.running || _state.value.publicUrl.isNotEmpty()) {
            logs.info(TAG, "Cloudflare Tunnel dihentikan")
        }
        _state.value = _state.value.copy(
            running = false,
            publicUrl = "",
            statusText = "Nonaktif",
        )
    }

    suspend fun refreshExtraAgents() = withContext(Dispatchers.IO) {
        val check = RootShell.exec(
            """
                TS=0
                TS_IP=""
                if pm list packages 2>/dev/null | grep -q 'com.tailscale.ipn'; then TS=1; fi
                if command -v tailscale >/dev/null 2>&1; then TS=1; TS_IP=$(tailscale ip -4 2>/dev/null | head -n1); fi
                if [ -x ${RootShell.shellQuote(ChrootManager.ROOTFS_DIR)}/usr/bin/tailscale ]; then TS=1; fi
                NG=0
                if [ -x ${RootShell.shellQuote(ChrootManager.ROOTFS_DIR)}/usr/local/bin/ngrok ] || [ -x ${RootShell.shellQuote(ChrootManager.ROOTFS_DIR)}/usr/bin/ngrok ]; then NG=1; fi
                echo "TS=${'$'}TS"
                echo "TS_IP=${'$'}TS_IP"
                echo "NG=${'$'}NG"
            """.trimIndent(),
            timeoutSec = 10,
        )
        val map = check.stdout.lineSequence()
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to it.substring(i + 1).trim()
            }
            .toMap()
        _state.value = _state.value.copy(
            tailscaleInstalled = map["TS"] == "1",
            tailscaleIp = map["TS_IP"].orEmpty(),
            ngrokInstalled = map["NG"] == "1",
        )
    }

    companion object {
        const val TAG = "Tunnel"
        private val TRY_CF_REGEX = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com", RegexOption.IGNORE_CASE)

        fun parseTryCloudflareUrl(logLine: String): String? {
            return TRY_CF_REGEX.find(logLine)?.value
        }
    }
}
