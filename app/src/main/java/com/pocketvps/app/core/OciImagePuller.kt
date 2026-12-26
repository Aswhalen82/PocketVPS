package com.pocketvps.app.core

import android.content.Context
import android.os.Build
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.model.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class OciImageRef(
    val registry: String,
    val repository: String,
    val tag: String,
) {
    val displayName: String get() = "$registry/$repository:$tag"
    val slug: String get() = ProotRuntime.sanitizeContainerId(repository.substringAfterLast('/') + "-" + tag)
}

/**
 * Daemonless OCI / Docker Hub image puller. Resolves manifests via Registry v2 API,
 * downloads compressed layer tarballs, verifies SHA-256 digests, and extracts them
 * directly into a container rootfs (supports Docker Hub & GHCR anonymous pulls).
 */
class OciImagePuller(
    private val context: Context,
    private val chroot: ChrootManager,
    private val logs: LogStore,
) {

    suspend fun pullImageIntoActiveContainer(
        rawRef: String,
        busyboxPath: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> },
        onLine: (String) -> Unit = {},
    ): ShellResult = withContext(Dispatchers.IO) {
        val ref = parseImageRef(rawRef)
        val arch = mapAbiToOciArch(Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
        val cacheDir = File(context.cacheDir, "oci").apply { mkdirs() }
        try {
            onProgress(0.05f, "Mengambil token registry untuk ${ref.repository}...")
            onLine("==> [1/4] Menghubungi ${ref.registry} untuk ${ref.repository}:${ref.tag} ($arch)...")
            val token = fetchAnonymousToken(ref)

            val manifestAccept = listOf(
                "application/vnd.oci.image.index.v1+json",
                "application/vnd.docker.distribution.manifest.list.v2+json",
                "application/vnd.oci.image.manifest.v1+json",
                "application/vnd.docker.distribution.manifest.v2+json",
            ).joinToString(",")
            val manifestUrl = "https://${ref.registry}/v2/${ref.repository}/manifests/${ref.tag}"
            val rawManifest = httpGetText(manifestUrl, token, manifestAccept)

            val selectedDigest = selectManifestDigest(rawManifest, arch)
            val imageManifest = if (selectedDigest != null) {
                onLine("==> Memilih manifest $arch: ${selectedDigest.take(19)}...")
                val singleUrl = "https://${ref.registry}/v2/${ref.repository}/manifests/$selectedDigest"
                httpGetText(
                    singleUrl,
                    token,
                    "application/vnd.oci.image.manifest.v1+json,application/vnd.docker.distribution.manifest.v2+json",
                )
            } else {
                rawManifest
            }

            val layers = parseLayerDigests(imageManifest)
            if (layers.isEmpty()) {
                val msg = "Tidak menemukan layer rootfs pada manifest ${ref.displayName}"
                onLine("ERROR: $msg")
                return@withContext ShellResult(-1, "", msg)
            }

            onLine("OK: Ditemukan ${layers.size} layer untuk diunduh.")
            val layerFiles = mutableListOf<File>()
            layers.forEachIndexed { idx, digest ->
                val pctBase = 0.1f + (idx.toFloat() / layers.size.toFloat()) * 0.55f
                onProgress(pctBase, "Mengunduh layer ${idx + 1}/${layers.size}...")
                onLine("==> [2/4] Unduh layer ${idx + 1}/${layers.size} (${digest.take(19)})...")
                val blobUrl = "https://${ref.registry}/v2/${ref.repository}/blobs/$digest"
                val file = File(cacheDir, "layer_${idx}.tar.gz")
                downloadBlobVerified(blobUrl, token, digest, file)
                layerFiles.add(file)
            }

            onProgress(0.70f, "Mengekstrak ${layerFiles.size} layer ke container...")
            onLine("==> [3/4] Mengekstrak layer ke ${chroot.activeRootfsDir}...")
            chroot.unmount()

            if (chroot.useProotMode) {
                val rDir = chroot.proot.rootfsDir
                if (rDir.exists()) rDir.deleteRecursively()
                chroot.proot.ensureDirsAndFakeProc()
                for ((idx, lf) in layerFiles.withIndex()) {
                    onLine("Ekstrak layer ${idx + 1}/${layerFiles.size}...")
                    val res = chroot.proot.extractTarArchive(lf, rDir, onLine)
                    if (!res.isSuccess) return@withContext res
                }
                chroot.proot.ensureDirsAndFakeProc()
                writeMinimalBaseConfigProot(rDir)
            } else {
                val rDir = chroot.activeRootRootfsDir
                val qRoot = RootShell.shellQuote(rDir)
                val tarBin = if (busyboxPath.isNotBlank()) "${RootShell.shellQuote(busyboxPath)} tar" else "tar"
                val prep = RootShell.exec(
                    "set -e && rm -rf $qRoot && mkdir -p $qRoot && chmod 755 $qRoot",
                    timeoutSec = 30,
                )
                if (!prep.isSuccess) return@withContext prep
                for ((idx, lf) in layerFiles.withIndex()) {
                    val qFile = RootShell.shellQuote(lf.absolutePath)
                    onLine("Ekstrak layer ${idx + 1}/${layerFiles.size}...")
                    val res = RootShell.execStreaming(
                        "$tarBin -xzf $qFile -C $qRoot 2>&1 || tar -xzf $qFile -C $qRoot 2>&1 || tar -xf $qFile -C $qRoot 2>&1",
                        timeoutSec = 240,
                        onLine = onLine,
                    )
                    if (!res.isSuccess) return@withContext res
                }
                val fixCmd = """
                    mkdir -p $qRoot/proc $qRoot/sys $qRoot/dev/pts $qRoot/dev/shm $qRoot/tmp $qRoot/var/tmp $qRoot/run/sshd $qRoot/etc/pocketvps $qRoot/var/www/html $qRoot/var/www/apps
                    chmod 1777 $qRoot/tmp $qRoot/var/tmp $qRoot/dev/shm 2>/dev/null || true
                    printf "nameserver 1.1.1.1\nnameserver 8.8.8.8\n" > $qRoot/etc/resolv.conf
                    printf "127.0.0.1 localhost pocketvps\n" > $qRoot/etc/hosts
                    echo "pocketvps" > $qRoot/etc/hostname
                """.trimIndent()
                RootShell.exec(fixCmd, timeoutSec = 20)
            }

            onProgress(1.0f, "Image ${ref.repository}:${ref.tag} siap!")
            onLine("==> [4/4] Konfigurasi DNS & hosts selesai.")
            onLine("OK: Image OCI ${ref.repository}:${ref.tag} berhasil diekstrak ke ${chroot.activeRootfsDir}!")
            logs.ok(TAG, "Pull OCI berhasil: ${ref.displayName}")
            ShellResult(0, "OCI ${ref.displayName} siap", "")
        } catch (e: Exception) {
            onLine("ERROR: Gagal pull image OCI: ${e.message}")
            logs.error(TAG, "Gagal pull OCI ${ref.displayName}: ${e.message}")
            ShellResult(-1, "", e.message ?: "Gagal pull image OCI")
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private fun writeMinimalBaseConfigProot(rDir: File) {
        val resolv = File(rDir, "etc/resolv.conf")
        runCatching { if (java.nio.file.Files.isSymbolicLink(resolv.toPath())) resolv.delete() }
        resolv.parentFile?.mkdirs()
        resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(rDir, "etc/hosts").writeText("127.0.0.1 localhost pocketvps\n::1 localhost pocketvps\n")
        File(rDir, "etc/hostname").writeText("pocketvps\n")
    }

    private fun fetchAnonymousToken(ref: OciImageRef): String {
        val tokenUrl = when (ref.registry) {
            "ghcr.io" -> "https://ghcr.io/token?service=ghcr.io&scope=repository:${ref.repository}:pull"
            else -> "https://auth.docker.io/token?service=registry.docker.io&scope=repository:${ref.repository}:pull"
        }
        val body = httpGetText(tokenUrl, bearerToken = "", accept = "application/json")
        val obj = JSONObject(body)
        return obj.optString("token").ifBlank { obj.optString("access_token") }
    }

    private fun httpGetText(urlStr: String, bearerToken: String, accept: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            if (bearerToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Registry HTTP ${conn.responseCode} dari $urlStr")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadBlobVerified(
        urlStr: String,
        bearerToken: String,
        expectedDigest: String,
        dest: File,
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            if (bearerToken.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Gagal unduh layer (HTTP ${conn.responseCode})")
            }
            val md = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { inp ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                    }
                }
            }
            if (expectedDigest.startsWith("sha256:")) {
                val expectHex = expectedDigest.removePrefix("sha256:").lowercase()
                val actualHex = md.digest().joinToString("") { "%02x".format(it) }
                if (actualHex != expectHex) {
                    dest.delete()
                    throw IllegalStateException("Digest layer tidak cocok ($expectedDigest)")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val TAG = "OCI"

        fun mapAbiToOciArch(abi: String): String = when (abi.lowercase()) {
            "arm64-v8a", "aarch64" -> "arm64"
            "armeabi-v7a", "arm", "armeabi" -> "arm"
            "x86_64", "amd64" -> "amd64"
            "x86", "i386" -> "386"
            else -> "arm64"
        }

        fun parseImageRef(raw: String): OciImageRef {
            val trimmed = raw.trim().ifBlank { "alpine:latest" }
            val tagSep = trimmed.lastIndexOf(':')
            val slashSep = trimmed.lastIndexOf('/')
            val (namePart, tag) = if (tagSep > slashSep) {
                trimmed.substring(0, tagSep) to trimmed.substring(tagSep + 1).ifBlank { "latest" }
            } else {
                trimmed to "latest"
            }

            val segments = namePart.split('/').filter { it.isNotBlank() }
            return when {
                segments.size >= 2 && (segments[0].contains('.') || segments[0].contains(':')) -> {
                    val reg = if (segments[0] == "docker.io") "registry-1.docker.io" else segments[0]
                    val repo = segments.drop(1).joinToString("/")
                    OciImageRef(reg, repo, tag)
                }
                segments.size == 1 -> OciImageRef("registry-1.docker.io", "library/${segments[0]}", tag)
                else -> OciImageRef("registry-1.docker.io", segments.joinToString("/"), tag)
            }
        }

        fun selectManifestDigest(
            rawManifestJson: String,
            targetArch: String,
            targetOs: String = "linux",
        ): String? {
            val obj = JSONObject(rawManifestJson)
            val list = obj.optJSONArray("manifests") ?: return null
            for (i in 0 until list.length()) {
                val entry = list.optJSONObject(i) ?: continue
                val platform = entry.optJSONObject("platform") ?: continue
                val os = platform.optString("os", "")
                val arch = platform.optString("architecture", "")
                if (os.equals(targetOs, ignoreCase = true) && arch.equals(targetArch, ignoreCase = true)) {
                    val digest = entry.optString("digest", "")
                    if (digest.isNotBlank()) return digest
                }
            }
            return null
        }

        fun parseLayerDigests(singleManifestJson: String): List<String> {
            val obj = JSONObject(singleManifestJson)
            val arr = obj.optJSONArray("layers") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.optString("digest", "")?.takeIf { it.isNotBlank() }
            }
        }
    }
}
