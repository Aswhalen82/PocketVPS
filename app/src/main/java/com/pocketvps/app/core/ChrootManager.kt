package com.pocketvps.app.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.AlpineReleaseInfo
import com.pocketvps.app.model.DistroPreset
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
    val proot = ProotRuntime(context, prefs)

    @Volatile
    var useProotMode: Boolean = false

    @Volatile
    var activeContainerId: String = "default"
        set(value) {
            val clean = ProotRuntime.sanitizeContainerId(value)
            field = clean
            proot.activeContainerId = clean
        }

    val activeRootRootfsDir: String
        get() = resolveRootRootfsDir(activeContainerId)

    val activeRootfsDir: String
        get() = if (useProotMode) proot.rootfsDir.absolutePath else activeRootRootfsDir

    suspend fun execHost(
        command: String,
        timeoutSec: Long = 60,
        onLine: ((String) -> Unit)? = null,
    ): ShellResult {
        return if (useProotMode) {
            proot.execHost(command, timeoutSec, onLine)
        } else if (onLine != null) {
            RootShell.execStreaming(command, timeoutSec, onLine)
        } else {
            RootShell.exec(command, timeoutSec)
        }
    }

    fun detectAlpineArch(): String = mapAbiToAlpineArch(Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
    fun detectDebianArch(): String = mapAbiToDebianArch(Build.SUPPORTED_ABIS.firstOrNull().orEmpty())

    fun detectCloudflaredArch(): String {
        return when (detectAlpineArch()) {
            "aarch64" -> "arm64"
            "armv7", "armhf" -> "arm"
            "x86_64" -> "amd64"
            "x86" -> "386"
            else -> "arm64"
        }
    }

    private fun dirSizeMb(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        try {
            dir.walkTopDown().maxDepth(8).forEach { f ->
                if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
                    total += f.length()
                }
            }
        } catch (_: Throwable) {
        }
        return total / (1024L * 1024L)
    }

    suspend fun inspectStatus(busyboxPath: String = ""): RootfsInfo = withContext(Dispatchers.IO) {
        val activeDir = activeRootfsDir
        val map: Map<String, String>
        val installed: Boolean
        val mounted: Boolean

        if (useProotMode) {
            val rDir = proot.rootfsDir
            installed = File(rDir, "bin").isDirectory &&
                (File(rDir, "etc/os-release").exists() || File(rDir, "etc/alpine-release").exists())
            mounted = installed && proot.isStarted
            val osRel = File(rDir, "etc/os-release")
            val alpRel = File(rDir, "etc/alpine-release")
            val distro = when {
                osRel.isFile -> osRel.readLines().firstOrNull { it.startsWith("PRETTY_NAME=") }
                    ?.substringAfter("=")?.trim()?.trim('"').orEmpty()
                alpRel.isFile -> "Alpine Linux ${alpRel.readText().trim()}"
                else -> ""
            }
            val sshPidFile = File(rDir, "run/sshd.pid")
            val sshPid = runCatching {
                sshPidFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                    ?.takeIf { File("/proc/$it").exists() }
            }.getOrNull()
            val nginxRunning = File(rDir, "run/nginx.pid").takeIf { it.isFile }
                ?.runCatching { readText().trim().toIntOrNull()?.let { File("/proc/$it").exists() } }
                ?.getOrNull() == true
            map = mapOf(
                "DISTRO" to distro,
                "SIZE_MB" to if (installed) dirSizeMb(rDir).toString() else "0",
                "SSH_PID" to (sshPid?.toString().orEmpty()),
                "NGINX" to if (nginxRunning) "1" else "0",
            )
        } else {
            val check = RootShell.exec(
                command = """
                    ROOTFS=${RootShell.shellQuote(activeRootRootfsDir)}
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
                    if [ -d "${'$'}ROOTFS" ]; then
                        du -sm "${'$'}ROOTFS" 2>/dev/null | awk '{print "SIZE_MB=" ${'$'}1}'
                    fi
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
                """.trimIndent(),
                timeoutSec = 20,
            )
            map = parseKeyValues(check.stdout)
            installed = map["INSTALLED"] == "1"
            mounted = map["MOUNTED"] == "1"
        }

        var pkgManager = "apk"
        var sshInstalled = false
        var cfdInstalled = false
        var pm2Installed = false
        val installedStacks = mutableMapOf<String, String>()

        // Detect binaries & versions strictly INSIDE chroot / PRoot to avoid host-side broken symlink issues
        if (installed && (!useProotMode || proot.isAvailable())) {
            val probe = execInChroot(
                command = """
                    if command -v apk >/dev/null 2>&1; then echo "PKG=apk";
                    elif command -v apt-get >/dev/null 2>&1; then echo "PKG=apt";
                    elif command -v pacman >/dev/null 2>&1; then echo "PKG=pacman";
                    else echo "PKG=unknown"; fi

                    command -v sshd >/dev/null 2>&1 && echo "SSH_BIN=1" || echo "SSH_BIN=0"
                    command -v cloudflared >/dev/null 2>&1 && echo "CFD_BIN=1" || echo "CFD_BIN=0"
                    command -v pm2 >/dev/null 2>&1 && echo "PM2_BIN=1" || echo "PM2_BIN=0"

                    if command -v nginx >/dev/null 2>&1; then
                        V=$(nginx -v 2>&1 | sed 's/.*\///' | head -n1)
                        echo "STK_web=${'$'}{V:-terpasang}"
                    fi
                    if command -v node >/dev/null 2>&1 && command -v npm >/dev/null 2>&1; then
                        echo "STK_node=$(node -v 2>/dev/null || echo terpasang)"
                    fi
                    if command -v python3 >/dev/null 2>&1 && (command -v pip3 >/dev/null 2>&1 || python3 -m pip --version >/dev/null 2>&1); then
                        echo "STK_python=$(python3 --version 2>&1 | awk '{print ${'$'}2}' || echo terpasang)"
                    fi
                    if command -v node >/dev/null 2>&1 && command -v npm >/dev/null 2>&1 && command -v pm2 >/dev/null 2>&1; then
                        echo "STK_pm2=pm2 $(pm2 -v 2>/dev/null | tail -n1 || echo ok)"
                    fi
                    if command -v node >/dev/null 2>&1 && command -v ffmpeg >/dev/null 2>&1 && command -v git >/dev/null 2>&1 && command -v pm2 >/dev/null 2>&1; then
                        echo "STK_wabot=Node $(node -v 2>/dev/null) + FFmpeg"
                    fi
                    if command -v php >/dev/null 2>&1 || command -v php83 >/dev/null 2>&1; then
                        PV=$( (php -v 2>/dev/null || php83 -v 2>/dev/null) | head -n1 | awk '{print ${'$'}2}')
                        echo "STK_php=${'$'}{PV:-terpasang}"
                    fi
                    if command -v git >/dev/null 2>&1 && command -v gcc >/dev/null 2>&1 && command -v make >/dev/null 2>&1; then
                        GV=$(git --version 2>/dev/null | awk '{print ${'$'}3}')
                        echo "STK_dev=git ${'$'}{GV:-ok}"
                    fi
                    if command -v sqlite3 >/dev/null 2>&1 && command -v redis-server >/dev/null 2>&1; then
                        RV=$(redis-server --version 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(${'$'}i~/^v=/){print ${'$'}i}}' | head -n1)
                        echo "STK_db=redis ${'$'}{RV:-ok}"
                    fi
                    if command -v go >/dev/null 2>&1; then
                        echo "STK_go=$(go version 2>/dev/null | awk '{print ${'$'}3}' || echo terpasang)"
                    fi
                """.trimIndent(),
                timeoutSec = 25,
            )
            if (probe.isSuccess) {
                val pmap = parseKeyValues(probe.stdout)
                pkgManager = pmap["PKG"].orEmpty().ifBlank { "apk" }
                sshInstalled = pmap["SSH_BIN"] == "1"
                cfdInstalled = pmap["CFD_BIN"] == "1"
                pm2Installed = pmap["PM2_BIN"] == "1"
                pmap.forEach { (k, v) ->
                    if (k.startsWith("STK_") && v.isNotBlank()) {
                        installedStacks[k.removePrefix("STK_")] = v
                    }
                }
            }
        }

        RootfsInfo(
            installed = installed,
            mounted = mounted,
            distro = map["DISTRO"].orEmpty().ifBlank {
                if (installed) {
                    if (useProotMode) "Linux PRoot (Non-Root)" else "Linux Chroot"
                } else "Belum terpasang"
            },
            pkgManager = pkgManager,
            arch = detectAlpineArch(),
            path = activeDir,
            sizeMb = map["SIZE_MB"]?.toLongOrNull() ?: 0L,
            sshInstalled = sshInstalled,
            sshRunning = !map["SSH_PID"].isNullOrBlank(),
            sshPid = map["SSH_PID"]?.toIntOrNull(),
            nginxRunning = map["NGINX"] == "1",
            cloudflaredInstalled = cfdInstalled,
            pm2Installed = pm2Installed,
            installedStacks = installedStacks,
        )
    }

    suspend fun fetchLatestAlpineRelease(arch: String = detectAlpineArch()): AlpineReleaseInfo =
        withContext(Dispatchers.IO) {
            val yamlUrl = "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/$arch/latest-releases.yaml"
            val yamlText = httpGetText(yamlUrl)
            parseAlpineMiniRootfsYaml(yamlText, arch)
                ?: throw IllegalStateException("Entry alpine-minirootfs untuk arch $arch tidak ditemukan")
        }

    suspend fun fetchUbuntuBaseRelease(arch: String = detectDebianArch()): AlpineReleaseInfo =
        withContext(Dispatchers.IO) {
            val sumsUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/SHA256SUMS"
            val text = httpGetText(sumsUrl)
            parseUbuntuBaseSha256Sums(text, arch)
                ?: throw IllegalStateException("Image Ubuntu 24.04 base untuk arch $arch tidak ditemukan")
        }

    suspend fun fetchLxcRelease(distroPath: String, displayName: String, arch: String = detectDebianArch()): AlpineReleaseInfo =
        withContext(Dispatchers.IO) {
            val baseUrl = "https://images.linuxcontainers.org/images/$distroPath/$arch/default/"
            val listing = httpGetText(baseUrl)
            val latestDir = parseLatestLxcTimestamp(listing)
                ?: throw IllegalStateException("Tidak menemukan build terbaru untuk $displayName ($arch)")
            val dirUrl = "$baseUrl$latestDir/"
            val shaText = runCatching { httpGetText("${dirUrl}SHA256SUMS") }.getOrDefault("")
            val sha256 = parseGenericSha256Sums(shaText, "rootfs.tar.xz")
            AlpineReleaseInfo(
                version = latestDir,
                arch = arch,
                fileName = "${distroPath.replace('/', '-')}-rootfs.tar.xz",
                downloadUrl = "${dirUrl}rootfs.tar.xz",
                sizeBytes = 0L,
                sha256 = sha256,
            )
        }

    suspend fun installDistro(
        distroId: String,
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit,
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        try {
            val release = when (distroId) {
                "alpine" -> {
                    val arch = detectAlpineArch()
                    onProgress(0.05f, "Mencari Alpine Linux terbaru ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Alpine Linux ($arch)...")
                    fetchLatestAlpineRelease(arch)
                }
                "ubuntu24" -> {
                    val arch = detectDebianArch()
                    onProgress(0.05f, "Mencari Ubuntu 24.04 LTS ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Ubuntu 24.04 LTS Base ($arch)...")
                    fetchUbuntuBaseRelease(arch)
                }
                "debian12" -> {
                    val arch = detectDebianArch()
                    onProgress(0.05f, "Mencari Debian 12 Bookworm ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Debian 12 Bookworm ($arch)...")
                    fetchLxcRelease("debian/bookworm", "Debian 12", arch)
                }
                "debian13" -> {
                    val arch = detectDebianArch()
                    onProgress(0.05f, "Mencari Debian 13 Trixie ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Debian 13 Trixie ($arch)...")
                    fetchLxcRelease("debian/trixie", "Debian 13", arch)
                }
                "kali" -> {
                    val arch = detectDebianArch()
                    onProgress(0.05f, "Mencari Kali Linux terbaru ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Kali Linux ($arch)...")
                    fetchLxcRelease("kali/current", "Kali Linux", arch)
                }
                "arch" -> {
                    val arch = detectDebianArch()
                    onProgress(0.05f, "Mencari Arch Linux terbaru ($arch)...")
                    onLine("==> [1/4] Mengambil metadata Arch Linux ($arch)...")
                    fetchLxcRelease("archlinux/current", "Arch Linux", arch)
                }
                else -> return@withContext ShellResult(-1, "", "Distro tidak dikenal: $distroId")
            }

            onLine("OK: Ditemukan ${release.fileName} (${release.version})")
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
                    if (pct >= lastReportedPct + 20 || pct == 100) {
                        lastReportedPct = pct
                        onLine("Download: $pct%")
                    }
                },
            )
            if (release.sha256.isNotBlank()) {
                onLine("OK: Checksum SHA-256 terverifikasi")
            } else {
                onLine("OK: Unduhan selesai (${cacheFile.length() / (1024 * 1024)} MB)")
            }

            onProgress(0.65f, "Mengekstrak rootfs ke $activeRootfsDir...")
            onLine("==> [3/4] Mengekstrak rootfs (menggantikan rootfs lama jika ada)...")
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, cleanOld = true, onLine = onLine)
            cacheFile.delete()
            if (!result.isSuccess) {
                onLine("ERROR: Gagal ekstrak rootfs: ${result.combined}")
                logs.error(TAG, "Gagal ekstrak rootfs: ${result.combined}")
                return@withContext result
            }

            onProgress(0.90f, "Konfigurasi DNS, hosts, package manager...")
            onLine("==> [4/4] Konfigurasi DNS, hosts, grup jaringan Android & package manager...")
            configureBaseSystem()
            onProgress(1.0f, "${release.fileName} siap digunakan!")
            onLine("OK: Distro $distroId (${release.version}) berhasil dipasang!")
            logs.ok(TAG, "Distro $distroId berhasil dipasang")
            ShellResult(0, "Distro $distroId terpasang di $activeRootfsDir", "")
        } catch (e: Exception) {
            onLine("ERROR: ${e.message ?: "Gagal memasang distro $distroId"}")
            logs.error(TAG, "Gagal memasang $distroId: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal memasang distro")
        }
    }

    suspend fun installAlpineLatest(
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit,
        onLine: (String) -> Unit = {},
    ): ShellResult = installDistro("alpine", busyboxPath, onProgress, onLine)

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
                    if (pct >= lastPct + 20 || pct == 100) {
                        lastPct = pct
                        onLine("Download: $pct%")
                    }
                },
            )
            onProgress(0.7f, "Mengekstrak $fileName...")
            onLine("==> [2/3] Mengekstrak $fileName...")
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, cleanOld = true, onLine = onLine)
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
            val uriName = uri.lastPathSegment?.lowercase().orEmpty()
            val ext = when {
                uriName.endsWith(".tar.xz") || uriName.endsWith(".txz") -> ".tar.xz"
                uriName.endsWith(".tar.bz2") || uriName.endsWith(".tbz2") -> ".tar.bz2"
                uriName.endsWith(".tar") -> ".tar"
                else -> ".tar.gz"
            }
            val cacheFile = File(context.cacheDir, "imported-rootfs$ext")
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
            val result = extractTarballToRootfs(cacheFile.absolutePath, busyboxPath, cleanOld = true, onLine = onLine)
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
        cleanOld: Boolean = false,
        onLine: (String) -> Unit = {},
    ): ShellResult {
        unmount()
        if (useProotMode) {
            val rDir = proot.rootfsDir
            if (cleanOld && rDir.exists()) {
                onLine("==> Membersihkan rootfs PRoot lama...")
                rDir.deleteRecursively()
            }
            proot.ensureDirsAndFakeProc()
            val res = proot.extractTarArchive(File(archivePath), rDir, onLine)
            if (res.isSuccess) {
                proot.ensureDirsAndFakeProc()
            }
            return res
        }
        val tarBin = if (busyboxPath.isNotBlank()) "${RootShell.shellQuote(busyboxPath)} tar" else "tar"
        val xzBin = if (busyboxPath.isNotBlank()) "${RootShell.shellQuote(busyboxPath)} xz" else "xz"
        val lower = archivePath.lowercase()
        val qArchive = RootShell.shellQuote(archivePath)
        val qRootfs = RootShell.shellQuote(activeRootRootfsDir)
        val extractCmd = when {
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> """
                if $xzBin -dc $qArchive 2>/dev/null | $tarBin -xf - -C $qRootfs 2>&1; then
                    true
                elif command -v xz >/dev/null 2>&1 && xz -dc $qArchive | tar -xf - -C $qRootfs 2>&1; then
                    true
                elif $tarBin -xJf $qArchive -C $qRootfs 2>&1; then
                    true
                elif tar -xJf $qArchive -C $qRootfs 2>&1; then
                    true
                else
                    echo "ERROR: Perangkat tidak memiliki utilitas xz untuk mengekstrak .tar.xz. Coba Ubuntu 24.04 (.tar.gz) atau Alpine (.tar.gz), atau pasang BusyBox dengan dukungan xz." >&2
                    exit 1
                fi
            """.trimIndent()
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") ->
                "$tarBin -xjf $qArchive -C $qRootfs 2>&1 || tar -xjf $qArchive -C $qRootfs 2>&1"
            lower.endsWith(".tar") ->
                "$tarBin -xf $qArchive -C $qRootfs 2>&1 || tar -xf $qArchive -C $qRootfs 2>&1"
            else ->
                "$tarBin -xzf $qArchive -C $qRootfs 2>&1 || tar -xzf $qArchive -C $qRootfs 2>&1"
        }

        val cleanCmd = if (cleanOld) {
            "rm -rf $qRootfs"
        } else {
            "true"
        }

        val script = """
            set -e
            mkdir -p ${RootShell.shellQuote(BASE_DIR)}
            $cleanCmd
            mkdir -p $qRootfs
            chmod 755 ${RootShell.shellQuote(BASE_DIR)} $qRootfs
            $extractCmd
            mkdir -p $qRootfs/proc \
                     $qRootfs/sys \
                     $qRootfs/dev/pts \
                     $qRootfs/dev/shm \
                     $qRootfs/tmp \
                     $qRootfs/var/tmp \
                     $qRootfs/var/cache/apk \
                     $qRootfs/run/sshd \
                     $qRootfs/run/nginx \
                     $qRootfs/etc/pocketvps \
                     $qRootfs/mnt/sdcard \
                     $qRootfs/var/www/html \
                     $qRootfs/var/www/apps
            chmod 1777 $qRootfs/tmp $qRootfs/var/tmp $qRootfs/dev/shm
            chmod 755 $qRootfs
            echo "Ekstraksi selesai."
        """.trimIndent()
        return RootShell.execStreaming(script, timeoutSec = 360, onLine = onLine)
    }

    private suspend fun configureBaseSystem() {
        if (useProotMode) {
            val rDir = proot.rootfsDir
            proot.ensureDirsAndFakeProc()
            val resolv = File(rDir, "etc/resolv.conf")
            runCatching { if (java.nio.file.Files.isSymbolicLink(resolv.toPath())) resolv.delete() }
            resolv.parentFile?.mkdirs()
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n")
            File(rDir, "etc/hosts").writeText("127.0.0.1 localhost pocketvps\n::1       localhost pocketvps\n")
            File(rDir, "etc/hostname").writeText("pocketvps\n")
            val alpineRel = File(rDir, "etc/alpine-release")
            if (alpineRel.isFile) {
                val ver = alpineRel.readText().trim()
                val parts = ver.split('.')
                val branch = if (parts.size >= 2) "v${parts[0]}.${parts[1]}" else "latest-stable"
                File(rDir, "etc/apk/repositories").apply {
                    parentFile?.mkdirs()
                    writeText("http://dl-cdn.alpinelinux.org/alpine/$branch/main\nhttp://dl-cdn.alpinelinux.org/alpine/$branch/community\n")
                }
            }
            val aptDir = File(rDir, "etc/apt/apt.conf.d")
            if (aptDir.exists() || File(rDir, "etc/apt").exists()) {
                aptDir.mkdirs()
                File(aptDir, "99pocketvps").writeText("APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\nAcquire::http::Timeout \"30\";\n")
            }
            val pacConf = File(rDir, "etc/pacman.conf")
            if (pacConf.isFile) {
                val txt = pacConf.readText()
                if (!txt.contains("DisableSandbox")) {
                    pacConf.writeText(txt.replace("[options]", "[options]\nDisableSandbox"))
                }
            }
            val services = File(rDir, "etc/pocketvps/services.sh")
            if (!services.exists()) {
                services.parentFile?.mkdirs()
                services.writeText("#!/bin/sh\n# Custom startup script PocketVPS (Non-Root PRoot)\n")
                services.setExecutable(true, false)
            }
            val idx = File(rDir, "var/www/html/index.html")
            if (!idx.exists()) {
                idx.parentFile?.mkdirs()
                idx.writeText("<h1>PocketVPS Linux PRoot (Non-Root) Aktif!</h1>\n")
            }
            return
        }
        val script = """
            ROOTFS=${RootShell.shellQuote(activeRootRootfsDir)}
            mkdir -p "${'$'}ROOTFS/etc" "${'$'}ROOTFS/etc/pocketvps" "${'$'}ROOTFS/etc/apk" "${'$'}ROOTFS/etc/apt/apt.conf.d"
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
            # Alpine repo defaults (main + community over HTTP to avoid missing ca-certificates issues)
            if [ -f "${'$'}ROOTFS/etc/alpine-release" ]; then
                VER=$(cat "${'$'}ROOTFS/etc/alpine-release" | tr -d '[:space:]')
                BRANCH="v$(echo "${'$'}VER" | cut -d. -f1,2)"
                cat > "${'$'}ROOTFS/etc/apk/repositories" <<EOF
http://dl-cdn.alpinelinux.org/alpine/${'$'}BRANCH/main
http://dl-cdn.alpinelinux.org/alpine/${'$'}BRANCH/community
EOF
            fi
            # Debian / Ubuntu / Kali: disable apt sandbox drop to _apt (Android paranoid network blocks _apt without GID 3003!)
            if [ -d "${'$'}ROOTFS/etc/apt" ]; then
                cat > "${'$'}ROOTFS/etc/apt/apt.conf.d/99pocketvps" <<'EOF'
APT::Sandbox::User "root";
Acquire::Retries "3";
Acquire::http::Timeout "30";
EOF
            fi
            # Arch Linux: disable Landlock sandbox on Android kernels
            if [ -f "${'$'}ROOTFS/etc/pacman.conf" ]; then
                grep -q '^DisableSandbox' "${'$'}ROOTFS/etc/pacman.conf" || sed -i '/^\[options\]/a DisableSandbox' "${'$'}ROOTFS/etc/pacman.conf" 2>/dev/null || true
            fi
            # Android paranoid networking groups
            if [ -f "${'$'}ROOTFS/etc/group" ]; then
                grep -q ':3003:' "${'$'}ROOTFS/etc/group" || echo "aid_inet:x:3003:root,_apt,nobody" >> "${'$'}ROOTFS/etc/group"
                grep -q ':3004:' "${'$'}ROOTFS/etc/group" || echo "aid_net_raw:x:3004:root" >> "${'$'}ROOTFS/etc/group"
                grep -q ':3005:' "${'$'}ROOTFS/etc/group" || echo "aid_net_admin:x:3005:root" >> "${'$'}ROOTFS/etc/group"
            fi
            if [ ! -f "${'$'}ROOTFS/etc/pocketvps/services.sh" ]; then
                cat > "${'$'}ROOTFS/etc/pocketvps/services.sh" <<'EOF'
#!/bin/sh
# Custom startup script PocketVPS — dijalankan otomatis setelah rootfs di-mount.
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
        if (useProotMode) {
            if (!proot.isAvailable()) {
                val msg = proot.describeAvailability()
                onLine("ERROR: $msg")
                return@withContext ShellResult(-1, "", msg)
            }
            if (!File(proot.rootfsDir, "bin").isDirectory) {
                val msg = "Rootfs PRoot belum terpasang di ${proot.rootfsDir.absolutePath}"
                onLine("ERROR: $msg")
                return@withContext ShellResult(-1, "", msg)
            }
            proot.ensureDirsAndFakeProc()
            val resolv = File(proot.rootfsDir, "etc/resolv.conf")
            runCatching { if (java.nio.file.Files.isSymbolicLink(resolv.toPath())) resolv.delete() }
            resolv.parentFile?.mkdirs()
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n")
            onLine("==> Memverifikasi eksekusi PRoot non-root...")
            val verify = proot.exec("echo OK", timeoutSec = 20)
            return@withContext if (verify.isSuccess && verify.stdout.contains("OK")) {
                proot.isStarted = true
                onLine("OK: PRoot siap (non-root, exec verified)")
                logs.ok(TAG, "PRoot non-root siap (${proot.rootfsDir.absolutePath})")
                ShellResult(0, "PROOT_OK", "")
            } else {
                proot.isStarted = false
                val err = verify.combined.ifBlank { "Gagal menjalankan /bin/sh di PRoot (coba aktifkan mode kompatibilitas NO_SECCOMP di Setelan)." }
                onLine("ERROR: $err")
                logs.error(TAG, "PRoot verify gagal: $err")
                ShellResult(-1, "", err)
            }
        }
        val bindSdcard = prefs.bindSdcard
        val script = """
            set -e
            ROOTFS=${RootShell.shellQuote(activeRootRootfsDir)}
            if [ ! -d "${'$'}ROOTFS/bin" ]; then
                echo "ERROR: Rootfs belum terpasang di ${'$'}ROOTFS" >&2
                exit 1
            fi
            if ! grep -q " ${'$'}ROOTFS " /proc/mounts 2>/dev/null; then
                mount --bind "${'$'}ROOTFS" "${'$'}ROOTFS" 2>/dev/null || true
                mount -o remount,exec,suid,dev "${'$'}ROOTFS" 2>/dev/null || true
            fi
            mkdir -p "${'$'}ROOTFS/proc" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/dev" \
                     "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/tmp" \
                     "${'$'}ROOTFS/var/tmp" "${'$'}ROOTFS/var/cache/apk" \
                     "${'$'}ROOTFS/run/sshd" "${'$'}ROOTFS/run/nginx" \
                     "${'$'}ROOTFS/var/www/apps" "${'$'}ROOTFS/etc/pocketvps"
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
            # Ensure resolv.conf isn't a broken symlink (systemd-resolved in Ubuntu/Debian images)
            rm -f "${'$'}ROOTFS/etc/resolv.conf" 2>/dev/null || true
            printf "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n" > "${'$'}ROOTFS/etc/resolv.conf"
            chmod 644 "${'$'}ROOTFS/etc/resolv.conf"
            if chroot "${'$'}ROOTFS" /bin/sh -c "echo OK" >/dev/null 2>&1; then
                echo "MOUNT_OK (exec verified)"
            else
                echo "ERROR: Gagal eksekusi /bin/sh di dalam chroot (periksa /data noexec atau ABI CPU)" >&2
                exit 1
            fi
        """.trimIndent()
        val res = RootShell.execStreaming(script, timeoutSec = 30, onLine = onLine)
        if (res.isSuccess) {
            logs.ok(TAG, "Linux chroot berhasil di-mount ($activeRootRootfsDir)")
        } else {
            logs.error(TAG, "Gagal mount chroot: ${res.combined}")
        }
        res
    }

    suspend fun unmount(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        if (useProotMode) {
            proot.isStarted = false
            val res = proot.execHost("pkill -f 'libproot.so' 2>/dev/null || true; echo 'UNMOUNT_OK'", timeoutSec = 15, onLine = onLine)
            logs.info(TAG, "Sesi PRoot dihentikan")
            return@withContext res
        }
        val script = """
            ROOTFS=${RootShell.shellQuote(activeRootRootfsDir)}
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
        if (useProotMode) {
            return@withContext proot.exec(command, timeoutSec = timeoutSec, onLine = onLine)
        }
        val fullCmd = buildChrootExecCommand(command, activeRootRootfsDir)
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
                        apk add --no-cache --no-progress openssh openssh-sftp-server bash curl wget nano htop ca-certificates tzdata shadow sudo coreutils procps iproute2 unzip jq
                    elif command -v apt-get >/dev/null 2>&1; then
                        export DEBIAN_FRONTEND=noninteractive
                        apt-get update
                        apt-get install -y openssh-server bash curl wget nano htop ca-certificates tzdata sudo iproute2 procps unzip jq
                    elif command -v pacman >/dev/null 2>&1; then
                        pacman-key --init 2>/dev/null || true
                        pacman-key --populate archlinuxarm archlinux 2>/dev/null || true
                        pacman -Sy --noconfirm openssh bash curl wget nano htop ca-certificates tzdata sudo iproute2 procps-ng unzip jq
                    else
                        echo "ERROR: Package manager apk/apt-get/pacman tidak ditemukan" >&2
                        exit 1
                    fi
                    echo "OK: Paket dasar berhasil terpasang."
                """.trimIndent())
            }
            val res = execInChroot(cmd, timeoutSec = 600, onLine = onLine)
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
        val port = ProotRuntime.effectiveSshPortForMode(prefs.sshPort, useProotMode)
        val rootPass = prefs.sshRootPassword
        val authKey = prefs.sshAuthorizedKey
        val escapedPass = RootShell.shellQuote("root:$rootPass")
        val escapedKey = RootShell.shellQuote(authKey)
        val extraProot = if (useProotMode) "\nStrictModes no\nUsePAM no" else ""
        val cmd = """
            set -e
            mkdir -p /run/sshd /var/empty /root/.ssh /etc/ssh
            chmod 755 /var/empty 2>/dev/null || true
            chmod 700 /root/.ssh 2>/dev/null || true
            ssh-keygen -A
            cat > /etc/ssh/sshd_config <<EOF
Port $port
ListenAddress 0.0.0.0
PermitRootLogin yes
PasswordAuthentication ${if (prefs.sshPasswordAuthEnabled) "yes" else "no"}
PubkeyAuthentication yes
AuthorizedKeysFile .ssh/authorized_keys
Subsystem sftp internal-sftp
X11Forwarding no
AllowTcpForwarding yes
ClientAliveInterval 60
ClientAliveCountMax 3
PidFile /run/sshd.pid$extraProot
EOF
            echo $escapedPass | chpasswd 2>/dev/null || true
            if [ -n $escapedKey ]; then
                printf '%s\n' $escapedKey > /root/.ssh/authorized_keys
                chmod 600 /root/.ssh/authorized_keys
            fi
            echo "SSH_CONFIG_OK (port $port)"
        """.trimIndent()
        val res = execInChroot(cmd, timeoutSec = 60)
        if (res.isSuccess) logs.ok(TAG, "Konfigurasi OpenSSH diperbarui (port $port)")
        res
    }

    suspend fun startSshd(onLine: (String) -> Unit = {}): ShellResult = withContext(Dispatchers.IO) {
        val port = ProotRuntime.effectiveSshPortForMode(prefs.sshPort, useProotMode)
        if (useProotMode && prefs.sshPort < 1024) {
            onLine("WARN: Mode Non-Root tidak bisa bind port ${prefs.sshPort}. Otomatis memakai port $port.")
        }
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
                echo "OK: SSHD aktif (PID $(cat /run/sshd.pid)) di port $port"
            else
                echo "ERROR: SSHD gagal dijalankan" >&2
                exit 1
            fi
        """.trimIndent()
        val res = execInChroot(cmd, timeoutSec = 30, onLine = onLine)
        if (res.isSuccess) {
            logs.ok(TAG, "OpenSSH server aktif di port $port")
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

            val apkList = stack.apkPackages.joinToString(" ") { RootShell.shellQuote(it) }
            val aptList = stack.aptPackages.joinToString(" ") { RootShell.shellQuote(it) }
            val pacList = stack.pacmanPackages.joinToString(" ") { RootShell.shellQuote(it) }
            logs.info(TAG, "Memasang stack ${stack.title}")

            val postPart = if (stack.postInstallCommand.isNotBlank()) {
                """
                    echo "==> Menjalankan konfigurasi lanjutan..."
                    ${stack.postInstallCommand}
                """.trimIndent()
            } else ""

            val verifyPart = if (stack.verifyCommand.isNotBlank()) {
                """
                    echo "==> [4/4] Memverifikasi instalasi..."
                    ${stack.verifyCommand}
                """.trimIndent()
            } else {
                "echo '==> [4/4] Selesai.'"
            }

            val cmd = buildString {
                append(buildApkPrepShellSnippet())
                append('\n')
                append("""
                    echo "==> [3/4] Memasang stack ${stack.title}..."
                    if command -v apk >/dev/null 2>&1; then
                        apk add --no-cache --no-progress $apkList
                    elif command -v apt-get >/dev/null 2>&1; then
                        export DEBIAN_FRONTEND=noninteractive
                        apt-get update
                        apt-get install -y $aptList
                    elif command -v pacman >/dev/null 2>&1; then
                        pacman -Sy --noconfirm $pacList
                    else
                        echo "ERROR: Package manager apk/apt-get/pacman tidak dikenali" >&2
                        exit 1
                    fi
                    $postPart
                    $verifyPart
                    echo "OK: Stack ${stack.title} berhasil dipasang!"
                """.trimIndent())
            }
            val res = execInChroot(cmd, timeoutSec = 720, onLine = onLine)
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
        if (useProotMode) {
            val ok = proot.rootfsDir.deleteRecursively()
            proot.l2sDir.deleteRecursively()
            logs.warn(TAG, "Rootfs PRoot telah dihapus")
            return@withContext if (ok || !proot.rootfsDir.exists()) ShellResult(0, "DELETED", "") else ShellResult(-1, "", "Gagal menghapus rootfs PRoot")
        }
        val res = RootShell.exec("rm -rf ${RootShell.shellQuote(activeRootRootfsDir)} && echo 'DELETED'", timeoutSec = 60)
        if (res.isSuccess) logs.warn(TAG, "Rootfs Linux telah dihapus")
        res
    }

    suspend fun deleteContainerStorage(containerId: String, runtime: String): ShellResult = withContext(Dispatchers.IO) {
        val cleanId = ProotRuntime.sanitizeContainerId(containerId)
        if (cleanId == activeContainerId) {
            unmount()
        }
        if (runtime == "proot") {
            val rDir = ProotRuntime.resolveProotRootfsDir(context.filesDir, cleanId)
            val l2s = ProotRuntime.resolveProotL2sDir(context.filesDir, cleanId)
            val ok = (!rDir.exists() || rDir.deleteRecursively()) && (!l2s.exists() || l2s.deleteRecursively())
            logs.warn(TAG, "Container PRoot '$cleanId' dibersihkan")
            return@withContext if (ok) ShellResult(0, "DELETED", "") else ShellResult(-1, "", "Gagal menghapus container PRoot $cleanId")
        }
        val target = resolveRootRootfsDir(cleanId)
        val res = RootShell.exec(
            """
                ROOTFS=${RootShell.shellQuote(target)}
                for d in /proc/[0-9]*; do
                    r=$(readlink "${'$'}d/root" 2>/dev/null)
                    if [ "${'$'}r" = "${'$'}ROOTFS" ]; then
                        kill -TERM "${'$'}{d#/proc/}" 2>/dev/null || true
                    fi
                done
                sleep 1
                for mp in "${'$'}ROOTFS/mnt/sdcard" "${'$'}ROOTFS/dev/shm" "${'$'}ROOTFS/dev/pts" "${'$'}ROOTFS/dev" "${'$'}ROOTFS/sys" "${'$'}ROOTFS/proc" "${'$'}ROOTFS"; do
                    if grep -q " ${'$'}mp " /proc/mounts 2>/dev/null; then
                        umount "${'$'}mp" 2>/dev/null || umount -l "${'$'}mp" 2>/dev/null || true
                    fi
                done
                rm -rf "${'$'}ROOTFS" && echo 'DELETED'
            """.trimIndent(),
            timeoutSec = 60,
        )
        if (res.isSuccess) logs.warn(TAG, "Container rootfs '$cleanId' dihapus")
        res
    }

    // --- Safe Chroot / PRoot File Manager helpers ---

    private fun resolveSafeProotFile(chrootPath: String): File? {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val root = proot.rootfsDir
        val rel = norm.trimStart('/')
        return if (rel.isEmpty()) root else ProotRuntime.safeResolveChild(root, root.canonicalPath, rel)
    }

    suspend fun listFiles(chrootPath: String): List<Map<String, Any>> = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        if (useProotMode) {
            val dir = resolveSafeProotFile(norm) ?: return@withContext emptyList()
            if (!dir.isDirectory) return@withContext emptyList()
            val children = dir.listFiles() ?: return@withContext emptyList()
            return@withContext children.map { f ->
                val isSym = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
                val kind = when {
                    isSym -> "link"
                    f.isDirectory -> "dir"
                    else -> "file"
                }
                val modeStr = buildString {
                    append(if (f.isDirectory) 'd' else if (isSym) 'l' else '-')
                    append(if (f.canRead()) 'r' else '-')
                    append(if (f.canWrite()) 'w' else '-')
                    append(if (f.canExecute()) 'x' else '-')
                }
                mapOf(
                    "name" to f.name,
                    "path" to if (norm == "/") "/${f.name}" else "$norm/${f.name}",
                    "type" to kind,
                    "size" to if (f.isFile) f.length() else 0L,
                    "mode" to modeStr,
                )
            }.sortedWith(compareBy({ it["type"] != "dir" }, { (it["name"] as String).lowercase() }))
        }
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
            if (useProotMode) {
                val f = resolveSafeProotFile(norm) ?: return@withContext Result.failure(IllegalArgumentException("Path tidak valid"))
                if (!f.isFile) return@withContext Result.failure(IllegalStateException("File tidak ditemukan"))
                return@withContext runCatching {
                    java.io.FileInputStream(f).use { inp ->
                        val buf = ByteArray(maxBytes)
                        val n = inp.read(buf)
                        if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
                    }
                }
            }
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
            if (useProotMode) {
                val f = resolveSafeProotFile(norm) ?: return@withContext ShellResult(-1, "", "Path tidak valid")
                return@withContext try {
                    f.parentFile?.mkdirs()
                    f.writeText(content)
                    ShellResult(0, "OK", "")
                } catch (e: Exception) {
                    ShellResult(-1, "", e.message ?: "Gagal menulis file")
                }
            }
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
            if (useProotMode) {
                val f = resolveSafeProotFile(norm) ?: return@withContext ShellResult(-1, "", "Path tidak valid")
                return@withContext try {
                    f.parentFile?.mkdirs()
                    sourceTemp.copyTo(f, overwrite = true)
                    ShellResult(0, "OK", "")
                } catch (e: Exception) {
                    ShellResult(-1, "", e.message ?: "Gagal upload file")
                }
            }
            val target = resolveHostPath(norm)
            RootShell.exec(
                "mkdir -p \"\$(dirname ${RootShell.shellQuote(target)})\" && cp ${RootShell.shellQuote(sourceTemp.absolutePath)} ${RootShell.shellQuote(target)} && chmod 644 ${RootShell.shellQuote(target)}",
                timeoutSec = 60,
            )
        }

    suspend fun stageDownloadFile(chrootPath: String): File? = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        if (useProotMode) {
            val f = resolveSafeProotFile(norm) ?: return@withContext null
            if (!f.isFile) return@withContext null
            val stage = File(context.cacheDir, "dl_${System.nanoTime()}")
            return@withContext runCatching {
                f.copyTo(stage, overwrite = true)
                stage
            }.getOrNull()
        }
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
        if (useProotMode) {
            val f = resolveSafeProotFile(norm) ?: return@withContext ShellResult(-1, "", "Path tidak valid")
            return@withContext if (f.mkdirs() || f.isDirectory) ShellResult(0, "OK", "") else ShellResult(-1, "", "Gagal membuat folder")
        }
        val target = resolveHostPath(norm)
        RootShell.exec("mkdir -p ${RootShell.shellQuote(target)}", timeoutSec = 10)
    }

    suspend fun deletePath(chrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        if (norm == "/" || norm in PROTECTED_PATHS) {
            return@withContext ShellResult(-1, "", "Path sistem dilindungi: $norm")
        }
        if (useProotMode) {
            val f = resolveSafeProotFile(norm) ?: return@withContext ShellResult(-1, "", "Path tidak valid")
            return@withContext if (!f.exists() || f.deleteRecursively()) ShellResult(0, "OK", "") else ShellResult(-1, "", "Gagal menghapus $norm")
        }
        val target = resolveHostPath(norm)
        RootShell.exec("rm -rf ${RootShell.shellQuote(target)}", timeoutSec = 30)
    }

    suspend fun renamePath(oldChrootPath: String, newChrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val oldNorm = RootShell.normalizeChrootPath(oldChrootPath)
        val newNorm = RootShell.normalizeChrootPath(newChrootPath)
        if (oldNorm == "/" || oldNorm in PROTECTED_PATHS || newNorm == "/") {
            return@withContext ShellResult(-1, "", "Path sistem dilindungi")
        }
        if (useProotMode) {
            val src = resolveSafeProotFile(oldNorm) ?: return@withContext ShellResult(-1, "", "Path asal tidak valid")
            val dst = resolveSafeProotFile(newNorm) ?: return@withContext ShellResult(-1, "", "Path tujuan tidak valid")
            return@withContext if (src.renameTo(dst)) ShellResult(0, "OK", "") else ShellResult(-1, "", "Gagal mengganti nama")
        }
        val src = resolveHostPath(oldNorm)
        val dst = resolveHostPath(newNorm)
        RootShell.exec("mv ${RootShell.shellQuote(src)} ${RootShell.shellQuote(dst)} 2>&1", timeoutSec = 20)
    }

    suspend fun chmodPath(chrootPath: String, octalMode: String): ShellResult = withContext(Dispatchers.IO) {
        val cleanMode = octalMode.trim()
        if (!Regex("^[0-7]{3,4}$").matches(cleanMode)) {
            return@withContext ShellResult(-1, "", "Mode octal tidak valid (contoh: 644, 755, 600)")
        }
        if (useProotMode) {
            val f = resolveSafeProotFile(chrootPath) ?: return@withContext ShellResult(-1, "", "Path tidak valid")
            val modeInt = cleanMode.toInt(8) and 0x1FF
            return@withContext try {
                android.system.Os.chmod(f.absolutePath, modeInt)
                ShellResult(0, "OK", "")
            } catch (e: Exception) {
                ShellResult(-1, "", e.message ?: "Gagal chmod")
            }
        }
        val target = resolveHostPath(RootShell.normalizeChrootPath(chrootPath))
        RootShell.exec("chmod $cleanMode ${RootShell.shellQuote(target)} 2>&1", timeoutSec = 15)
    }

    suspend fun extractArchive(chrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val parent = norm.substringBeforeLast('/').ifBlank { "/" }
        val lower = norm.lowercase()
        val qSrc = RootShell.shellQuote(norm)
        val qDst = RootShell.shellQuote(parent)
        val cmd = when {
            lower.endsWith(".zip") -> """
                if command -v unzip >/dev/null 2>&1; then
                    unzip -oq $qSrc -d $qDst
                elif command -v python3 >/dev/null 2>&1; then
                    python3 -m zipfile -e $qSrc $qDst
                else
                    echo "ERROR: unzip belum terpasang" >&2; exit 1
                fi
                echo "OK: Ekstrak zip selesai ke $parent"
            """.trimIndent()
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                "tar -xzf $qSrc -C $qDst && echo 'OK: Ekstrak tar.gz selesai ke $parent'"
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") ->
                "tar -xJf $qSrc -C $qDst && echo 'OK: Ekstrak tar.xz selesai ke $parent'"
            lower.endsWith(".tar") ->
                "tar -xf $qSrc -C $qDst && echo 'OK: Ekstrak tar selesai ke $parent'"
            else -> "echo 'ERROR: Format arsip tidak didukung (gunakan .zip/.tar.gz/.tar.xz/.tar)' >&2; exit 1"
        }
        execInChroot(cmd, timeoutSec = 180)
    }

    suspend fun createZip(chrootPath: String): ShellResult = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        if (norm == "/") return@withContext ShellResult(-1, "", "Tidak bisa mengkompres root /")
        val parent = norm.substringBeforeLast('/').ifBlank { "/" }
        val baseName = norm.substringAfterLast('/')
        val outZip = "$parent/$baseName.zip"
        val cmd = """
            set -e
            cd ${RootShell.shellQuote(parent)}
            if command -v zip >/dev/null 2>&1; then
                zip -r ${RootShell.shellQuote(outZip)} ${RootShell.shellQuote(baseName)}
            elif command -v python3 >/dev/null 2>&1; then
                python3 -c "import shutil; shutil.make_archive(${RootShell.shellQuote("$parent/$baseName")}, 'zip', ${RootShell.shellQuote(parent)}, ${RootShell.shellQuote(baseName)})"
            else
                tar -czf ${RootShell.shellQuote("$parent/$baseName.tar.gz")} ${RootShell.shellQuote(baseName)}
                echo "OK: Tersimpan sebagai $parent/$baseName.tar.gz"
                exit 0
            fi
            echo "OK: Tersimpan sebagai $outZip"
        """.trimIndent()
        execInChroot(cmd, timeoutSec = 180)
    }

    suspend fun searchFiles(baseChrootPath: String, query: String): List<Map<String, Any>> = withContext(Dispatchers.IO) {
        val norm = RootShell.normalizeChrootPath(baseChrootPath)
        val q = query.trim()
        if (q.isEmpty()) return@withContext listFiles(norm)
        val res = execInChroot(
            "find ${RootShell.shellQuote(norm)} -maxdepth 3 -iname ${RootShell.shellQuote("*$q*")} 2>/dev/null | head -n 60",
            timeoutSec = 15,
        )
        if (!res.isSuccess) return@withContext emptyList()
        res.stdout.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != norm }
            .map { path ->
                mapOf(
                    "name" to path.substringAfterLast('/'),
                    "path" to path,
                    "type" to "file",
                    "size" to 0L,
                    "mode" to "match",
                )
            }
            .toList()
    }

    suspend fun generateSshKeypair(overwrite: Boolean = false): ShellResult = withContext(Dispatchers.IO) {
        val cmd = """
            set -e
            mkdir -p /root/.ssh
            chmod 700 /root/.ssh
            if [ -f /root/.ssh/id_ed25519 ] && [ "${if (overwrite) "1" else "0"}" = "0" ]; then
                echo "OK: Keypair Ed25519 sudah ada"
            else
                rm -f /root/.ssh/id_ed25519 /root/.ssh/id_ed25519.pub
                ssh-keygen -t ed25519 -N "" -C "pocketvps@$(hostname)" -f /root/.ssh/id_ed25519
            fi
            cat /root/.ssh/id_ed25519.pub
        """.trimIndent()
        execInChroot(cmd, timeoutSec = 20)
    }

    suspend fun readSshPublicKey(): String = withContext(Dispatchers.IO) {
        val res = execInChroot("cat /root/.ssh/id_ed25519.pub 2>/dev/null || true", timeoutSec = 10)
        res.stdout.trim()
    }

    suspend fun readAuthorizedKeys(): String = withContext(Dispatchers.IO) {
        val res = execInChroot("cat /root/.ssh/authorized_keys 2>/dev/null || true", timeoutSec = 10)
        res.stdout.trim()
    }

    suspend fun saveAuthorizedKeys(content: String): ShellResult = withContext(Dispatchers.IO) {
        val escaped = RootShell.shellQuote(content.trim())
        execInChroot(
            """
                set -e
                mkdir -p /root/.ssh
                chmod 700 /root/.ssh
                printf '%s\n' $escaped > /root/.ssh/authorized_keys
                chmod 600 /root/.ssh/authorized_keys
                echo "OK: authorized_keys disimpan"
            """.trimIndent(),
            timeoutSec = 15,
        )
    }

    suspend fun listActiveSshSessions(): List<String> = withContext(Dispatchers.IO) {
        val res = execInChroot("who 2>/dev/null || true", timeoutSec = 10)
        res.stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun resolveHostPath(chrootPath: String): String {
        val norm = RootShell.normalizeChrootPath(chrootPath)
        val base = activeRootfsDir
        return if (norm == "/") base else "$base$norm"
    }

    private fun httpGetText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} dari $urlStr")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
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
            readTimeout = 90_000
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

        val DISTRO_PRESETS = listOf(
            DistroPreset(
                id = "alpine",
                name = "Alpine Linux (Terbaru)",
                badge = "RINGAN",
                description = "Super cepat & hemat RAM (~4 MB). Ideal untuk SSH, Nginx, Python & Bot WA Baileys.",
                approxSize = "~4 MB",
                pkgManager = "apk",
                recommended = true,
                ramEstimateMb = 64,
            ),
            DistroPreset(
                id = "ubuntu24",
                name = "Ubuntu 24.04 LTS",
                badge = "POPULER",
                description = "glibc penuh (.tar.gz). Paling kompatibel untuk modul npm native, sharp, Bot WA & script Linux.",
                approxSize = "~30 MB",
                pkgManager = "apt",
                ramEstimateMb = 180,
            ),
            DistroPreset(
                id = "debian12",
                name = "Debian 12 Bookworm",
                badge = "STABIL",
                description = "Standar server VPS stabil jangka panjang (LXC .tar.xz).",
                approxSize = "~80 MB",
                pkgManager = "apt",
                ramEstimateMb = 150,
            ),
            DistroPreset(
                id = "debian13",
                name = "Debian 13 Trixie",
                badge = "BARU",
                description = "Debian versi baru dengan paket modern (LXC .tar.xz).",
                approxSize = "~85 MB",
                pkgManager = "apt",
                ramEstimateMb = 160,
            ),
            DistroPreset(
                id = "kali",
                name = "Kali Linux",
                badge = "SECURITY",
                description = "Berbasis Debian rolling untuk kebutuhan lab jaringan & pentest legal (LXC .tar.xz).",
                approxSize = "~110 MB",
                pkgManager = "apt",
                ramEstimateMb = 256,
            ),
            DistroPreset(
                id = "arch",
                name = "Arch Linux",
                badge = "ROLLING",
                description = "Paket selalu paling baru dengan pacman (LXC .tar.xz).",
                approxSize = "~130 MB",
                pkgManager = "pacman",
                ramEstimateMb = 192,
            ),
        )

        val PACKAGE_STACKS = listOf(
            PackageStack(
                id = "web",
                title = "Nginx Web Server",
                description = "Host website statis, reverse proxy, dan multi-port web dari file/Git.",
                apkPackages = listOf("nginx", "unzip", "jq"),
                aptPackages = listOf("nginx", "unzip", "jq"),
                pacmanPackages = listOf("nginx", "unzip", "jq"),
                verifyCommand = "mkdir -p /run/nginx && nginx -v 2>&1",
                ramEstimateMb = 48,
            ),
            PackageStack(
                id = "node",
                title = "Node.js + npm",
                description = "Runtime Express, API JavaScript, atau Bot WhatsApp/Discord.",
                apkPackages = listOf("nodejs", "npm"),
                aptPackages = listOf("nodejs", "npm"),
                pacmanPackages = listOf("nodejs", "npm"),
                verifyCommand = "node -v && npm -v",
                ramEstimateMb = 128,
            ),
            PackageStack(
                id = "wabot",
                title = "Bot WA & Media Tools",
                description = "Lengkap untuk Baileys/sticker bot: Node.js, npm, Git, FFmpeg, ImageMagick, WebP & PM2.",
                apkPackages = listOf("nodejs", "npm", "git", "ffmpeg", "imagemagick", "libwebp-tools", "tmux", "screen"),
                aptPackages = listOf("nodejs", "npm", "git", "ffmpeg", "imagemagick", "webp", "tmux", "screen"),
                pacmanPackages = listOf("nodejs", "npm", "git", "ffmpeg", "imagemagick", "libwebp", "tmux", "screen"),
                postInstallCommand = "if ! command -v pm2 >/dev/null 2>&1; then npm install -g pm2 --no-audit --no-fund; fi",
                verifyCommand = "node -v && ffmpeg -version | head -n1 && pm2 -v",
                ramEstimateMb = 256,
            ),
            PackageStack(
                id = "pm2",
                title = "PM2 Process Manager",
                description = "Jaga bot WA, API Node.js/Python tetap hidup 24/7 & auto-restart jika crash.",
                apkPackages = listOf("nodejs", "npm", "tmux", "screen", "jq"),
                aptPackages = listOf("nodejs", "npm", "tmux", "screen", "jq"),
                pacmanPackages = listOf("nodejs", "npm", "tmux", "screen", "jq"),
                postInstallCommand = "npm install -g pm2 --no-audit --no-fund",
                verifyCommand = "pm2 -v",
                ramEstimateMb = 128,
            ),
            PackageStack(
                id = "python",
                title = "Python 3 + Pip",
                description = "Jalankan Flask, FastAPI, bot Telegram/Discord, atau script otomasi.",
                apkPackages = listOf("python3", "py3-pip", "py3-virtualenv"),
                aptPackages = listOf("python3", "python3-pip", "python3-venv"),
                pacmanPackages = listOf("python", "python-pip"),
                verifyCommand = "python3 --version && (pip3 --version || python3 -m pip --version)",
                ramEstimateMb = 96,
            ),
            PackageStack(
                id = "php",
                title = "PHP 8.3 + FPM + Composer",
                description = "Jalankan website PHP, API ringan, atau proyek Laravel.",
                apkPackages = listOf("php83", "php83-fpm", "php83-curl", "php83-mbstring", "php83-openssl", "php83-mysqli", "php83-pdo_sqlite", "composer"),
                aptPackages = listOf("php", "php-fpm", "php-curl", "php-mbstring", "php-mysql", "php-sqlite3", "composer"),
                pacmanPackages = listOf("php", "php-fpm", "composer"),
                verifyCommand = "(php -v || php83 -v) | head -n1",
                ramEstimateMb = 128,
            ),
            PackageStack(
                id = "dev",
                title = "Git & Build Essentials",
                description = "Clone repo GitHub, compile binary C/C++, zip/unzip, dan tmux.",
                apkPackages = listOf("git", "make", "gcc", "musl-dev", "tmux", "unzip", "zip", "rsync", "jq"),
                aptPackages = listOf("git", "build-essential", "tmux", "unzip", "zip", "rsync", "jq"),
                pacmanPackages = listOf("git", "base-devel", "tmux", "unzip", "zip", "rsync", "jq"),
                verifyCommand = "git --version && gcc --version | head -n1 && tmux -V",
                ramEstimateMb = 160,
            ),
            PackageStack(
                id = "db",
                title = "SQLite, Redis & MariaDB Client",
                description = "Database lokal ringan, cache in-memory & client SQL jarak jauh.",
                apkPackages = listOf("sqlite", "redis", "mariadb-client"),
                aptPackages = listOf("sqlite3", "redis-server", "mariadb-client"),
                pacmanPackages = listOf("sqlite", "redis", "mariadb-clients"),
                verifyCommand = "sqlite3 --version && redis-server --version",
                ramEstimateMb = 192,
            ),
            PackageStack(
                id = "go",
                title = "Go (Golang)",
                description = "Compile & jalankan service API cepat atau bot berbasis Go.",
                apkPackages = listOf("go"),
                aptPackages = listOf("golang"),
                pacmanPackages = listOf("go"),
                verifyCommand = "go version",
                ramEstimateMb = 160,
            ),
        )

        fun evaluateRamFit(requiredMb: Int, availMb: Long): com.pocketvps.app.model.RamFit {
            if (availMb <= 0L) return com.pocketvps.app.model.RamFit.OK
            return when {
                availMb < requiredMb -> com.pocketvps.app.model.RamFit.LOW
                availMb < (requiredMb * 3L) / 2L -> com.pocketvps.app.model.RamFit.TIGHT
                else -> com.pocketvps.app.model.RamFit.OK
            }
        }

        fun buildChrootExecCommand(command: String, rootfsDir: String = ROOTFS_DIR): String {
            val innerScript = buildString {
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
            echo "==> [2/4] Memeriksa ruang disk, DNS, lock & repository..."
            mkdir -p /tmp /var/tmp /var/cache/apk /etc/apk
            chmod 1777 /tmp /var/tmp 2>/dev/null || true
            df -h / 2>/dev/null | tail -n 1 | awk '{print "Disk /: terpakai " ${'$'}3 " / " ${'$'}2 " (sisa " ${'$'}4 ")"}' || true
            rm -f /etc/resolv.conf 2>/dev/null || true
            printf "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n" > /etc/resolv.conf
            chmod 644 /etc/resolv.conf
            if [ -f /lib/apk/db/lock ] && ! pgrep -x apk >/dev/null 2>&1; then
                echo "WARN: Menghapus stale lock /lib/apk/db/lock..."
                rm -f /lib/apk/db/lock
            fi
            if [ -d /etc/apt/apt.conf.d ]; then
                printf 'APT::Sandbox::User "root";\nAcquire::Retries "3";\n' > /etc/apt/apt.conf.d/99pocketvps
            fi
            if command -v apk >/dev/null 2>&1; then
                if [ -f /etc/alpine-release ]; then
                    VER=$(cat /etc/alpine-release | tr -d '[:space:]')
                    BRANCH="v$(echo "${'$'}VER" | cut -d. -f1,2)"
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

        fun mapAbiToDebianArch(abi: String): String {
            return when (abi.lowercase()) {
                "arm64-v8a", "aarch64" -> "arm64"
                "armeabi-v7a", "arm", "armeabi" -> "armhf"
                "x86_64" -> "amd64"
                "x86" -> "i386"
                else -> "arm64"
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

        fun parseUbuntuBaseSha256Sums(sums: String, arch: String): AlpineReleaseInfo? {
            val pattern = Regex("(?m)^([a-f0-9]{64})\\s+\\*?(ubuntu-base-(24\\.04(?:\\.\\d+)?)-base-$arch\\.tar\\.gz)\\s*$")
            val matches = pattern.findAll(sums).toList()
            val latest = matches.maxByOrNull { m ->
                val ver = m.groupValues[3].split('.').map { it.toIntOrNull() ?: 0 }
                ver.getOrElse(2) { 0 }
            } ?: return null
            val sha = latest.groupValues[1]
            val file = latest.groupValues[2]
            val version = latest.groupValues[3]
            return AlpineReleaseInfo(
                version = version,
                arch = arch,
                fileName = file,
                downloadUrl = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/$file",
                sizeBytes = 0L,
                sha256 = sha,
            )
        }

        fun parseLatestLxcTimestamp(htmlListing: String): String? {
            val matches = Regex("202\\d{5}_\\d{2}:\\d{2}").findAll(htmlListing).map { it.value }.toList()
            return matches.maxOrNull()
        }

        fun parseGenericSha256Sums(sums: String, targetFileName: String): String {
            return Regex("(?m)^([a-f0-9]{64})\\s+\\*?(?:\\./)?${Regex.escape(targetFileName)}\\s*$")
                .find(sums)?.groupValues?.getOrNull(1).orEmpty()
        }

        fun resolveRootRootfsDir(containerId: String): String {
            val id = ProotRuntime.sanitizeContainerId(containerId)
            return if (id == "default") ROOTFS_DIR else "$BASE_DIR/containers/$id"
        }

        fun ensureDefaultContainer(
            list: List<com.pocketvps.app.model.ContainerInfo>,
            defaultRuntime: String,
        ): List<com.pocketvps.app.model.ContainerInfo> {
            return if (list.any { it.id == "default" }) list
            else listOf(
                com.pocketvps.app.model.ContainerInfo(
                    id = "default",
                    name = "Default",
                    runtime = defaultRuntime,
                ),
            ) + list
        }

        fun parseContainersJson(
            raw: String,
            defaultRuntime: String = "root",
        ): List<com.pocketvps.app.model.ContainerInfo> {
            if (raw.isBlank()) return ensureDefaultContainer(emptyList(), defaultRuntime)
            val parsed = runCatching {
                val arr = org.json.JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = ProotRuntime.sanitizeContainerId(o.optString("id"))
                    val name = o.optString("name").trim().ifBlank { if (id == "default") "Default" else id }
                    val rt = o.optString("runtime", defaultRuntime).takeIf { it == "root" || it == "proot" } ?: defaultRuntime
                    com.pocketvps.app.model.ContainerInfo(
                        id = id,
                        name = name,
                        runtime = rt,
                        distro = o.optString("distro", "Belum terpasang"),
                        path = o.optString("path", ""),
                        sizeMb = o.optLong("sizeMb", 0L),
                    )
                }.distinctBy { it.id }
            }.getOrDefault(emptyList())
            return ensureDefaultContainer(parsed, defaultRuntime)
        }

        fun serializeContainersJson(list: List<com.pocketvps.app.model.ContainerInfo>): String {
            val arr = org.json.JSONArray()
            list.forEach { c ->
                arr.put(org.json.JSONObject().apply {
                    put("id", ProotRuntime.sanitizeContainerId(c.id))
                    put("name", c.name.trim().ifBlank { c.id })
                    put("runtime", c.runtime)
                    put("distro", c.distro)
                    put("path", c.path)
                    put("sizeMb", c.sizeMb)
                })
            }
            return arr.toString()
        }
    }
}
