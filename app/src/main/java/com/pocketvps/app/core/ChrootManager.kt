package com.pocketvps.app.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.AlpineReleaseInfo
import com.pocketvps.app.model.PackageStack
import com.pocketvps.app.model.RootfsInfo
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class ChrootManager(
    private val context: Context,
    private val prefs: VpsPrefs,
    private val logs: LogStore,
) {

    fun detectAlpineArch(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return mapAbiToAlpineArch(abi)
    }

    fun detectCloudflaredArch(): String {
        return when (detectAlpineArch()) {
            "aarch64" -> "arm64"
            "armv7", "armhf" -> "arm"
            "x86_64" -> "amd64"
            "x86" -> "386"
            else -> "arm64"
        }
    }

    suspend fun inspectStatus(busyboxPath: String = ""): RootfsInfo = withContext(Dispatchers.IO) {
        val check = RootShell.exec(
            command = """
                ROOTFS=${RootShell.shellQuote(ROOTFS_DIR)}
                if [ -d "${'$'}ROOTFS/bin" ] && ( [ -e "${'$'}ROOTFS/etc/os-release" ] || [ -e "${'$'}ROOTFS/etc/alpine-release" ] ); then
                    echo "INSTALLED=1"
                else
                    echo "INSTALLED=0"
                fi
                if grep -q " ${'$'}ROOTFS/proc " /proc/mounts 2>/dev/null; then
                    echo "MOUNTED=1"
                else
                    echo "MOUNTED=0"
                fi
                if [ -f "${'$'}ROOTFS/etc/os-release" ]; then
                    grep '^PRETTY_NAME=' "${'$'}ROOTFS/etc/os-release" | head -n1 | cut -d= -f2- | tr -d '"' | sed 's/^/DISTRO=/'
                elif [ -f "${'$'}ROOTFS/etc/alpine-release" ]; then
                    echo "DISTRO=Alpine Linux $(cat "${'$'}ROOTFS/etc/alpine-release")"
                fi
                if [ -x "${'$'}ROOTFS/usr/sbin/sshd" ]; then echo "SSH_BIN=1"; else echo "SSH_BIN=0"; fi
                if [ -x "${'$'}ROOTFS/usr/local/bin/cloudflared" ] || [ -x "${'$'}ROOTFS/usr/bin/cloudflared" ]; then echo "CFD_BIN=1"; else echo "CFD_BIN=0"; fi
                SSHPID=""
                if [ -f "${'$'}ROOTFS/run/sshd.pid" ]; then
                    P=$(cat "${'$'}ROOTFS/run/sshd.pid" 2>/dev/null)
                    if [ -n "${'$'}P" ] && kill -0 "${'$'}P" 2>/dev/null; then SSHPID="${'$'}P"; fi
                fi
                if [ -z "${'$'}SSHPID" ]; then
                    for d in /proc/[0-9]*; do
                        r=$(readlink "${'$'}d/root" 2>/dev/null)
                        if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                            c=$(tr '\0' ' ' < "${'$'}d/cmdline" 2>/dev/null)
                            case "${'$'}c" in *sshd*) SSHPID="${'$'}{d#/proc/}"; break;; esac
                        fi
                    done
                fi
                echo "SSH_PID=${'$'}SSHPID"
                NGINX=0
                for d in /proc/[0-9]*; do
                    r=$(readlink "${'$'}d/root" 2>/dev/null)
                    if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                        c=$(tr '\0' ' ' < "${'$'}d/cmdline" 2>/dev/null)
                        case "${'$'}c" in *nginx*) NGINX=1; break;; esac
                    fi
                done
                echo "NGINX=${'$'}NGINX"
                if [ -d "${'$'}ROOTFS" ]; then
                    du -sm "${'$'}ROOTFS" 2>/dev/null | awk '{print "SIZE_MB=" ${'$'}1}'
                fi
            """.trimIndent(),
            timeoutSec = 20,
        )

        val map = parseKeyValues(check.stdout)
        RootfsInfo(
            installed = map["INSTALLED"] == "1",
            mounted = map["MOUNTED"] == "1",
            distro = map["DISTRO"].orEmpty().ifBlank {
                if (map["INSTALLED"] == "1") "Linux Chroot" else "Belum terpasang"
            },
            arch = detectAlpineArch(),
            path = ROOTFS_DIR,
            sizeMb = map["SIZE_MB"]?.toLongOrNull() ?: 0L,
            sshInstalled = map["SSH_BIN"] == "1",
            sshRunning = !map["SSH_PID"].isNullOrBlank(),
            sshPid = map["SSH_PID"]?.toIntOrNull(),
            nginxRunning = map["NGINX"] == "1",
            cloudflaredInstalled = map["CFD_BIN"] == "1",
        )
    }

    suspend fun fetchLatestAlpineRelease(arch: String = detectAlpineArch()): AlpineReleaseInfo =
        withContext(Dispatchers.IO) {
            val yamlUrl = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch/latest-releases.yaml"
            val conn = (URL(yamlUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode} saat mengambil daftar Alpine Linux")
                }
                val yamlText = conn.inputStream.bufferedReader().use { it.readText() }
                parseAlpineMiniRootfsYaml(yamlText, arch)
                    ?: throw IllegalStateException("Entry alpine-minirootfs untuk arch $arch tidak ditemukan")
            } finally {
                conn.disconnect()
            }
        }

    suspend fun installAlpineLatest(
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        try {
            val arch = detectAlpineArch()
            onProgress(0.05f, "Mencari rilis Alpine Linux terbaru ($arch)...")
            onLine("==> [1/4] Mengambil metadata Alpine Linux ($arch)...")
            val release = fetchLatestAlpineRelease(arch)
            onLine("OK: Ditemukan Alpine ${release.version} (${release.sizeBytes / 1024} KB)")
            logs.info(TAG, "Ditemukan Alpine ${release.version} (${release.sizeBytes / 1024} KB)")

            val cacheFile = File(context.cacheDir, release.fileName)
            onLine("==> [2/4] Mengunduh ${release.downloadUrl}")
            var lastReportedPct = -10
            downloadWithSha256(
                urlStr = release.downloadUrl,
                dest = cacheFile,
                expectedSize = release.sizeBytes,
                expectedSha256 = release.sha256,
                onProgress = { p ->
                    val pct = (p * 100).toInt()
                    onProgress(0.05f + p * 0.55f, "Mengunduh ${release.fileName} ($pct%)")
                    if (pct >= lastReportedPct + 25 || pct == 100) {
                        lastReportedPct = pct
                        onLine("Download: $pct%")
                    }
                },
            )
            onLine("OK: Checksum SHA-256 terverifikasi")
            logs.ok(TAG, "Unduhan selesai & checksum SHA-256 terverifikasi")

            onProgress(0.65f, "Mengekstrak rootfs ke $ROOTFS_DIR...")
            onLine("==> [3/4] Mengekstrak rootfs ke $ROOTFS_DIR...")
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, onLine)
            cacheFile.delete()
            if (!result.isSuccess) {
                onLine("ERROR: Gagal ekstrak rootfs: ${result.combined}")
                logs.error(TAG, "Gagal ekstrak rootfs: ${result.combined}")
                return@withContext result
            }

            onProgress(0.90f, "Konfigurasi DNS, hosts, repository main+community...")
            onLine("==> [4/4] Konfigurasi DNS, hosts, grup jaringan Android & repository Alpine...")
            configureBaseSystem()
            onProgress(1.0f, "Alpine Linux ${release.version} siap digunakan!")
            onLine("OK: Alpine Linux ${release.version} terpasang!")
            logs.ok(TAG, "Alpine Linux ${release.version} berhasil dipasang")
            ShellResult(0, "Alpine Linux ${release.version} terpasang di $ROOTFS_DIR", "")
        } catch (e: Exception) {
            onLine("ERROR: ${e.message ?: "Gagal memasang Alpine Linux"}")
            logs.error(TAG, "Gagal memasang Alpine: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal memasang Alpine Linux")
        }
    }

    suspend fun installFromCustomUrl(
        urlStr: String,
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        try {
            val trimmed = urlStr.trim()
            if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
                onLine("ERROR: URL harus diawali http:// atau https://")
                return@withContext ShellResult(-1, "", "URL harus diawali http:// atau https://")
            }
            val fileName = trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "custom-rootfs.tar.gz" }
            val cacheFile = File(context.cacheDir, fileName)
            onLine("==> [1/3] Mengunduh $trimmed")
            var lastPct = -10
            downloadWithSha256(
                urlStr = trimmed,
                dest = cacheFile,
                expectedSize = 0L,
                expectedSha256 = "",
                onProgress = { p ->
                    val pct = (p * 100).toInt()
                    onProgress(p * 0.6f, "Mengunduh rootfs ($pct%)")
                    if (pct >= lastPct + 25 || pct == 100) {
                        lastPct = pct
                        onLine("Download: $pct%")
                    }
                },
            )
            onProgress(0.7f, "Mengekstrak $fileName...")
            onLine("==> [2/3] Mengekstrak $fileName...")
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, onLine)
            cacheFile.delete()
            if (result.isSuccess) {
                onLine("==> [3/3] Konfigurasi dasar sistem...")
                configureBaseSystem()
                onProgress(1.0f, "Rootfs custom siap!")
                onLine("OK: Custom rootfs berhasil dipasang")
                logs.ok(TAG, "Custom rootfs berhasil dipasang")
            }
            result
        } catch (e: Exception) {
            onLine("ERROR: ${e.message}")
            logs.error(TAG, "Gagal unduh custom rootfs: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal mengunduh rootfs")
        }
    }

    suspend fun importLocalTarball(
        uri: Uri,
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        try {
            onProgress(0.1f, "Menyalin file rootfs ke cache...")
            onLine("==> [1/3] Menyalin file rootfs lokal ke cache...")
            val cacheFile = File(context.cacheDir, "imported-rootfs.tar.gz")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cacheFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: run {
                onLine("ERROR: Tidak bisa membaca file yang dipilih")
                return@withContext ShellResult(-1, "", "Tidak bisa membaca file yang dipilih")
            }

            onProgress(0.55f, "Mengekstrak rootfs...")
            onLine("==> [2/3] Mengekstrak arsip (${cacheFile.length() / 1024} KB)...")
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, onLine)
            cacheFile.delete()
            if (result.isSuccess) {
                onLine("==> [3/3] Konfigurasi dasar sistem...")
                configureBaseSystem()
                onProgress(1.0f, "Rootfs lokal berhasil diimpor!")
                onLine("OK: Rootfs lokal berhasil diimpor")
                logs.ok(TAG, "Rootfs lokal berhasil diimpor")
            }
            result
        } catch (e: Exception) {
            onLine("ERROR: ${e.message}")
            logs.error(TAG, "Gagal impor tarball: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal mengimpor tarball")
        }
    }

    private suspend fun extractTarballToRootfs(
        archivePath: String,
        busyboxPath: String,
        onLine: (String) -> Unit = {},
    ): ShellResult {
        unmount()
        val tarBin = if (busyboxPath.isNotBlank()) "${RootShell.shellQuote(busyboxPath)} tar" else "tar"
        val lower = archivePath.lowercase()
        val extractFlags = when {
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> "-xJf"
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> "-xjf"
            lower.endsWith(".tar") -> "-xf"
            else -> "-xzf"
        }
        val script = """
            set -e
            mkdir -p ${RootShell.shellQuote(BASE_DIR)} ${RootShell.shellQuote(ROOTFS_DIR)}
            chmod 755 ${RootShell.shellQuote(BASE_DIR)} ${RootShell.shellQuote(ROOTFS_DIR)}
            echo "Menjalankan: $tarBin $extractFlags ..."
            $tarBin $extractFlags ${RootShell.shellQuote(archivePath)} -C ${RootShell.shellQuote(ROOTFS_DIR)} 2>&1 || \
                tar $extractFlags ${RootShell.shellQuote(archivePath)} -C ${RootShell.shellQuote(ROOTFS_DIR)} 2>&1
            mkdir -p ${RootShell.shellQuote(ROOTFS_DIR)}/proc \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/sys \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/dev/pts \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/dev/shm \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/tmp \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/var/tmp \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/var/cache/apk \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/run/sshd \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/run/nginx \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/etc/pocketvps \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/mnt/sdcard \
                     ${RootShell.shellQuote(ROOTFS_DIR)}/var/www/html
            chmod 1777 ${RootShell.shellQuote(ROOTFS_DIR)}/tmp \
                       ${RootShell.shellQuote(ROOTFS_DIR)}/var/tmp \
                       ${RootShell.shellQuote(ROOTFS_DIR)}/dev/shm
            chmod 755 ${RootShell.shellQuote(ROOTFS_DIR)}
            echo "Ekstraksi selesai."
        """.trimIndent()
        return RootShell.execStreaming(script, timeoutSec = 300, onLine = onLine)
    }

    private suspend fun configureBaseSystem() {
        val script = """
            ROOTFS=${RootShell.shellQuote(ROOTFS_DIR)}
            mkdir -p "${'$'}ROOTFS/etc" "${'$'}ROOTFS/etc/pocketvps" "${'$'}ROOTFS/etc/apk"
            cat > "${'$'}ROOTFS/etc/resolv.conf" <<'EOF'
nameserver 1.1.1.1
nameserver 8.8.8.8
nameserver 9.9.9.9
EOF
            chmod 644 "${'$'}ROOTFS/etc/resolv.conf"
            cat > "${'$'}ROOTFS/etc/hosts" <<'EOF'
127.0.0.1 localhost pocketvps
::1       localhost pocketvps
EOF
            echo "pocketvps" > "${'$'}ROOTFS/etc/hostname"
            if [ -f "${'$'}ROOTFS/etc/alpine-release" ]; then
                VER=$(cat "${'$'}ROOTFS/etc/alpine-release" | tr -d '[:space:]')
                BRANCH="v$(echo "${'$'}VER" | cut -d. -f1,2)"
                cat > "${'$'}ROOTFS/etc/apk/repositories" <<EOF
http://dl-cdn.alpinelinux.org/alpine/${'$'}BRANCH/main
http://dl-cdn.alpinelinux.org/alpine/${'$'}BRANCH/community
EOF
            fi
            if [ -f "${'$'}ROOTFS/etc/group" ]; then
                grep -q ':3003:' "${'$'}ROOTFS/etc/group" || echo "aid_inet:x:3003:root" >> "${'$'}ROOTFS/etc/group"
                grep -q ':3004:' "${'$'}ROOTFS/etc/group" || echo "aid_net_raw:x:3004:root" >> "${'$'}ROOTFS/etc/group"
                grep -q ':3005:' "${'$'}ROOTFS/etc/group" || echo "aid_net_admin:x:3005:root" >> "${'$'}ROOTFS/etc/group"
            fi
            if [ ! -f "${'$'}ROOTFS/etc/pocketvps/services.sh" ]; then
                cat > "${'$'}ROOTFS/etc/pocketvps/services.sh" <<'EOF'
#!/bin/sh
# Custom startup script PocketVPS — dijalankan otomatis setelah rootfs di-mount.
# Contoh:
# /usr/sbin/nginx 2>/dev/null || true
EOF
                chmod 755 "${'$'}ROOTFS/etc/pocketvps/services.sh"
            fi
            if [ ! -f "${'$'}ROOTFS/var/www/html/index.html" ]; then
                mkdir -p "${'$'}ROOTFS/var/www/html"
                echo "<h1>PocketVPS Linux Chroot Aktif!</h1>" > "${'$'}ROOTFS/var/www/html/index.html"
            fi
        """.trimIndent()
        RootShell.exec(script, timeoutSec = 30)
    }

    suspend fun mount(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val bindSdcard = prefs.bindSdcard
        val script = """
            set -e
            ROOTFS=${RootShell.shellQuote(ROOTFS_DIR)}
            if [ ! -d "${'$'}ROOTFS/bin" ]; then
                echo "ERROR: Rootfs belum terpasang di ${'$'}ROOTFS" >&2
                exit 1
            fi
            # Bind rootfs to itself and allow exec/suid/dev if kernel permits
            if ! grep -q " ${'$'}ROOTFS " /proc/mounts 2>/dev/null; then
                mount --bind "${'$'}ROOTFS" "${'$'}ROOTFS" 2>/dev/null || true
                mount -o remount,exec,suid,dev "${'$'}ROOTFS" 2>/dev/null || true
            fi
            mkdir -p "${'$'}ROOTFS/proc" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/dev" \
                     "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/tmp" \
                     "${'$'}ROOTFS/var/tmp" "${'$'}ROOTFS/var/cache/apk" \
                     "${'$'}ROOTFS/run/sshd" "${'$'}ROOTFS/run/nginx"
            grep -q " ${'$'}ROOTFS/proc " /proc/mounts 2>/dev/null || mount -t proc proc "${'$'}ROOTFS/proc"
            grep -q " ${'$'}ROOTFS/sys " /proc/mounts 2>/dev/null || mount -t sysfs sysfs "${'$'}ROOTFS/sys"
            grep -q " ${'$'}ROOTFS/dev " /proc/mounts 2>/dev/null || mount --bind /dev "${'$'}ROOTFS/dev"
            grep -q " ${'$'}ROOTFS/dev/pts " /proc/mounts 2>/dev/null || mount -t devpts devpts "${'$'}ROOTFS/dev/pts" -o gid=5,mode=620 2>/dev/null || mount --bind /dev/pts "${'$'}ROOTFS/dev/pts"
            grep -q " ${'$'}ROOTFS/dev/shm " /proc/mounts 2>/dev/null || mount -t tmpfs tmpfs "${'$'}ROOTFS/dev/shm" -o mode=1777
            chmod 1777 "${'$'}ROOTFS/tmp" "${'$'}ROOTFS/var/tmp" "${'$'}ROOTFS/dev/shm" 2>/dev/null || true
            chmod 666 "${'$'}ROOTFS/dev/null" "${'$'}ROOTFS/dev/zero" "${'$'}ROOTFS/dev/urandom" 2>/dev/null || true
            if [ "${if (bindSdcard) "1" else "0"}" = "1" ] && [ -d /sdcard ]; then
                mkdir -p "${'$'}ROOTFS/mnt/sdcard"
                grep -q " ${'$'}ROOTFS/mnt/sdcard " /proc/mounts 2>/dev/null || mount --bind /sdcard "${'$'}ROOTFS/mnt/sdcard" 2>/dev/null || true
            fi
            # Refresh DNS every mount in case network switched between Wi-Fi and mobile data
            printf "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n" > "${'$'}ROOTFS/etc/resolv.conf"
            chmod 644 "${'$'}ROOTFS/etc/resolv.conf"
            # Verify execution works inside chroot
            if chroot "${'$'}ROOTFS" /bin/sh -c "echo OK" >/dev/null 2>&1; then
                echo "MOUNT_OK (exec verified)"
            else
                echo "ERROR: Gagal eksekusi /bin/sh di dalam chroot (periksa /data noexec atau ABI CPU)" >&2
                exit 1
            fi
        """.trimIndent()
        val res = RootShell.execStreaming(script, timeoutSec = 30, onLine = onLine)
        if (res.isSuccess) {
            logs.ok(TAG, "Linux chroot berhasil di-mount ($ROOTFS_DIR)")
        } else {
            logs.error(TAG, "Gagal mount chroot: ${res.combined}")
        }
        res
    }

    suspend fun unmount(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val script = """
            ROOTFS=${RootShell.shellQuote(ROOTFS_DIR)}
            for d in /proc/[0-9]*; do
                r=$(readlink "${'$'}d/root" 2>/dev/null)
                if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                    pid="${'$'}{d#/proc/}"
                    echo "Menghentikan PID ${'$'}pid di dalam chroot..."
                    kill -TERM "${'$'}pid" 2>/dev/null || true
                fi
            done
            sleep 1
            for d in /proc/[0-9]*; do
                r=$(readlink "${'$'}d/root" 2>/dev/null)
                if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                    pid="${'$'}{d#/proc/}"
                    kill -KILL "${'$'}pid" 2>/dev/null || true
                fi
            done
            for mp in "${'$'}ROOTFS/mnt/sdcard" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/proc" "${'$'}ROOTFS"; do
                if grep -q " ${'$'}mp " /proc/mounts 2>/dev/null; then
                    umount "${'$'}mp" 2>/dev/null || umount -l "${'$'}mp" 2>/dev/null || true
                fi
            done
            echo "UNMOUNT_OK"
        """.trimIndent()
        val res = RootShell.execStreaming(script, timeoutSec = 30, onLine = onLine)
        if (res.isSuccess) {
            logs.info(TAG, "Linux chroot di-unmount dengan bersih")
        }
        res
    }

    suspend fun execInChroot(
        command: String,
        timeoutSec: Long = 180,
        onLine: ((String) -> Unit)? = null,
    ): ShellResult = withContext(Dispatchers.IO) {
        val fullCmd = buildChrootExecCommand(command, ROOTFS_DIR)
        if (onLine != null) {
            RootShell.execStreaming(fullCmd, timeoutSec, onLine)
        } else {
            RootShell.exec(fullCmd, timeoutSec)
        }
    }

    suspend fun bootstrapSshAndTools(onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            onLine("==> [1/4] Memastikan chroot ter-mount...")
            val mountRes = mount(onLine)
            if (!mountRes.isSuccess) return@withContext mountRes
            logs.info(TAG, "Bootstrap OpenSSH + SFTP + utilitas dasar Linux...")
            val cmd = buildString {
                append(buildApkPrepShellSnippet())
                append('\n')
                append("""
                    echo "==> [3/4] Memasang OpenSSH, SFTP & utilitas dasar..."
                    if command -v apk >/dev/null 2>&1; then
                        apk add --no-cache --no-progress openssh openssh-sftp-server bash curl wget nano htop ca-certificates tzdata shadow sudo coreutils procps iproute2
                    elif command -v apt-get >/dev/null 2>&1; then
                        export DEBIAN_FRONTEND=noninteractive
                        apt-get update
                        apt-get install -y openssh-server bash curl wget nano htop ca-certificates tzdata sudo iproute2 procps
                    else
                        echo "ERROR: Package manager apk/apt-get tidak ditemukan" >&2
                        exit 1
                    fi
                    echo "OK: Paket dasar berhasil terpasang."
                """.trimIndent())
            }
            val res = execInChroot(cmd, timeoutSec = 480, onLine = onLine)
            if (res.isSuccess) {
                onLine("==> [4/4] Mengonfigurasi OpenSSH server & password root...")
                val cfgRes = configureSsh()
                if (cfgRes.isSuccess) {
                    onLine("OK: Bootstrap OpenSSH & tools selesai! Port SSH: ${prefs.sshPort}")
                    logs.ok(TAG, "Bootstrap OpenSSH & tools selesai")
                } else {
                    onLine("WARN: Paket terpasang tetapi konfigurasi SSH error: ${cfgRes.combined}")
                }
            } else {
                onLine("ERROR: Bootstrap gagal (exit ${res.exitCode})")
                logs.error(TAG, "Bootstrap gagal: ${res.combined.takeLast(300)}")
            }
            res
        }

    suspend fun configureSsh(): ShellResult = withContext(Dispatchers.IO) {
        val port = prefs.sshPort
        val rootPass = prefs.sshRootPassword
        val authKey = prefs.sshAuthorizedKey
        val escapedPass = RootShell.shellQuote("root:$rootPass")
        val escapedKey = RootShell.shellQuote(authKey)
        val cmd = """
            set -e
            mkdir -p /run/sshd /var/empty /root/.ssh /etc/ssh
            chmod 755 /var/empty
            chmod 700 /root/.ssh
            ssh-keygen -A
            cat > /etc/ssh/sshd_config <<EOF
Port $port
ListenAddress 0.0.0.0
PermitRootLogin yes
PasswordAuthentication yes
PubkeyAuthentication yes
AuthorizedKeysFile .ssh/authorized_keys
Subsystem sftp internal-sftp
X11Forwarding no
AllowTcpForwarding yes
ClientAliveInterval 60
ClientAliveCountMax 3
PidFile /run/sshd.pid
EOF
            echo $escapedPass | chpasswd
            if [ -n $escapedKey ]; then
                printf '%s\n' $escapedKey > /root/.ssh/authorized_keys
                chmod 600 /root/.ssh/authorized_keys
            fi
            echo "SSH_CONFIG_OK"
        """.trimIndent()
        val res = execInChroot(cmd, timeoutSec = 60)
        if (res.isSuccess) logs.ok(TAG, "Konfigurasi OpenSSH diperbarui (port $port)")
        res
    }

    suspend fun startSshd(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val mountRes = mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes
        configureSsh()
        val cmd = """
            if [ -f /run/sshd.pid ] && kill -0 $(cat /run/sshd.pid) 2>/dev/null; then
                echo "OK: SSHD sudah berjalan (PID $(cat /run/sshd.pid))"
                exit 0
            fi
            mkdir -p /run/sshd /var/empty
            /usr/sbin/sshd -t || exit 1
            /usr/sbin/sshd
            sleep 1
            if [ -f /run/sshd.pid ] && kill -0 $(cat /run/sshd.pid) 2>/dev/null; then
                echo "OK: SSHD aktif (PID $(cat /run/sshd.pid)) di port ${prefs.sshPort}"
            else
                echo "ERROR: SSHD gagal dijalankan" >&2
                exit 1
            fi
        """.trimIndent()
        val res = execInChroot(cmd, timeoutSec = 30, onLine = onLine)
        if (res.isSuccess) {
            logs.ok(TAG, "OpenSSH server aktif di port ${prefs.sshPort}")
        } else {
            logs.error(TAG, "Gagal menyalakan sshd: ${res.combined}")
        }
        res
    }

    suspend fun stopSshd(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val res = execInChroot(
            """
                if [ -f /run/sshd.pid ]; then
                    kill $(cat /run/sshd.pid) 2>/dev/null || true
                    rm -f /run/sshd.pid
                fi
                pkill -f '/usr/sbin/sshd' 2>/dev/null || true
                echo "OK: SSHD dihentikan"
            """.trimIndent(),
            timeoutSec = 15,
            onLine = onLine,
        )
        logs.info(TAG, "OpenSSH server dihentikan")
        res
    }

    suspend fun runCustomStartupScript(): ShellResult = withContext(Dispatchers.IO) {
        execInChroot(
            """
                if [ -x /etc/pocketvps/services.sh ]; then
                    /etc/pocketvps/services.sh
                fi
            """.trimIndent(),
            timeoutSec = 60,
        )
    }

    suspend fun installPackageStack(stack: PackageStack, onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            onLine("==> [1/4] Memastikan chroot ter-mount & siap...")
            val mountRes = mount(onLine)
            if (!mountRes.isSuccess) return@withContext mountRes

            val pkgs = stack.apkPackages.joinToString(" ") { RootShell.shellQuote(it) }
            logs.info(TAG, "Memasang stack ${stack.title}: ${stack.apkPackages.joinToString(", ")}")

            val verifyPart = if (stack.verifyCommand.isNotBlank()) {
                """
                    echo "==> [4/4] Memverifikasi instalasi..."
                    ${stack.verifyCommand}
                """.trimIndent()
            } else {
                "echo '==> [4/4] Selesai tanpa perintah verifikasi tambahan.'"
            }

            val cmd = buildString {
                append(buildApkPrepShellSnippet())
                append('\n')
                append("""
                    echo "==> [3/4] Memasang paket: ${stack.apkPackages.joinToString(" ")}"
                    if command -v apk >/dev/null 2>&1; then
                        apk add --no-cache --no-progress $pkgs
                    elif command -v apt-get >/dev/null 2>&1; then
                        export DEBIAN_FRONTEND=noninteractive
                        apt-get update
                        apt-get install -y $pkgs
                    else
                        echo "ERROR: Package manager apk/apt-get tidak dikenali" >&2
                        exit 1
                    fi
                    $verifyPart
                    echo "OK: Stack ${stack.title} berhasil dipasang!"
                """.trimIndent())
            }
            val res = execInChroot(cmd, timeoutSec = 600, onLine = onLine)
            if (res.isSuccess) {
                logs.ok(TAG, "Stack ${stack.title} berhasil dipasang")
            } else {
                onLine("ERROR: Instalasi ${stack.title} gagal (exit ${res.exitCode}). Cek baris error di atas.")
                logs.error(TAG, "Gagal memasang ${stack.title}: ${res.combined.takeLast(250)}")
            }
            res
        }

    suspend fun deleteRootfs(): ShellResult = withContext(Dispatchers.IO) {
        unmount()
        val res = RootShell.exec("rm -rf ${RootShell.shellQuote(ROOTFS_DIR)} && echo 'DELETED'", timeoutSec = 60)
        if (res.isSuccess) logs.warn(TAG, "Rootfs Linux telah dihapus")
        res
    }

    // --- Safe Chroot File Manager helpers ---

    suspend fun listFiles(chrootPath: String): List<Map<String, Any>> = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val target = resolveHostPath(norm)
        val script = """
            DIR=${RootShell.shellQuote(target)}
            if [ ! -d "${'$'}DIR" ]; then exit 1; fi
            ls -la "${'$'}DIR" 2>/dev/null | tail -n +2 | while IFS= read -r line; do
                mode=$(echo "${'$'}line" | awk '{print ${'$'}1}')
                size=$(echo "${'$'}line" | awk '{print ${'$'}5}')
                name=$(echo "${'$'}line" | awk '{for(i=9;i<=NF;i++) printf "%s%s", ${'$'}i, (i<NF?" ":""); print ""}')
                if [ "${'$'}name" = "." ] || [ "${'$'}name" = ".." ] || [ -z "${'$'}name" ]; then continue; fi
                kind="file"
                case "${'$'}mode" in d*) kind="dir";; l*) kind="link";; esac
                printf '%s\t%s\t%s\t%s\n' "${'$'}kind" "${'$'}size" "${'$'}mode" "${'$'}name"
            done
        """.trimIndent()
        val res = RootShell.exec(script, timeoutSec = 15)
        if (!res.isSuccess) return@withContext emptyList()
        res.stdout.lineSequence()
            .filter { it.contains('\t') }
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 4)
                if (parts.size < 4) return@mapNotNull null
                val name = parts[3].substringBefore(" -> ")
                mapOf(
                    "name" to name,
                    "path" to if (norm == "/") "/$name" else "$norm/$name",
                    "type" to parts[0],
                    "size" to (parts[1].toLongOrNull() ?: 0L),
                    "mode" to parts[2],
                )
            }
            .sortedWith(compareBy({ it["type"] != "dir" }, { (it["name"] as String).lowercase() }))
            .toList()
    }

    suspend fun readFileText(chrootPath: String, maxBytes: Int = 256 * 1024): Result<String> =
        withContext(Dispatchers.IO) {
            val norm = RootShell.normalizeChrootPath(chrootPath)
            val target = resolveHostPath(norm)
            val res = RootShell.exec(
                "head -c $maxBytes ${RootShell.shellQuote(target)}",
                timeoutSec = 15,
            )
            if (res.isSuccess) Result.success(res.stdout) else Result.failure(IllegalStateException(res.combined.ifBlank { "File tidak bisa dibaca" }))
        }

    suspend fun writeFileText(chrootPath: String, content: String): ShellResult =
        withContext(Dispatchers.IO) {
            val norm = RootShell.normalizeChrootPath(chrootPath)
            val target = resolveHostPath(norm)
            val temp = File(context.cacheDir, "upload_${System.nanoTime()}.tmp")
            try {
                temp.writeText(content)
                RootShell.exec(
                    "mkdir -p \"\$(dirname ${RootShell.shellQuote(target)})\" && cp ${RootShell.shellQuote(temp.absolutePath)} ${RootShell.shellQuote(target)} && chmod 644 ${RootShell.shellQuote(target)}",
                    timeoutSec = 20,
                )
            } finally {
                temp.delete()
            }
        }

    suspend fun writeUploadedBytes(chrootPath: String, sourceTemp: File): ShellResult =
        withContext(Dispatchers.IO) {
            val norm = RootShell.normalizeChrootPath(chrootPath)
            val target = resolveHostPath(norm)
            RootShell.exec(
                "mkdir -p \"\$(dirname ${RootShell.shellQuote(target)})\" && cp ${RootShell.shellQuote(sourceTemp.absolutePath)} ${RootShell.shellQuote(target)} && chmod 644 ${RootShell.shellQuote(target)}",
                timeoutSec = 60,
            )
        }

    suspend fun stageDownloadFile(chrootPath: String): File? = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val target = resolveHostPath(norm)
        val stage = File(context.cacheDir, "dl_${System.nanoTime()}")
        val res = RootShell.exec(
            "[ -f ${RootShell.shellQuote(target)} ] && cp ${RootShell.shellQuote(target)} ${RootShell.shellQuote(stage.absolutePath)} && chmod 644 ${RootShell.shellQuote(stage.absolutePath)}",
            timeoutSec = 60,
        )
        if (res.isSuccess && stage.exists()) stage else {
            stage.delete()
            null
        }
    }

    suspend fun mkdir(chrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val target = resolveHostPath(norm)
        RootShell.exec("mkdir -p ${RootShell.shellQuote(target)}", timeoutSec = 10)
    }

    suspend fun deletePath(chrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        if (norm == "/" || norm in PROTECTED_PATHS) {
            return@withContext ShellResult(-1, "", "Path sistem dilindungi: $norm")
        }
        val target = resolveHostPath(norm)
        RootShell.exec("rm -rf ${RootShell.shellQuote(target)}", timeoutSec = 30)
    }

    fun resolveHostPath(chrootPath: String): String {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        return if (norm == "/") ROOTFS_DIR else "$ROOTFS_DIR$norm"
    }

    private fun downloadWithSha256(
        urlStr: String,
        dest: File,
        expectedSize: Long,
        expectedSha256: String,
        onProgress: (Float) -> Unit,
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Gagal unduh (HTTP ${conn.responseCode})")
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: expectedSize
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (expectedSha256.isNotBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    dest.delete()
                    throw IllegalStateException("Checksum SHA-256 tidak cocok! Expected $expectedSha256, got $actual")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseKeyValues(text: String): Map<String, String> {
        return text.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
    }

    companion object {
        const val TAG = "Chroot"
        const val BASE_DIR = "/data/local/pocketvps"
        const val ROOTFS_DIR = "$BASE_DIR/rootfs"

        private val PROTECTED_PATHS = setOf("/bin", "/etc", "/lib", "/usr", "/proc", "/sys", "/dev", "/sbin")

        val PACKAGE_STACKS = listOf(
            PackageStack(
                id = "web",
                title = "Nginx Web Server",
                description = "Host website statis, reverse proxy, dan API lokal.",
                apkPackages = listOf("nginx"),
                verifyCommand = "mkdir -p /run/nginx && nginx -v 2>&1",
            ),
            PackageStack(
                id = "python",
                title = "Python 3 + Pip",
                description = "Jalankan Flask, FastAPI, bot Telegram/Discord, atau script otomasi.",
                apkPackages = listOf("python3", "py3-pip", "py3-virtualenv"),
                verifyCommand = "python3 --version && pip3 --version",
            ),
            PackageStack(
                id = "node",
                title = "Node.js + npm",
                description = "Server Express, API JavaScript, atau bot Node.js (butuh repo main + community).",
                apkPackages = listOf("nodejs", "npm"),
                verifyCommand = "node -v && npm -v",
            ),
            PackageStack(
                id = "dev",
                title = "Git & Build Essentials",
                description = "Clone repo GitHub, compile binary C/C++, dan manajemen proses.",
                apkPackages = listOf("git", "make", "gcc", "musl-dev", "tmux"),
                verifyCommand = "git --version && gcc --version | head -n1 && tmux -V",
            ),
            PackageStack(
                id = "db",
                title = "SQLite & Redis",
                description = "Database ringan dan cache in-memory untuk aplikasi VPS (butuh repo community).",
                apkPackages = listOf("sqlite", "redis"),
                verifyCommand = "sqlite3 --version && redis-server --version",
            ),
        )

        fun buildChrootExecCommand(command: String, rootfsDir: String = ROOTFS_DIR): String {
            val innerScript = buildString {
                // Sanitize Android linker/runtime variables inside chroot without relying on /usr/bin/env
                // (in Alpine minirootfs /usr/bin/env is an absolute symlink to /bin/busybox, which fails host-side checks)
                append("unset LD_PRELOAD LD_LIBRARY_PATH LD_DEBUG ANDROID_ROOT ANDROID_DATA ANDROID_RUNTIME_ROOT ANDROID_TZDATA_ROOT ANDROID_ART_ROOT BOOTCLASSPATH DEX2OATBOOTCLASSPATH SYSTEMSERVERCLASSPATH 2>/dev/null || true\n")
                append("export HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TERM=xterm-256color LANG=C.UTF-8 TMPDIR=/tmp\n")
                append("cd /root 2>/dev/null || cd /\n")
                append(command)
            }
            return buildString {
                append("ROOTFS=").append(RootShell.shellQuote(rootfsDir)).append('\n')
                append("if [ ! -d \"\$ROOTFS/bin\" ]; then echo 'ERROR: Rootfs belum terpasang' >&2; exit 1; fi\n")
                append("chroot \"\$ROOTFS\" /bin/sh -c ").append(RootShell.shellQuote(innerScript))
            }
        }

        fun buildAlpineRepositories(version: String, useHttpMirror: Boolean = true): String {
            val clean = version.trim().removePrefix("v")
            val branchParts = clean.split('.')
            val branch = if (branchParts.size >= 2) "v${branchParts[0]}.${branchParts[1]}" else "latest-stable"
            val base = if (useHttpMirror) {
                "http://dl-cdn.alpinelinux.org/alpine/$branch"
            } else {
                "https://dl-cdn.alpinelinux.org/alpine/$branch"
            }
            return "$base/main\n$base/community\n"
        }

        fun buildApkPrepShellSnippet(): String = """
            set -e
            echo "==> [2/4] Memeriksa ruang disk, DNS, lock apk & repository..."
            mkdir -p /tmp /var/tmp /var/cache/apk /etc/apk
            chmod 1777 /tmp /var/tmp 2>/dev/null || true
            df -h / 2>/dev/null | tail -n 1 | awk '{print "Disk /: terpakai " ${'$'}3 " / " ${'$'}2 " (sisa " ${'$'}4 ")"}' || true
            printf "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n" > /etc/resolv.conf
            chmod 644 /etc/resolv.conf
            # Hapus stale apk lock jika tidak ada proses apk aktif
            if [ -f /lib/apk/db/lock ] && ! pgrep -x apk >/dev/null 2>&1; then
                echo "WARN: Menghapus stale lock /lib/apk/db/lock..."
                rm -f /lib/apk/db/lock
            fi
            if command -v apk >/dev/null 2>&1; then
                if [ -f /etc/alpine-release ]; then
                    VER=$(cat /etc/alpine-release | tr -d '[:space:]')
                    BRANCH="v$(echo "${'$'}VER" | cut -d. -f1,2)"
                    # Pastikan repo main DAN community selalu aktif (npm, redis, shadow, sudo ada di community!)
                    if ! grep -q "^[^#].*/community" /etc/apk/repositories 2>/dev/null || ! grep -q "^[^#].*/main" /etc/apk/repositories 2>/dev/null; then
                        echo "Mengaktifkan repository main & community (${'$'}BRANCH)..."
                        printf "http://dl-cdn.alpinelinux.org/alpine/%s/main\nhttp://dl-cdn.alpinelinux.org/alpine/%s/community\n" "${'$'}BRANCH" "${'$'}BRANCH" > /etc/apk/repositories
                    fi
                fi
                echo "Repository aktif:"
                grep -v '^#' /etc/apk/repositories | grep -v '^$' || true
                echo "Menjalankan apk update..."
                if ! apk update --no-progress; then
                    echo "WARN: apk update gagal! Mencoba fallback mirror HTTP dl-cdn.alpinelinux.org..."
                    if [ -f /etc/alpine-release ]; then
                        VER=$(cat /etc/alpine-release | tr -d '[:space:]')
                        BRANCH="v$(echo "${'$'}VER" | cut -d. -f1,2)"
                        printf "http://dl-cdn.alpinelinux.org/alpine/%s/main\nhttp://dl-cdn.alpinelinux.org/alpine/%s/community\n" "${'$'}BRANCH" "${'$'}BRANCH" > /etc/apk/repositories
                    fi
                    if ! apk update --no-progress; then
                        echo "ERROR: Gagal menghubungi repository Alpine. Diagnostik DNS:" >&2
                        cat /etc/resolv.conf >&2 || true
                        nslookup dl-cdn.alpinelinux.org 2>&1 || true
                        exit 1
                    fi
                fi
            fi
        """.trimIndent()

        fun mapAbiToAlpineArch(abi: String): String {
            return when (abi.lowercase()) {
                "arm64-v8a", "aarch64" -> "aarch64"
                "armeabi-v7a", "arm" -> "armv7"
                "armeabi" -> "armhf"
                "x86_64" -> "x86_64"
                "x86" -> "x86"
                else -> "aarch64"
            }
        }

        fun parseAlpineMiniRootfsYaml(yaml: String, arch: String): AlpineReleaseInfo? {
            val blocks = yaml.split(Regex("(?m)^-\\s*$"))
            for (block in blocks) {
                if (!block.contains("flavor: alpine-minirootfs")) continue
                fun field(name: String): String {
                    return Regex("(?m)^\\s*$name:\\s*\"?([^\n\"]+)\"?\\s*$")
                        .find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                }
                val version = field("version")
                val file = field("file")
                val size = field("size").toLongOrNull() ?: 0L
                val sha256 = field("sha256")
                if (version.isNotEmpty() && file.isNotEmpty()) {
                    return AlpineReleaseInfo(
                        version = version,
                        arch = arch,
                        fileName = file,
                        downloadUrl = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch/$file",
                        sizeBytes = size,
                        sha256 = sha256,
                    )
                }
            }
            return null
        }
    }
}
