package com.pocketvps.app.core

import android.content.Context
import android.net.Uri
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class CronJob(
    val index: Int,
    val schedule: String,
    val command: String,
    val raw: String,
)

data class ListeningPort(
    val proto: String,
    val address: String,
    val port: String,
    val process: String,
)

data class ProcessInfo(
    val pid: Int,
    val user: String,
    val cpu: String,
    val mem: String,
    val command: String,
)

class VpsToolboxManager(
    private val context: Context,
    private val chroot: ChrootManager,
    private val logs: LogStore,
) {

    // --- Cron Job Manager ---
    suspend fun listCronJobs(): Pair<Boolean, List<CronJob>> = withContext(Dispatchers.IO) {
        val res = chroot.execInChroot(
            """
                (pgrep -x crond >/dev/null 2>&1 || pgrep -x cron >/dev/null 2>&1) && echo "CROND=1" || echo "CROND=0"
                echo "---JOBS---"
                crontab -l 2>/dev/null || true
            """.trimIndent(),
            timeoutSec = 10,
        )
        if (!res.isSuccess) return@withContext (false to emptyList())
        val running = res.stdout.lineSequence().any { it.trim() == "CROND=1" }
        val jobsPart = res.stdout.substringAfter("---JOBS---", "")
        running to parseCrontab(jobsPart)
    }

    suspend fun addCronJob(schedule: String, command: String): ShellResult = withContext(Dispatchers.IO) {
        val s = schedule.trim()
        val c = command.trim()
        if (s.isEmpty() || c.isEmpty()) {
            return@withContext ShellResult(-1, "", "Jadwal dan perintah tidak boleh kosong")
        }
        val entry = "$s $c"
        val res = chroot.execInChroot(
            """
                set -e
                (crontab -l 2>/dev/null || true; printf '%s\n' ${RootShell.shellQuote(entry)}) | crontab -
                if command -v crond >/dev/null 2>&1; then
                    pgrep -x crond >/dev/null 2>&1 || crond -b -l 8 2>/dev/null || crond 2>/dev/null || true
                elif command -v cron >/dev/null 2>&1; then
                    pgrep -x cron >/dev/null 2>&1 || cron 2>/dev/null || true
                fi
                echo "OK: Cron job ditambahkan"
            """.trimIndent(),
            timeoutSec = 15,
        )
        if (res.isSuccess) logs.ok(TAG, "Cron ditambahkan: $entry")
        res
    }

    suspend fun deleteCronJob(rawLine: String): ShellResult = withContext(Dispatchers.IO) {
        val target = rawLine.trim()
        chroot.execInChroot(
            """
                (crontab -l 2>/dev/null || true) | grep -vxF ${RootShell.shellQuote(target)} | crontab - 2>/dev/null || crontab -r 2>/dev/null || true
                echo "OK: Cron job dihapus"
            """.trimIndent(),
            timeoutSec = 15,
        )
    }

    suspend fun toggleCrond(enable: Boolean): ShellResult = withContext(Dispatchers.IO) {
        val cmd = if (enable) {
            """
                if command -v crond >/dev/null 2>&1; then
                    pgrep -x crond >/dev/null 2>&1 || crond -b -l 8 2>/dev/null || crond
                    echo "OK: crond aktif"
                elif command -v cron >/dev/null 2>&1; then
                    pgrep -x cron >/dev/null 2>&1 || cron
                    echo "OK: cron aktif"
                else
                    echo "ERROR: crond/cron tidak ditemukan" >&2; exit 1
                fi
            """.trimIndent()
        } else {
            "pkill -x crond 2>/dev/null || true; pkill -x cron 2>/dev/null || true; echo 'OK: crond dihentikan'"
        }
        chroot.execInChroot(cmd, timeoutSec = 10)
    }

    // --- Active Ports & Processes ---
    suspend fun listListeningPorts(): List<ListeningPort> = withContext(Dispatchers.IO) {
        val res = chroot.execHost(
            """
                if command -v ss >/dev/null 2>&1; then
                    ss -tulpn 2>/dev/null | tail -n +2
                elif command -v netstat >/dev/null 2>&1; then
                    netstat -tulpn 2>/dev/null | tail -n +3
                else
                    awk 'NR>1 && ${'$'}4=="0A" {print "tcphex 0 0 0 " ${'$'}2 " -"}' /proc/net/tcp 2>/dev/null
                    awk 'NR>1 && ${'$'}4=="0A" {print "tcp6hex 0 0 0 " ${'$'}2 " -"}' /proc/net/tcp6 2>/dev/null
                fi
            """.trimIndent(),
            timeoutSec = 10,
        )
        if (!res.isSuccess) return@withContext emptyList()
        parseListeningPorts(res.stdout)
    }

    suspend fun listChrootProcesses(): List<ProcessInfo> = withContext(Dispatchers.IO) {
        val res = chroot.execInChroot(
            """
                if ps aux --sort=-%mem >/dev/null 2>&1; then
                    ps aux --sort=-%mem | tail -n +2 | head -n 40
                else
                    ps -o pid,user,pcpu,pmem,args 2>/dev/null | tail -n +2 | head -n 40 || ps aux | tail -n +2 | head -n 40
                fi
            """.trimIndent(),
            timeoutSec = 10,
        )
        if (!res.isSuccess) return@withContext emptyList()
        parseProcessList(res.stdout)
    }

    suspend fun killProcess(pid: Int, force: Boolean = false): ShellResult = withContext(Dispatchers.IO) {
        if (pid <= 1) return@withContext ShellResult(-1, "", "PID sistem tidak boleh dihentikan")
        val sig = if (force) "-KILL" else "-TERM"
        chroot.execHost("kill $sig $pid 2>&1 && echo 'OK: PID $pid dihentikan ($sig)'", timeoutSec = 10)
    }

    // --- Backup & Restore VPS data ---
    fun getPreferredBackupDir(): File {
        return if (chroot.useProotMode) {
            (context.getExternalFilesDir("backups") ?: File(context.filesDir, "backups")).apply { mkdirs() }
        } else {
            File("/sdcard/PocketVPS-Backup")
        }
    }

    suspend fun createBackupToSdcard(
        containerId: String = "default",
        maxKeep: Int = 3,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val cleanId = ProotRuntime.sanitizeContainerId(containerId)
        val outName = if (cleanId == "default") {
            "pocketvps-backup-$stamp.tar.gz"
        } else {
            "pocketvps-backup-$cleanId-$stamp.tar.gz"
        }
        val hostDir = getPreferredBackupDir().absolutePath
        val hostOut = "$hostDir/$outName"
        val rootfs = chroot.activeRootfsDir
        onLine("==> Membuat backup VPS ($cleanId: /var/www/apps, /var/www/html, /etc/pocketvps, /root/.ssh, /etc/nginx)...")
        val cmd = """
            set -e
            mkdir -p ${RootShell.shellQuote(hostDir)}
            cd ${RootShell.shellQuote(rootfs)}
            PATHS=""
            for p in var/www/apps var/www/html etc/pocketvps root/.ssh etc/nginx; do
                [ -e "${'$'}p" ] && PATHS="${'$'}PATHS ${'$'}p"
            done
            if [ -z "${'$'}PATHS" ]; then
                echo "ERROR: Tidak ada data VPS untuk dibackup." >&2
                exit 1
            fi
            tar -czf ${RootShell.shellQuote(hostOut)} ${'$'}PATHS
            ls -lh ${RootShell.shellQuote(hostOut)}
            echo "OK: Backup tersimpan di $hostOut"
        """.trimIndent()
        val res = chroot.execHost(cmd, timeoutSec = 240, onLine = onLine)
        if (res.isSuccess) {
            logs.ok(TAG, "Backup dibuat: $hostOut")
            val pruned = pruneOldBackups(maxKeep)
            if (pruned > 0) {
                onLine("OK: Retensi aktif — $pruned backup lama dihapus (simpan maks $maxKeep)")
            }
        }
        res
    }

    suspend fun listBackups(): List<File> = withContext(Dispatchers.IO) {
        val dirs = buildList {
            val ext = context.getExternalFilesDir("backups")
            if (ext != null) add(ext)
            add(File(context.filesDir, "backups"))
            add(File("/sdcard/PocketVPS-Backup"))
        }.distinctBy { it.absolutePath }

        dirs.flatMap { d ->
            d.listFiles { f -> f.isFile && f.name.startsWith("pocketvps-backup-") && f.name.endsWith(".tar.gz") }
                ?.toList()
                .orEmpty()
        }.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
    }

    suspend fun pruneOldBackups(maxKeep: Int): Int = withContext(Dispatchers.IO) {
        val safeKeep = maxKeep.coerceIn(1, 20)
        val dir = getPreferredBackupDir()
        val directFiles = dir.listFiles { f ->
            f.isFile && f.name.startsWith("pocketvps-backup-") && f.name.endsWith(".tar.gz")
        }?.toList().orEmpty()
        if (directFiles.isNotEmpty()) {
            val toDelete = selectBackupsToPrune(directFiles, safeKeep)
            var deleted = 0
            toDelete.forEach { if (it.delete()) deleted++ }
            return@withContext deleted
        }
        if (!chroot.useProotMode) {
            val qDir = RootShell.shellQuote(dir.absolutePath)
            val res = RootShell.exec(
                """
                    if [ -d $qDir ]; then
                        COUNT=$(ls -1t $qDir/pocketvps-backup-*.tar.gz 2>/dev/null | wc -l)
                        if [ "${'$'}COUNT" -gt $safeKeep ]; then
                            DEL=$(ls -1t $qDir/pocketvps-backup-*.tar.gz 2>/dev/null | tail -n +${safeKeep + 1})
                            echo "${'$'}DEL" | xargs -r rm -f
                            echo "${'$'}DEL" | wc -l
                        else
                            echo 0
                        fi
                    else
                        echo 0
                    fi
                """.trimIndent(),
                timeoutSec = 15,
            )
            return@withContext res.stdout.trim().lines().lastOrNull()?.trim()?.toIntOrNull() ?: 0
        }
        0
    }

    suspend fun deleteBackup(file: File): Boolean = withContext(Dispatchers.IO) {
        if (file.delete()) return@withContext true
        if (!chroot.useProotMode) {
            return@withContext RootShell.exec("rm -f ${RootShell.shellQuote(file.absolutePath)}", timeoutSec = 10).isSuccess
        }
        false
    }

    suspend fun stageBackupForShare(file: File): File? = withContext(Dispatchers.IO) {
        if (file.isFile && file.canRead()) return@withContext file
        if (!chroot.useProotMode) {
            val shareDir = File(context.cacheDir, "shared_backups").apply { mkdirs() }
            val dst = File(shareDir, file.name)
            val res = RootShell.exec(
                "cp ${RootShell.shellQuote(file.absolutePath)} ${RootShell.shellQuote(dst.absolutePath)} && chmod 644 ${RootShell.shellQuote(dst.absolutePath)}",
                timeoutSec = 30,
            )
            if (res.isSuccess && dst.isFile) return@withContext dst
        }
        null
    }

    suspend fun restoreBackupFromUri(uri: Uri, onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val mountRes = chroot.mount(onLine)
        if (!mountRes.isSuccess) return@withContext mountRes
        val temp = File(context.cacheDir, "restore_${System.nanoTime()}.tar.gz")
        try {
            onLine("==> Menyalin file backup ke cache...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { out -> input.copyTo(out, 64 * 1024) }
            } ?: return@withContext ShellResult(-1, "", "Gagal membaca file backup")
            onLine("==> Mengekstrak backup ke rootfs...")
            val res = if (chroot.useProotMode) {
                chroot.proot.extractTarArchive(temp, chroot.proot.rootfsDir, onLine)
            } else {
                RootShell.execStreaming(
                    "set -e && tar -xzf ${RootShell.shellQuote(temp.absolutePath)} -C ${RootShell.shellQuote(chroot.activeRootfsDir)} && echo 'OK: Restore backup selesai!'",
                    timeoutSec = 240,
                    onLine = onLine,
                )
            }
            if (res.isSuccess) logs.ok(TAG, "Restore backup berhasil")
            res
        } finally {
            temp.delete()
        }
    }

    // --- Timezone, Startup Script, Clean Cache & Network Diagnostic ---
    suspend fun setTimezone(tz: String, onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val allowed = tz.trim()
        if (!Regex("^[A-Za-z0-9_/+\\-]+$").matches(allowed)) {
            return@withContext ShellResult(-1, "", "Format timezone tidak valid")
        }
        chroot.execInChroot(
            """
                set -e
                if [ -f /usr/share/zoneinfo/$allowed ]; then
                    ln -sf /usr/share/zoneinfo/$allowed /etc/localtime
                    echo "$allowed" > /etc/timezone
                    echo "OK: Timezone diatur ke $allowed — $(date)"
                else
                    echo "WARN: tzdata belum punya $allowed, mencoba install tzdata..."
                    if command -v apk >/dev/null 2>&1; then apk add --no-cache tzdata; fi
                    if [ -f /usr/share/zoneinfo/$allowed ]; then
                        ln -sf /usr/share/zoneinfo/$allowed /etc/localtime
                        echo "$allowed" > /etc/timezone
                        echo "OK: Timezone diatur ke $allowed — $(date)"
                    else
                        echo "ERROR: Timezone $allowed tidak ditemukan" >&2; exit 1
                    fi
                fi
            """.trimIndent(),
            timeoutSec = 60,
            onLine = onLine,
        )
    }

    suspend fun cleanCaches(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        chroot.execInChroot(
            """
                echo "==> Membersihkan cache paket, npm, pip & file sementara..."
                rm -rf /var/cache/apk/* /tmp/pocketvps_* /root/.npm/_cacache /root/.cache/pip 2>/dev/null || true
                if command -v apt-get >/dev/null 2>&1; then apt-get clean 2>/dev/null || true; fi
                if command -v pacman >/dev/null 2>&1; then pacman -Scc --noconfirm 2>/dev/null || true; fi
                df -h / 2>/dev/null | tail -n1 | awk '{print "OK: Sisa disk /: " ${'$'}4 " (terpakai " ${'$'}3 "/" ${'$'}2 ")"}'
            """.trimIndent(),
            timeoutSec = 60,
            onLine = onLine,
        )
    }

    suspend fun runNetworkDiagnostic(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        chroot.execInChroot(
            """
                echo "==> 1. DNS Lookup (dl-cdn.alpinelinux.org)"
                nslookup dl-cdn.alpinelinux.org 2>&1 | head -n 8 || true
                echo "==> 2. Ping Cloudflare (1.1.1.1)"
                ping -c 3 -W 2 1.1.1.1 2>&1 || true
                echo "==> 3. IP Publik (WAN)"
                if command -v curl >/dev/null 2>&1; then
                    curl -sS --max-time 6 https://api.ipify.org || echo "(gagal ambil IP publik)"
                    echo ""
                elif command -v wget >/dev/null 2>&1; then
                    wget -qO- -T 6 https://api.ipify.org || echo "(gagal ambil IP publik)"
                    echo ""
                fi
                echo "==> 4. Routing & Interface"
                ip -br addr 2>/dev/null || ifconfig 2>/dev/null | head -n 20 || true
            """.trimIndent(),
            timeoutSec = 30,
            onLine = onLine,
        )
    }

    suspend fun exportChrootFileToUri(chrootPath: String, destUri: Uri): ShellResult = withContext(Dispatchers.IO) {
        val staged = chroot.stageDownloadFile(chrootPath)
            ?: return@withContext ShellResult(-1, "", "File tidak ditemukan atau gagal dibaca: $chrootPath")
        try {
            context.contentResolver.openOutputStream(destUri)?.use { out ->
                FileInputStream(staged).use { input -> input.copyTo(out, 64 * 1024) }
            } ?: return@withContext ShellResult(-1, "", "Gagal membuka tujuan simpan di HP")
            ShellResult(0, "File berhasil diekspor (${staged.length()} bytes)", "")
        } finally {
            staged.delete()
        }
    }

    suspend fun readCurrentTimezone(): String = withContext(Dispatchers.IO) {
        val res = chroot.execInChroot(
            "cat /etc/timezone 2>/dev/null || readlink /etc/localtime 2>/dev/null | sed 's|.*/zoneinfo/||' || date +%Z",
            timeoutSec = 10,
        )
        res.stdout.trim().ifBlank { "UTC" }
    }

    suspend fun readStartupScript(): String = withContext(Dispatchers.IO) {
        val res = chroot.readFileText(STARTUP_SCRIPT_PATH)
        res.getOrDefault("#!/bin/sh\n# Jalankan service otomatis saat chroot di-mount\n# Contoh:\n# nginx &\n")
    }

    suspend fun saveStartupScript(content: String): ShellResult = withContext(Dispatchers.IO) {
        val writeRes = chroot.writeFileText(STARTUP_SCRIPT_PATH, content)
        if (!writeRes.isSuccess) return@withContext writeRes
        chroot.chmodPath(STARTUP_SCRIPT_PATH, "755")
    }

    companion object {
        const val TAG = "Toolbox"
        const val STARTUP_SCRIPT_PATH = "/etc/pocketvps/services.sh"
        const val DAY_MS = 24L * 60L * 60L * 1000L
        const val WEEK_MS = 7L * DAY_MS

        fun isBackupDue(schedule: String, lastBackupAtMs: Long, nowMs: Long): Boolean {
            val intervalMs = when (schedule) {
                "daily" -> DAY_MS
                "weekly" -> WEEK_MS
                else -> return false
            }
            return lastBackupAtMs <= 0L || (nowMs - lastBackupAtMs) >= intervalMs
        }

        fun selectBackupsToPrune(files: List<File>, maxKeep: Int): List<File> {
            val safeKeep = maxKeep.coerceIn(1, 20)
            val sorted = files.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name },
            )
            return if (sorted.size <= safeKeep) emptyList() else sorted.drop(safeKeep)
        }

        fun parseCrontab(raw: String): List<CronJob> {
            return raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapIndexedNotNull { idx, line ->
                    if (line.startsWith("@")) {
                        val sp = line.indexOf(' ')
                        if (sp <= 0) null
                        else CronJob(idx, line.substring(0, sp), line.substring(sp + 1).trim(), line)
                    } else {
                        val parts = line.split(Regex("\\s+"), limit = 6)
                        if (parts.size < 6) null
                        else CronJob(idx, parts.take(5).joinToString(" "), parts[5], line)
                    }
                }
                .toList()
        }

        private fun decodeHexIpPort(raw: String, isIpv6: Boolean): Pair<String, String>? {
            val idx = raw.indexOf(':')
            if (idx <= 0 || idx >= raw.length - 1) return null
            val ipHex = raw.substring(0, idx)
            val portHex = raw.substring(idx + 1)
            val port = portHex.toIntOrNull(16) ?: return null
            val addr = if (!isIpv6 && ipHex.length == 8) {
                val b0 = ipHex.substring(6, 8).toIntOrNull(16) ?: return null
                val b1 = ipHex.substring(4, 6).toIntOrNull(16) ?: return null
                val b2 = ipHex.substring(2, 4).toIntOrNull(16) ?: return null
                val b3 = ipHex.substring(0, 2).toIntOrNull(16) ?: return null
                "$b0.$b1.$b2.$b3:$port"
            } else {
                "[::]:$port"
            }
            return addr to port.toString()
        }

        fun parseListeningPorts(raw: String): List<ListeningPort> {
            val result = mutableListOf<ListeningPort>()
            raw.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEach
                val cols = trimmed.split(Regex("\\s+"))
                if (cols.size >= 5 && (cols[0] == "tcphex" || cols[0] == "tcp6hex")) {
                    val isV6 = cols[0] == "tcp6hex"
                    val (addr, port) = decodeHexIpPort(cols[4], isV6) ?: return@forEach
                    result.add(ListeningPort(if (isV6) "tcp6" else "tcp", addr, port, "-"))
                } else if (cols.size >= 5 && (cols[0].startsWith("tcp") || cols[0].startsWith("udp"))) {
                    val local = cols[4].takeIf { it.contains(':') } ?: cols[3]
                    val port = local.substringAfterLast(':').takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return@forEach
                    val procRaw = cols.drop(5).joinToString(" ")
                    val procName = Regex("\"([^\"]+)\"").find(procRaw)?.groupValues?.getOrNull(1)
                        ?: procRaw.substringAfter('/', "").takeIf { it.isNotBlank() }
                        ?: "-"
                    result.add(ListeningPort(cols[0], local, port, procName))
                }
            }
            return result.distinctBy { "${it.proto}:${it.port}" }.sortedBy { it.port.toIntOrNull() ?: 99999 }
        }

        fun parseProcessList(raw: String): List<ProcessInfo> {
            return raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val cols = line.split(Regex("\\s+"))
                    if (cols.size >= 11 && cols[1].all(Char::isDigit)) {
                        // ps aux format
                        ProcessInfo(
                            pid = cols[1].toInt(),
                            user = cols[0],
                            cpu = "${cols[2]}%",
                            mem = "${cols[3]}%",
                            command = cols.drop(10).joinToString(" ").take(80),
                        )
                    } else if (cols.size >= 5 && cols[0].all(Char::isDigit)) {
                        ProcessInfo(
                            pid = cols[0].toInt(),
                            user = cols[1],
                            cpu = "${cols[2]}%",
                            mem = "${cols[3]}%",
                            command = cols.drop(4).joinToString(" ").take(80),
                        )
                    } else null
                }
                .toList()
        }
    }
}
