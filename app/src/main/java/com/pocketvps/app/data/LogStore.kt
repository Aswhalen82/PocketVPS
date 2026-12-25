package com.pocketvps.app.data

import com.pocketvps.app.model.LogEntry
import com.pocketvps.app.model.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogStore(private val maxEntries: Int = 500) {
    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(maxEntries)
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun log(source: String, message: String, level: LogLevel = LogLevel.INFO) {
        val entry = LogEntry(
            timestamp = System.currentTimeMillis(),
            source = source,
            level = level,
            message = message,
        )
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _logs.value = buffer.toList()
        }
    }

    fun info(source: String, message: String) = log(source, message, LogLevel.INFO)
    fun ok(source: String, message: String) = log(source, message, LogLevel.OK)
    fun warn(source: String, message: String) = log(source, message, LogLevel.WARN)
    fun error(source: String, message: String) = log(source, message, LogLevel.ERROR)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
        }
    }

    fun formatPlainText(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return _logs.value.joinToString("\n") { entry ->
            "[${sdf.format(Date(entry.timestamp))}] [${entry.level.tag}] [${entry.source}] ${entry.message}"
        }
    }
}
