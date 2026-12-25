package com.pocketvps.app.core

import com.pocketvps.app.model.RootStatus
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

object RootShell {

    private val SU_CANDIDATES = listOf(
        "su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/data/adb/magisk/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
    )

    private val BUSYBOX_CANDIDATES = listOf(
        "/data/adb/magisk/busybox",
        "/data/adb/ksu/bin/busybox",
        "/data/adb/ap/bin/busybox",
        "/system/xbin/busybox",
        "/system/bin/busybox",
        "/sbin/busybox",
    )

    @Volatile
    private var cachedSuPath: String? = null

    @Volatile
    private var cachedUseMountMaster: Boolean = false

    fun shellQuote(value: String): String {
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun cachedSuPathPublic(): String = cachedSuPath ?: "su"
    fun cachedMountMasterPublic(): Boolean = cachedUseMountMaster

    private fun buildSuCommand(suPath: String, command: String, mountMaster: Boolean = cachedUseMountMaster): List<String> {
        return if (mountMaster) listOf(suPath, "-mm", "-c", command) else listOf(suPath, "-c", command)
    }

    suspend fun detectRoot(): RootStatus = withContext(Dispatchers.IO) {
        val suPath = findSuBinary()
        if (suPath == null) {
            return@withContext RootStatus(
                checked = true,
                available = false,
                suPath = "",
                manager = "Tidak ditemukan",
                details = "Binary `su` tidak ditemukan. Pastikan perangkat sudah di-root (Magisk / KernelSU / APatch).",
            )
        }

        // Check global mount namespace support (-mm) so chroot mounts stay visible across su calls
        val mmTest = execRaw(listOf(suPath, "-mm", "-c", "id"), timeoutSec = 10)
        val useMm = mmTest.exitCode == 0 && mmTest.stdout.contains("uid=0")

        val idResult = if (useMm) mmTest else execRaw(listOf(suPath, "-c", "id"), timeoutSec = 10)
        val granted = idResult.exitCode == 0 && idResult.stdout.contains("uid=0")
        if (!granted) {
            return@withContext RootStatus(
                checked = true,
                available = false,
                suPath = suPath,
                manager = "Ditolak",
                details = idResult.combined.ifBlank { "Akses root ditolak atau belum diberikan di manager root." },
            )
        }

        cachedSuPath = suPath
        cachedUseMountMaster = useMm

        val bbCheck = exec(
            command = BUSYBOX_CANDIDATES.joinToString(" || ") { "[ -x ${shellQuote(it)} ] && echo ${shellQuote(it)}" } +
                " || command -v busybox || true",
            timeoutSec = 8,
        )
        val busybox = bbCheck.stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        val managerCheck = exec(
            command = """
                if [ -d /data/adb/magisk ]; then echo "Magisk";
                elif [ -d /data/adb/ksu ]; then echo "KernelSU";
                elif [ -d /data/adb/ap ]; then echo "APatch";
                else echo "Root Generic"; fi
            """.trimIndent(),
            timeoutSec = 8,
        )
        val manager = managerCheck.stdout.trim().ifBlank { "Root Generic" }

        RootStatus(
            checked = true,
            available = true,
            suPath = suPath,
            mountMasterSupported = useMm,
            manager = manager,
            busyboxPath = busybox,
            details = buildString {
                append(idResult.stdout.lineSequence().firstOrNull().orEmpty())
                append(if (useMm) " • mount-master (-mm)" else " • default namespace")
            },
        )
    }

    suspend fun exec(
        command: String,
        timeoutSec: Long = 120,
    ): ShellResult = withContext(Dispatchers.IO) {
        val su = cachedSuPath ?: findSuBinary() ?: "su"
        execRaw(buildSuCommand(su, command), timeoutSec)
    }

    suspend fun execStreaming(
        command: String,
        timeoutSec: Long = 600,
        onLine: (String) -> Unit,
    ): ShellResult = withContext(Dispatchers.IO) {
        val su = cachedSuPath ?: findSuBinary() ?: "su"
        val process = try {
            ProcessBuilder(buildSuCommand(su, command))
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            return@withContext ShellResult(-1, "", e.message ?: "Gagal menjalankan su")
        }

        val collected = StringBuilder()
        val readerThread = Thread {
            try {
                // Read char-by-char and emit immediately on \n or \r so apk/curl/pip output streams live
                InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                    val lineBuf = StringBuilder()
                    val buf = CharArray(512)
                    while (true) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        for (i in 0 until n) {
                            val ch = buf[i]
                            if (ch == '\n' || ch == '\r') {
                                if (lineBuf.isNotEmpty()) {
                                    val line = lineBuf.toString()
                                    lineBuf.setLength(0)
                                    if (collected.length < 256_000) {
                                        collected.append(line).append('\n')
                                    }
                                    onLine(line)
                                }
                            } else {
                                lineBuf.append(ch)
                                if (lineBuf.length >= 2048) {
                                    val line = lineBuf.toString()
                                    lineBuf.setLength(0)
                                    if (collected.length < 256_000) {
                                        collected.append(line).append('\n')
                                    }
                                    onLine(line)
                                }
                            }
                        }
                    }
                    if (lineBuf.isNotEmpty()) {
                        val line = lineBuf.toString()
                        if (collected.length < 256_000) {
                            collected.append(line).append('\n')
                        }
                        onLine(line)
                    }
                }
            } catch (_: Exception) {
            }
        }
        readerThread.start()

        val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            readerThread.join(1000)
            onLine("ERROR: Command timeout setelah ${timeoutSec} detik")
            return@withContext ShellResult(-1, collected.toString(), "Command timeout (${timeoutSec}s)", timedOut = true)
        }
        readerThread.join(2000)
        ShellResult(process.exitValue(), collected.toString(), "")
    }

    private fun execRaw(command: List<String>, timeoutSec: Long): ShellResult {
        return try {
            val process = ProcessBuilder(command).start()
            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                try {
                    process.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val read = r.read(buf)
                            if (read <= 0) break
                            if (stdoutBuilder.length < 512_000) {
                                stdoutBuilder.append(buf, 0, read)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            val errThread = Thread {
                try {
                    process.errorStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val read = r.read(buf)
                            if (read <= 0) break
                            if (stderrBuilder.length < 256_000) {
                                stderrBuilder.append(buf, 0, read)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            outThread.start()
            errThread.start()

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(1000)
                errThread.join(1000)
                return ShellResult(
                    exitCode = -1,
                    stdout = stdoutBuilder.toString(),
                    stderr = "Timeout setelah ${timeoutSec} detik",
                    timedOut = true,
                )
            }
            outThread.join(2000)
            errThread.join(2000)
            ShellResult(
                exitCode = process.exitValue(),
                stdout = stdoutBuilder.toString(),
                stderr = stderrBuilder.toString(),
            )
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: "Gagal menjalankan perintah")
        }
    }

    private fun findSuBinary(): String? {
        for (candidate in SU_CANDIDATES) {
            if (candidate == "su") {
                val res = execRaw(listOf("which", "su"), 5)
                val path = res.stdout.trim()
                if (res.exitCode == 0 && path.isNotEmpty() && File(path).exists()) {
                    return path
                }
            } else if (File(candidate).exists()) {
                return candidate
            }
        }
        return null
    }

    fun normalizeChrootPath(rawPath: String): String {
        val cleaned = rawPath.trim().ifEmpty { "/" }
        val withLeading = if (cleaned.startsWith("/")) cleaned else "/$cleaned"
        val segments = mutableListOf<String>()
        for (part in withLeading.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments.add(part)
            }
        }
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }
}
