package com.pocketvps.app.core

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.pocketvps.app.model.TerminalMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicInteger

data class TerminalSessionState(
    val id: Int,
    val title: String,
    val mode: TerminalMode,
    val running: Boolean = false,
    val ptyActive: Boolean = false,
    val output: String = "",
    val history: List<String> = emptyList(),
)

/**
 * Persistent Termux-like interactive shell session supporting multiple tabs,
 * live char-level output streaming, optional PTY via python3/script,
 * CTRL/ESC/TAB/Arrow control bytes, and ANSI color rendering.
 */
class InteractiveTerminalSession(
    val id: Int,
    initialMode: TerminalMode = TerminalMode.CHROOT,
    private val prootProvider: (() -> ProotRuntime?)? = null,
    private val isProotModeProvider: (() -> Boolean)? = null,
    private val rootfsDirProvider: (() -> String)? = null,
) {
    private val _state = MutableStateFlow(
        TerminalSessionState(
            id = id,
            title = if (initialMode == TerminalMode.CHROOT) "Linux #$id" else "Host #$id",
            mode = initialMode,
        ),
    )
    val state: StateFlow<TerminalSessionState> = _state.asStateFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: OutputStreamWriter? = null

    private var readerThread: Thread? = null
    private val outputBuf = StringBuilder()
    private val bufLock = Any()

    fun start(mode: TerminalMode = _state.value.mode) {
        stop()
        synchronized(bufLock) {
            outputBuf.setLength(0)
        }
        val prootMode = isProotModeProvider?.invoke() == true
        val title = if (mode == TerminalMode.CHROOT) {
            if (prootMode) "PRoot #$id" else "Linux #$id"
        } else {
            if (prootMode) "Host #$id" else "Root #$id"
        }
        _state.value = _state.value.copy(
            mode = mode,
            title = title,
            running = true,
            ptyActive = false,
            output = "",
        )

        val pb = buildProcessBuilder(mode, prootMode)
        try {
            val proc = pb.start()
            process = proc
            writer = OutputStreamWriter(proc.outputStream, Charsets.UTF_8)

            // Initialize clean prompt & terminal type on start
            val initMsg = when {
                mode == TerminalMode.CHROOT && prootMode ->
                    "PocketVPS Interactive Shell (Non-Root PRoot) — ketik perintah, Ctrl+C untuk hentikan.\n"
                mode == TerminalMode.CHROOT ->
                    "PocketVPS Interactive Shell (Linux Chroot) — ketik perintah, Ctrl+C untuk hentikan.\n"
                prootMode ->
                    "PocketVPS Interactive Shell (Android Non-Root Host).\n"
                else ->
                    "PocketVPS Interactive Shell (Android Root) — hati-hati dengan perintah sistem.\n"
            }
            appendOutput(initMsg)

            readerThread = Thread {
                try {
                    InputStreamReader(proc.inputStream, Charsets.UTF_8).use { reader ->
                        val chunk = CharArray(1024)
                        while (true) {
                            val n = reader.read(chunk)
                            if (n <= 0) break
                            val text = String(chunk, 0, n)
                            if (text.contains("__PVPS_PTY__")) {
                                _state.value = _state.value.copy(ptyActive = true)
                                appendOutput(text.replace("__PVPS_PTY__", ""))
                            } else {
                                appendOutput(text)
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                    appendOutput("\n[Sesi berakhir — exit $code. Tekan Restart untuk membuka ulang.]\n")
                    _state.value = _state.value.copy(running = false)
                }
            }.apply {
                isDaemon = true
                name = "PocketVPS-Term-$id"
                start()
            }
        } catch (e: Exception) {
            appendOutput("ERROR: Gagal memulai sesi terminal: ${e.message}\n")
            _state.value = _state.value.copy(running = false)
        }
    }

    private fun buildProcessBuilder(mode: TerminalMode, prootMode: Boolean): ProcessBuilder {
        if (prootMode) {
            val proot = prootProvider?.invoke()
            return if (mode == TerminalMode.CHROOT && proot != null && proot.isAvailable()) {
                val inner = """
                    if command -v python3 >/dev/null 2>&1; then
                        printf "__PVPS_PTY__"
                        exec python3 -c 'import pty, os; os.environ["TERM"]="xterm-256color"; pty.spawn(["/bin/bash" if os.path.exists("/bin/bash") else "/bin/sh"])'
                    elif [ -x /bin/bash ]; then
                        exec /bin/bash -i
                    else
                        exec /bin/sh -i
                    fi
                """.trimIndent()
                proot.buildProcessBuilder(inner, cwd = "/root", interactive = true)
            } else {
                ProcessBuilder("/system/bin/sh", "-i").redirectErrorStream(true)
            }
        }
        return ProcessBuilder(buildInteractiveShellCommand(mode)).redirectErrorStream(true)
    }

    fun sendCommand(command: String) {
        val currentHist = _state.value.history
        val updatedHist = if (command.isNotBlank() && currentHist.lastOrNull() != command) {
            (currentHist + command).takeLast(60)
        } else {
            currentHist
        }
        _state.value = _state.value.copy(history = updatedHist)
        if (!_state.value.ptyActive && command.isNotEmpty()) {
            // Echo typed command locally when running without PTY echo
            val prompt = if (_state.value.mode == TerminalMode.CHROOT) "$ " else "# "
            appendOutput("$prompt$command\n")
        }
        sendRaw("$command\n")
    }

    fun sendRaw(data: String) {
        Thread {
            try {
                val w = writer ?: return@Thread
                synchronized(w) {
                    w.write(data)
                    w.flush()
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    fun sendCtrlKey(letter: Char) {
        val upper = letter.uppercaseChar()
        if (upper in 'A'..'Z') {
            val code = (upper.code - 'A'.code + 1).toChar()
            sendRaw(code.toString())
            if (upper == 'L') clear()
        }
    }

    fun sendAltKey(ch: Char) {
        sendRaw("\u001B$ch")
    }

    fun clear() {
        synchronized(bufLock) {
            outputBuf.setLength(0)
        }
        _state.value = _state.value.copy(output = "")
    }

    fun stop() {
        runCatching { writer?.close() }
        writer = null
        runCatching { process?.destroyForcibly() }
        process = null
        readerThread = null
        _state.value = _state.value.copy(running = false, ptyActive = false)
    }

    private fun appendOutput(text: String) {
        if (text.isEmpty()) return
        // Handle carriage return (\r) cleanly for progress bars / interactive redraws
        val normalized = text.replace("\r\n", "\n")
        synchronized(bufLock) {
            for (ch in normalized) {
                if (ch == '\r') {
                    val lastNl = outputBuf.lastIndexOf("\n")
                    if (lastNl >= 0) outputBuf.setLength(lastNl + 1) else outputBuf.setLength(0)
                } else if (ch == '\b') {
                    if (outputBuf.isNotEmpty() && outputBuf.last() != '\n') {
                        outputBuf.deleteCharAt(outputBuf.length - 1)
                    }
                } else {
                    outputBuf.append(ch)
                }
            }
            if (outputBuf.length > MAX_OUTPUT_CHARS) {
                outputBuf.delete(0, outputBuf.length - MAX_OUTPUT_CHARS)
            }
            _state.value = _state.value.copy(output = outputBuf.toString())
        }
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 80_000

        fun buildInteractiveShellCommand(
            mode: TerminalMode,
            rootfsDir: String = ChrootManager.ROOTFS_DIR,
        ): List<String> {
            val su = RootShell.cachedSuPathPublic()
            val useMm = RootShell.cachedMountMasterPublic()
            val script = when (mode) {
                TerminalMode.ANDROID_ROOT -> "export TERM=xterm-256color; exec /system/bin/sh -i"
                TerminalMode.CHROOT -> {
                    val inner = """
                        unset LD_PRELOAD LD_LIBRARY_PATH LD_DEBUG ANDROID_ROOT ANDROID_DATA ANDROID_RUNTIME_ROOT ANDROID_TZDATA_ROOT ANDROID_ART_ROOT BOOTCLASSPATH DEX2OATBOOTCLASSPATH SYSTEMSERVERCLASSPATH 2>/dev/null || true
                        export HOME=/root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin TERM=xterm-256color LANG=C.UTF-8 TMPDIR=/tmp
                        cd /root 2>/dev/null || cd /
                        if command -v python3 >/dev/null 2>&1; then
                            printf "__PVPS_PTY__"
                            exec python3 -c 'import pty, os; os.environ["TERM"]="xterm-256color"; pty.spawn(["/bin/bash" if os.path.exists("/bin/bash") else "/bin/sh"])'
                        elif [ -x /bin/bash ]; then
                            exec /bin/bash -i
                        else
                            exec /bin/sh -i
                        fi
                    """.trimIndent()
                    "ROOTFS=${RootShell.shellQuote(rootfsDir)}; " +
                        "if [ ! -d \"\$ROOTFS/bin\" ]; then echo 'ERROR: Rootfs belum terpasang. Buka tab Linux dulu.'; exit 1; fi; " +
                        "chroot \"\$ROOTFS\" /bin/sh -c ${RootShell.shellQuote(inner)}"
                }
            }
            return if (useMm) listOf(su, "-mm", "-c", script) else listOf(su, "-c", script)
        }
    }
}

class TerminalSessionManager(
    private val prootProvider: (() -> ProotRuntime?)? = null,
    private val isProotModeProvider: (() -> Boolean)? = null,
    private val rootfsDirProvider: (() -> String)? = null,
) {
    private val nextId = AtomicInteger(1)
    private val _sessions = MutableStateFlow<List<InteractiveTerminalSession>>(emptyList())
    val sessions: StateFlow<List<InteractiveTerminalSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<Int?>(null)
    val activeSessionId: StateFlow<Int?> = _activeSessionId.asStateFlow()

    fun ensureDefaultSession(mode: TerminalMode = TerminalMode.CHROOT): InteractiveTerminalSession {
        return _sessions.value.firstOrNull() ?: createSession(mode)
    }

    fun createSession(mode: TerminalMode = TerminalMode.CHROOT): InteractiveTerminalSession {
        val session = InteractiveTerminalSession(
            id = nextId.getAndIncrement(),
            initialMode = mode,
            prootProvider = prootProvider,
            isProotModeProvider = isProotModeProvider,
            rootfsDirProvider = rootfsDirProvider,
        )
        _sessions.value = _sessions.value + session
        _activeSessionId.value = session.id
        session.start(mode)
        return session
    }

    fun selectSession(id: Int) {
        if (_sessions.value.any { it.id == id }) {
            _activeSessionId.value = id
        }
    }

    fun closeSession(id: Int) {
        val target = _sessions.value.find { it.id == id } ?: return
        target.stop()
        val remaining = _sessions.value.filterNot { it.id == id }
        _sessions.value = remaining
        if (_activeSessionId.value == id) {
            _activeSessionId.value = remaining.lastOrNull()?.id
        }
        if (remaining.isEmpty()) {
            createSession(TerminalMode.CHROOT)
        }
    }
}

data class TerminalThemePreset(
    val id: String,
    val label: String,
    val bg: Color,
    val fg: Color,
    val barBg: Color,
    val accent: Color,
    val prompt: Color,
)

object TerminalThemes {
    val OBSIDIAN = TerminalThemePreset(
        id = "obsidian",
        label = "Obsidian",
        bg = Color(0xFF05080D),
        fg = Color(0xFFE6EDF7),
        barBg = Color(0xFF0B1220),
        accent = Color(0xFF22D3EE),
        prompt = Color(0xFF10B981),
    )
    val DRACULA = TerminalThemePreset(
        id = "dracula",
        label = "Dracula",
        bg = Color(0xFF1E1F29),
        fg = Color(0xFFF8F8F2),
        barBg = Color(0xFF282A36),
        accent = Color(0xFFBD93F9),
        prompt = Color(0xFF50FA7B),
    )
    val MATRIX = TerminalThemePreset(
        id = "matrix",
        label = "Matrix",
        bg = Color(0xFF020904),
        fg = Color(0xFF7CFFA5),
        barBg = Color(0xFF05140A),
        accent = Color(0xFF22C55E),
        prompt = Color(0xFF4ADE80),
    )
    val SOLARIZED = TerminalThemePreset(
        id = "solarized",
        label = "Solarized",
        bg = Color(0xFF002B36),
        fg = Color(0xFFEEE8D5),
        barBg = Color(0xFF073642),
        accent = Color(0xFF268BD2),
        prompt = Color(0xFF859900),
    )

    val ALL = listOf(OBSIDIAN, DRACULA, MATRIX, SOLARIZED)

    fun byId(id: String?): TerminalThemePreset = ALL.find { it.id == id } ?: OBSIDIAN
}

object AnsiParser {
    private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]*\u0007")
    private val SGR_CODE_REGEX = Regex("\u001B\\[([0-9;]*)m")

    private val DEFAULT_FG = Color(0xFFE6EDF7)

    private fun fgColorFor(code: Int, defaultFg: Color): Color? = when (code) {
        30, 90 -> Color(0xFF64748B)
        31, 91 -> Color(0xFFF43F5E)
        32, 92 -> Color(0xFF10B981)
        33, 93 -> Color(0xFFF59E0B)
        34, 94 -> Color(0xFF38BDF8)
        35, 95 -> Color(0xFFC084FC)
        36, 96 -> Color(0xFF22D3EE)
        37, 97 -> Color(0xFFF8FAFC)
        39 -> defaultFg
        else -> null
    }

    fun stripAnsi(input: String): String = ANSI_REGEX.replace(input, "")

    fun countMatches(rawText: String, query: String): Int {
        val q = query.trim()
        if (q.isEmpty()) return 0
        val plain = stripAnsi(rawText)
        var count = 0
        var idx = 0
        while (true) {
            val found = plain.indexOf(q, startIndex = idx, ignoreCase = true)
            if (found < 0) break
            count++
            idx = found + q.length
        }
        return count
    }

    fun toAnnotatedString(
        raw: String,
        defaultFg: Color = DEFAULT_FG,
        searchQuery: String = "",
    ): AnnotatedString {
        // First strip non-SGR sequences (cursor moves, OSC window titles), preserving SGR '...m'
        val cleaned = raw.replace(Regex("\u001B\\][^\u0007]*\u0007|\u001B\\[[0-9;?]*[A-Za-ln-z]"), "")
        val q = searchQuery.trim()
        val plainBuf = StringBuilder()
        return buildAnnotatedString {
            var currentColor = defaultFg
            var bold = false
            var lastIdx = 0

            fun appendStyled(text: String) {
                if (text.isEmpty()) return
                val start = length
                append(text)
                plainBuf.append(text)
                addStyle(
                    SpanStyle(
                        color = currentColor,
                        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                    ),
                    start,
                    length,
                )
            }

            SGR_CODE_REGEX.findAll(cleaned).forEach { match ->
                appendStyled(cleaned.substring(lastIdx, match.range.first))
                val params = match.groupValues[1]
                if (params.isEmpty()) {
                    currentColor = defaultFg
                    bold = false
                } else {
                    params.split(';').forEach { p ->
                        val code = p.toIntOrNull() ?: 0
                        when {
                            code == 0 -> { currentColor = defaultFg; bold = false }
                            code == 1 -> bold = true
                            code == 22 -> bold = false
                            else -> fgColorFor(code, defaultFg)?.let { currentColor = it }
                        }
                    }
                }
                lastIdx = match.range.last + 1
            }
            if (lastIdx < cleaned.length) {
                appendStyled(cleaned.substring(lastIdx))
            }

            if (q.isNotEmpty()) {
                val full = plainBuf.toString()
                var idx = 0
                while (true) {
                    val found = full.indexOf(q, startIndex = idx, ignoreCase = true)
                    if (found < 0) break
                    addStyle(
                        SpanStyle(
                            background = Color(0xFFFACC15),
                            color = Color(0xFF090D16),
                            fontWeight = FontWeight.Bold,
                        ),
                        found,
                        found + q.length,
                    )
                    idx = found + q.length
                }
            }
        }
    }
}
