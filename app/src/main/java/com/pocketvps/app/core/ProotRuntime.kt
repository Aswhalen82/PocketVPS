package com.pocketvps.app.core

import android.content.Context
import android.os.Build
import android.system.Os
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Non-root Linux userspace runtime powered by bundled Android PRoot binaries
 * (nativeLibraryDir/libproot.so + libproot-loader.so) and pure-Java tar extraction.
 */
class ProotRuntime(
    private val context: Context,
    private val prefs: VpsPrefs,
) {
    @Volatile
    var activeContainerId: String = "default"

    val rootfsDir: File get() = resolveProotRootfsDir(context.filesDir, activeContainerId)
    val tmpDir: File get() = File(context.cacheDir, "proot_tmp")
    val l2sDir: File get() = resolveProotL2sDir(context.filesDir, activeContainerId)
    val fakeProcDir: File get() = File(context.filesDir, "proot-fake-proc")

    private val nativeLibDir: File get() = File(context.applicationInfo.nativeLibraryDir)
    val prootBinary: File get() = File(nativeLibDir, "libproot.so")
    val loaderBinary: File get() = File(nativeLibDir, "libproot-loader.so")

    @Volatile
    var isStarted: Boolean = false

    fun isAvailable(): Boolean = prootBinary.exists() && loaderBinary.exists()

    fun describeAvailability(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" }
        return if (isAvailable()) {
            "PRoot siap ($abi, tanpa root)"
        } else {
            "Binary PRoot tidak tersedia untuk ABI $abi (didukung: arm64-v8a, x86_64)"
        }
    }

    fun ensureDirsAndFakeProc() {
        rootfsDir.mkdirs()
        tmpDir.mkdirs()
        l2sDir.mkdirs()
        fakeProcDir.mkdirs()

        listOf(
            "proc", "sys", "dev", "dev/pts", "dev/shm",
            "tmp", "var/tmp", "var/cache/apk",
            "run/sshd", "run/nginx",
            "etc/pocketvps", "etc/apk", "etc/apt/apt.conf.d",
            "mnt/sdcard", "var/www/html", "var/www/apps", "root",
        ).forEach { rel ->
            File(rootfsDir, rel).mkdirs()
        }

        // Write synthetic /proc files for fields Android SELinux hides from non-root apps
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val statText = buildString {
            append("cpu  100 0 100 10000 0 0 0 0 0 0\n")
            repeat(cores) { idx ->
                append("cpu$idx 25 0 25 2500 0 0 0 0 0 0\n")
            }
            append("ctxt 1000\nbtime 1700000000\nprocesses 100\nprocs_running 1\nprocs_blocked 0\n")
        }
        File(fakeProcDir, "stat").writeText(statText)
        File(fakeProcDir, "loadavg").writeText("0.10 0.08 0.05 1/120 1\n")
        val uptimeSec = (android.os.SystemClock.elapsedRealtime() / 1000L).coerceAtLeast(1L)
        File(fakeProcDir, "uptime").writeText("$uptimeSec.00 ${(uptimeSec * cores)}.00\n")
    }

    fun buildProotEnv(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val env = linkedMapOf(
            "PROOT_LOADER" to loaderBinary.absolutePath,
            "PROOT_TMP_DIR" to tmpDir.absolutePath,
            "PROOT_L2S_DIR" to l2sDir.absolutePath,
            "HOME" to "/root",
            "TMPDIR" to "/tmp",
            "TERM" to "xterm-256color",
            "LANG" to "C.UTF-8",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        )
        if (prefs.prootNoSeccomp) {
            env["PROOT_NO_SECCOMP"] = "1"
        }
        env.putAll(extra)
        return env
    }

    fun buildProotCommand(
        guestCommand: String,
        cwd: String = "/root",
        interactive: Boolean = false,
    ): List<String> {
        ensureDirsAndFakeProc()
        val bindSdcard = prefs.bindSdcard && File("/storage/emulated/0").exists()
        val canReadProcStat = runCatching { File("/proc/stat").canRead() }.getOrDefault(false)
        val canReadProcLoad = runCatching { File("/proc/loadavg").canRead() }.getOrDefault(false)
        val canReadProcUptime = runCatching { File("/proc/uptime").canRead() }.getOrDefault(false)

        val args = mutableListOf(
            prootBinary.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "--root-id",
            "--rootfs=${rootfsDir.absolutePath}",
            "--cwd=$cwd",
            "-b", "/dev",
            "-b", "/dev/urandom:/dev/random",
            "-b", "/proc",
            "-b", "/proc/self/fd:/dev/fd",
            "-b", "/sys",
            "-b", "${tmpDir.absolutePath}:/dev/shm",
        )
        if (!canReadProcStat) args.addAll(listOf("-b", "${File(fakeProcDir, "stat").absolutePath}:/proc/stat"))
        if (!canReadProcLoad) args.addAll(listOf("-b", "${File(fakeProcDir, "loadavg").absolutePath}:/proc/loadavg"))
        if (!canReadProcUptime) args.addAll(listOf("-b", "${File(fakeProcDir, "uptime").absolutePath}:/proc/uptime"))
        if (bindSdcard) {
            args.addAll(listOf("-b", "/storage/emulated/0:/mnt/sdcard"))
        }

        val inner = buildString {
            append("umask 022 2>/dev/null || true\n")
            append("unset LD_PRELOAD LD_LIBRARY_PATH LD_DEBUG ANDROID_ROOT ANDROID_DATA ANDROID_RUNTIME_ROOT ANDROID_TZDATA_ROOT ANDROID_ART_ROOT BOOTCLASSPATH DEX2OATBOOTCLASSPATH SYSTEMSERVERCLASSPATH 2>/dev/null || true\n")
            append("export HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TERM=xterm-256color LANG=C.UTF-8 TMPDIR=/tmp\n")
            append("cd ${RootShell.shellQuote(cwd)} 2>/dev/null || cd /\n")
            append(guestCommand)
        }
        args.addAll(listOf("/bin/sh", "-c", inner))
        return args
    }

    fun buildProcessBuilder(
        guestCommand: String,
        cwd: String = "/root",
        interactive: Boolean = false,
    ): ProcessBuilder {
        val pb = ProcessBuilder(buildProotCommand(guestCommand, cwd, interactive))
            .redirectErrorStream(interactive)
        val env = pb.environment()
        // Remove Android linker overrides before invoking proot
        env.remove("LD_PRELOAD")
        env.remove("LD_LIBRARY_PATH")
        buildProotEnv().forEach { (k, v) -> env[k] = v }
        return pb
    }

    suspend fun exec(
        command: String,
        timeoutSec: Long = 180,
        cwd: String = "/root",
        onLine: ((String) -> Unit)? = null,
    ): ShellResult = withContext(Dispatchers.IO) {
        if (!isAvailable()) {
            val msg = describeAvailability()
            onLine?.invoke("ERROR: $msg")
            return@withContext ShellResult(-1, "", msg)
        }
        if (!File(rootfsDir, "bin").isDirectory) {
            val msg = "Rootfs PRoot belum terpasang. Buka tab Linux untuk memasang distro."
            onLine?.invoke("ERROR: $msg")
            return@withContext ShellResult(-1, "", msg)
        }
        val pb = buildProcessBuilder(command, cwd = cwd, interactive = onLine != null)
        runProcess(pb, timeoutSec, onLine)
    }

    suspend fun execHost(
        command: String,
        timeoutSec: Long = 60,
        onLine: ((String) -> Unit)? = null,
    ): ShellResult = withContext(Dispatchers.IO) {
        val pb = ProcessBuilder("/system/bin/sh", "-c", command)
            .redirectErrorStream(onLine != null)
        runProcess(pb, timeoutSec, onLine)
    }

    fun extractTarArchive(
        archiveFile: File,
        destDir: File,
        onLine: (String) -> Unit = {},
    ): ShellResult {
        return try {
            if (!destDir.exists()) destDir.mkdirs()
            val canonicalRoot = destDir.canonicalPath
            var count = 0

            FileInputStream(archiveFile).use { fis ->
                val buffered = BufferedInputStream(fis, 64 * 1024)
                val lower = archiveFile.name.lowercase()
                val unpacked: InputStream = when {
                    lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> XZCompressorInputStream(buffered, true)
                    lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> BZip2CompressorInputStream(buffered, true)
                    lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> GzipCompressorInputStream(buffered)
                    lower.endsWith(".tar") -> buffered
                    else -> GzipCompressorInputStream(buffered)
                }
                TarArchiveInputStream(unpacked).use { tis ->
                    var entry = tis.nextEntry
                    while (entry != null) {
                        val relName = entry.name.trimStart('/')
                        if (relName.isNotEmpty() && !relName.startsWith("dev/")) {
                            val outFile = safeResolveChild(destDir, canonicalRoot, relName)
                            if (outFile != null) {
                                when {
                                    entry.isDirectory -> {
                                        outFile.mkdirs()
                                        applySafeMode(outFile, entry.mode, isDir = true)
                                    }
                                    entry.isSymbolicLink -> {
                                        outFile.parentFile?.mkdirs()
                                        runCatching { outFile.delete() }
                                        createSymlinkSafe(entry.linkName, outFile)
                                    }
                                    entry.isLink -> {
                                        // Hardlinks are restricted on Android app_data_file; copy target safely instead
                                        outFile.parentFile?.mkdirs()
                                        val linkTarget = safeResolveChild(destDir, canonicalRoot, entry.linkName.trimStart('/'))
                                        if (linkTarget != null && linkTarget.isFile) {
                                            linkTarget.copyTo(outFile, overwrite = true)
                                            applySafeMode(outFile, entry.mode, isDir = false)
                                        }
                                    }
                                    entry.isFile -> {
                                        outFile.parentFile?.mkdirs()
                                        if (outFile.exists()) runCatching { outFile.delete() }
                                        FileOutputStream(outFile).use { fos ->
                                            tis.copyTo(fos, 32 * 1024)
                                        }
                                        applySafeMode(outFile, entry.mode, isDir = false)
                                    }
                                    else -> {
                                        // Skip device nodes / FIFOs in non-root PRoot mode
                                    }
                                }
                                count++
                                if (count % 1500 == 0) {
                                    onLine("Mengekstrak... ($count entry)")
                                }
                            }
                        }
                        entry = tis.nextEntry
                    }
                }
            }
            onLine("OK: Ekstraksi PRoot selesai ($count entry)")
            ShellResult(0, "Extracted $count entries", "")
        } catch (e: Exception) {
            onLine("ERROR: Gagal ekstrak rootfs: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal ekstrak arsip")
        }
    }

    private fun createSymlinkSafe(linkTarget: String, linkPath: File) {
        try {
            Os.symlink(linkTarget, linkPath.absolutePath)
        } catch (_: Throwable) {
            // Fallback on JVM unit tests where android.system.Os is stubbed
            runCatching {
                java.nio.file.Files.createSymbolicLink(
                    linkPath.toPath(),
                    java.nio.file.Paths.get(linkTarget),
                )
            }
        }
    }

    private fun applySafeMode(file: File, tarMode: Int, isDir: Boolean) {
        val masked = tarMode and 0x1FF // strip suid/sgid/sticky bits for non-root safety
        val finalMode = if (isDir) (masked or 0x1C0) else masked // ensure owner rwx on dirs
        try {
            Os.chmod(file.absolutePath, finalMode)
        } catch (_: Throwable) {
            runCatching {
                file.setReadable((finalMode and 0x100) != 0, false)
                file.setWritable((finalMode and 0x80) != 0, false)
                file.setExecutable((finalMode and 0x40) != 0, false)
            }
        }
    }

    private fun runProcess(
        pb: ProcessBuilder,
        timeoutSec: Long,
        onLine: ((String) -> Unit)?,
    ): ShellResult {
        return try {
            val process = pb.start()
            if (onLine != null) {
                val collected = StringBuilder()
                val readerThread = Thread {
                    try {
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
                                            if (collected.length < 256_000) collected.append(line).append('\n')
                                            onLine(line)
                                        }
                                    } else {
                                        lineBuf.append(ch)
                                        if (lineBuf.length >= 2048) {
                                            val line = lineBuf.toString()
                                            lineBuf.setLength(0)
                                            if (collected.length < 256_000) collected.append(line).append('\n')
                                            onLine(line)
                                        }
                                    }
                                }
                            }
                            if (lineBuf.isNotEmpty()) {
                                val line = lineBuf.toString()
                                if (collected.length < 256_000) collected.append(line).append('\n')
                                onLine(line)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }.apply { start() }

                val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    readerThread.join(1000)
                    onLine("ERROR: Command timeout setelah ${timeoutSec} detik")
                    return ShellResult(-1, collected.toString(), "Command timeout (${timeoutSec}s)", timedOut = true)
                }
                readerThread.join(2000)
                ShellResult(process.exitValue(), collected.toString(), "")
            } else {
                val outBuf = StringBuilder()
                val errBuf = StringBuilder()
                val tOut = Thread {
                    runCatching {
                        process.inputStream.bufferedReader().use { r ->
                            val b = CharArray(4096)
                            while (true) {
                                val k = r.read(b)
                                if (k <= 0) break
                                if (outBuf.length < 512_000) outBuf.append(b, 0, k)
                            }
                        }
                    }
                }.apply { start() }
                val tErr = Thread {
                    runCatching {
                        process.errorStream.bufferedReader().use { r ->
                            val b = CharArray(4096)
                            while (true) {
                                val k = r.read(b)
                                if (k <= 0) break
                                if (errBuf.length < 256_000) errBuf.append(b, 0, k)
                            }
                        }
                    }
                }.apply { start() }

                val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    tOut.join(1000)
                    tErr.join(1000)
                    return ShellResult(-1, outBuf.toString(), "Timeout setelah ${timeoutSec} detik", timedOut = true)
                }
                tOut.join(2000)
                tErr.join(2000)
                ShellResult(process.exitValue(), outBuf.toString(), errBuf.toString())
            }
        } catch (e: Exception) {
            onLine?.invoke("ERROR: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal menjalankan PRoot")
        }
    }

    companion object {
        fun safeResolveChild(destDir: File, canonicalRoot: String, relPath: String): File? {
            if (relPath.isBlank()) return null
            if (relPath.split('/').any { it == ".." }) return null
            val candidate = File(destDir, relPath)
            val parentCanon = candidate.parentFile?.canonicalPath ?: return null
            val fullCanon = File(parentCanon, candidate.name).path
            return if (fullCanon == canonicalRoot || fullCanon.startsWith(canonicalRoot + File.separator)) {
                candidate
            } else {
                null
            }
        }

        fun resolveEffectiveRuntime(
            requestedMode: com.pocketvps.app.model.RuntimeMode,
            rootAvailable: Boolean,
            prootAvailable: Boolean,
        ): String {
            return when (requestedMode) {
                com.pocketvps.app.model.RuntimeMode.ROOT_CHROOT -> "root"
                com.pocketvps.app.model.RuntimeMode.NON_ROOT_PROOT -> "proot"
                com.pocketvps.app.model.RuntimeMode.AUTO -> when {
                    rootAvailable -> "root"
                    prootAvailable -> "proot"
                    else -> "root"
                }
            }
        }

        fun effectiveSshPortForMode(requestedPort: Int, isProot: Boolean): Int {
            return if (isProot && requestedPort < 1024) 2222 else requestedPort
        }

        fun sanitizeContainerId(raw: String): String {
            val cleaned = raw.trim().lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
                .take(24)
            return cleaned.ifBlank { "default" }
        }

        fun resolveProotRootfsDir(filesDir: File, containerId: String): File {
            val id = sanitizeContainerId(containerId)
            return if (id == "default") {
                File(filesDir, "proot-rootfs")
            } else {
                File(filesDir, "proot-containers/$id")
            }
        }

        fun resolveProotL2sDir(filesDir: File, containerId: String): File {
            val id = sanitizeContainerId(containerId)
            return if (id == "default") {
                File(filesDir, "proot-l2s")
            } else {
                File(filesDir, "proot-containers/$id-l2s")
            }
        }
    }
}
