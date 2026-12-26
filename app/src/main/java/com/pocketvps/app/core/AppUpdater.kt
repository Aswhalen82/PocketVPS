package com.pocketvps.app.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.pocketvps.app.BuildConfig
import com.pocketvps.app.model.AppUpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app self-updater checking GitHub Releases (Aswhalen82/PocketVPS), verifying
 * APK SHA-256 checksums, and launching Android's package installer via FileProvider.
 */
object AppUpdater {
    const val REPO = "Aswhalen82/PocketVPS"
    private const val LATEST_API_URL = "https://api.github.com/repos/$REPO/releases/latest"

    suspend fun checkLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME,
    ): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val json = httpGetText(LATEST_API_URL)
            parseReleaseJson(json, currentVersion)
        }
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(info.apkDownloadUrl.startsWith("https://")) {
                "URL download APK tidak valid (harus HTTPS)."
            }
            val expectedSha = if (info.sha256Url.startsWith("https://")) {
                val txt = runCatching { httpGetText(info.sha256Url) }.getOrDefault("")
                parseExpectedSha256(txt)
            } else ""

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Keep cache tidy by clearing older downloaded installers
            updatesDir.listFiles()?.forEach { it.delete() }
            val safeName = info.apkName.ifBlank { "PocketVPS-${info.latestTag}-release.apk" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = File(updatesDir, safeName)

            val conn = (URL(info.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 90_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "PocketVPS-Updater/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Gagal mengunduh APK (HTTP ${conn.responseCode})")
                }
                val total = conn.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                var received = 0L
                conn.inputStream.use { inp ->
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            md.update(buf, 0, n)
                            received += n
                            if (total > 0L) {
                                onProgress((received.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                if (expectedSha.isNotBlank()) {
                    val actual = md.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        dest.delete()
                        throw IllegalStateException("Checksum SHA-256 tidak cocok! Unduhan dibatalkan.")
                    }
                }
                dest
            } finally {
                conn.disconnect()
            }
        }
    }

    fun buildInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun parseReleaseJson(rawJson: String, currentVersion: String): AppUpdateInfo {
        val obj = JSONObject(rawJson)
        val tag = obj.optString("tag_name", "").trim()
        val htmlUrl = obj.optString("html_url", "").trim()
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets")

        var apkUrl = ""
        var apkName = ""
        var shaUrl = ""
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                val dl = a.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && apkUrl.isBlank()) {
                    apkUrl = dl
                    apkName = name
                } else if (name.endsWith(".sha256", ignoreCase = true) && shaUrl.isBlank()) {
                    shaUrl = dl
                }
            }
        }

        val isNewer = isNewerVersion(currentVersion, tag)
        return AppUpdateInfo(
            currentVersion = currentVersion,
            latestTag = tag,
            releaseUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
            sha256Url = shaUrl,
            apkName = apkName,
            notes = body.take(800),
            updateAvailable = isNewer && apkUrl.isNotBlank(),
        )
    }

    fun parseExpectedSha256(raw: String): String {
        val match = Regex("\\b([a-fA-F0-9]{64})\\b").find(raw)
        return match?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
    }

    fun isNewerVersion(current: String, candidateTag: String): Boolean {
        val cur = parseSemver(current)
        val lat = parseSemver(candidateTag)
        if (lat.isEmpty()) return false
        val maxLen = maxOf(cur.size, lat.size)
        for (i in 0 until maxLen) {
            val c = cur.getOrElse(i) { 0 }
            val l = lat.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun parseSemver(raw: String): List<Int> {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (clean.isEmpty()) return emptyList()
        return clean.split('.').mapNotNull { it.toIntOrNull() }
    }

    private fun httpGetText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PocketVPS-Updater")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} dari GitHub API")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
