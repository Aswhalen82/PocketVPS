package com.pocketvps.app.data

import com.pocketvps.app.model.LogEntry
import com.pocketvps.app.model.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LogStore(
    private val maxEntries: Int = 500,
    private val logFile: File? = null,
    @Volatile var memoryOnly: Boolean = false,
) {
    private val lock = Any()
    private val diskLock = Any()
    private val buffer = ArrayDeque<LogEntry>(maxEntries)
    private val pendingDiskLines = mutableListOf<String>()
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val flusher = if (logFile != null) {
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "PocketVPS-LogFlush").apply { isDaemon = true }
        }.also { exec ->
            exec.scheduleWithFixedDelay({ flushToDisk() }, 5L, 5L, TimeUnit.SECONDS)
        }
    } else {
        null
    }

    fun log(source: String, message: String, level: LogLevel = LogLevel.INFO) {
        val masked = maskSecrets(message)
        val entry = LogEntry(
            timestamp = System.currentTimeMillis(),
            source = source,
            level = level,
            message = masked,
        )
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _logs.value = buffer.toList()
        }
        if (!memoryOnly && logFile != null) {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val line = "[${sdf.format(Date(entry.timestamp))}] [${entry.level.tag}] [${entry.source}] ${entry.message}"
            synchronized(diskLock) {
                pendingDiskLines.add(line)
                if (pendingDiskLines.size >= 50) {
                    flusher?.execute { flushToDisk() }
                }
            }
        }
    }

    fun info(source: String, message: String) = log(source, message, LogLevel.INFO)
    fun ok(source: String, message: String) = log(source, message, LogLevel.OK)
    fun warn(source: String, message: String) = log(source, message, LogLevel.WARN)
    fun error(source: String, message: String) = log(source, message, LogLevel.ERROR)

    fun flushToDisk() {
        val target = logFile ?: return
        if (memoryOnly) {
            synchronized(diskLock) { pendingDiskLines.clear() }
            return
        }
        val batch = synchronized(diskLock) {
            if (pendingDiskLines.isEmpty()) return
            pendingDiskLines.toList().also { pendingDiskLines.clear() }
        }
        runCatching {
            target.parentFile?.mkdirs()
            if (target.exists() && target.length() > MAX_LOG_FILE_BYTES) {
                val backup = File(target.parentFile, "${target.name}.bak")
                if (backup.exists()) backup.delete()
                target.renameTo(backup)
            }
            target.appendText(batch.joinToString("\n", postfix = "\n"))
        }
    }

    fun setMemoryOnlyMode(enabled: Boolean) {
        memoryOnly = enabled
        if (enabled) {
            synchronized(diskLock) { pendingDiskLines.clear() }
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
        }
        synchronized(diskLock) {
            pendingDiskLines.clear()
        }
        runCatching {
            logFile?.takeIf { it.exists() }?.delete()
        }
    }

    fun formatPlainText(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return _logs.value.joinToString("\n") { entry ->
            "[${sdf.format(Date(entry.timestamp))}] [${entry.level.tag}] [${entry.source}] ${entry.message}"
        }
    }

    companion object {
        private const val MAX_LOG_FILE_BYTES = 1_048_576L // 1 MB

        private val PRIVATE_KEY_REGEX = Regex(
            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----",
            RegexOption.IGNORE_CASE,
        )
        private val BEARER_REGEX = Regex(
            "(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]{8,}",
        )
        private val BASIC_AUTH_REGEX = Regex(
            "(?i)(Basic\\s+)[A-Za-z0-9+/=]{8,}",
        )
        private val GITHUB_TOKEN_REGEX = Regex(
            "\\b(gh[pousr]_[A-Za-z0-9]{16,}|github_pat_[A-Za-z0-9_]{20,}|pvps_[A-Fa-f0-9]{16,})\\b",
        )
        private val JWT_REGEX = Regex(
            "\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{8,}\\b",
        )
        private val KV_SECRET_REGEX = Regex(
            "(?i)(\\b(?:password|passwd|pass|token|secret|api[_-]?key|cf[_-]?token|tunnel[_-]?token|ssh[_-]?pass)\\b[\"']?\\s*[:=]\\s*[\"']?)([^\\s\"',;&}]{3,})",
        )

        /**
         * Redacts sensitive credentials, tokens, JWTs, and private keys before logs
         * are stored in RAM, flushed to disk, or displayed in the console.
         */
        fun maskSecrets(text: String): String {
            if (text.isEmpty()) return text
            var out = PRIVATE_KEY_REGEX.replace(text, "[REDACTED_PRIVATE_KEY]")
            out = BEARER_REGEX.replace(out, "$1[REDACTED]")
            out = BASIC_AUTH_REGEX.replace(out, "$1[REDACTED]")
            out = GITHUB_TOKEN_REGEX.replace(out, "[REDACTED_TOKEN]")
            out = JWT_REGEX.replace(out, "[REDACTED_JWT]")
            out = KV_SECRET_REGEX.replace(out, "$1[REDACTED]")
            return out
        }
    }
}
