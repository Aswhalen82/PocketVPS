package com.pocketvps.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.core.AnsiParser
import com.pocketvps.app.core.InteractiveTerminalSession
import com.pocketvps.app.core.TerminalThemes
import com.pocketvps.app.model.TerminalMode
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.copyToClipboard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BgObsidian
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.SurfaceCard
import com.pocketvps.app.ui.theme.SurfaceElevated
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

private val QUICK_CMDS = listOf(
    "ls -la",
    "pwd",
    "uname -a",
    "df -h",
    "free -m",
    "ip -br addr",
    "ps aux",
    "pm2 status",
    "nginx -t",
    "cat /etc/os-release",
)

@Composable
fun TerminalScreen(controller: VpsController) {
    val context = LocalContext.current
    val view = LocalView.current
    val manager = controller.terminalSessions

    val sessions by manager.sessions.collectAsState()
    val activeId by manager.activeSessionId.collectAsState()

    LaunchedEffect(Unit) {
        if (sessions.isEmpty()) {
            manager.ensureDefaultSession(TerminalMode.CHROOT)
        }
    }

    val activeSession: InteractiveTerminalSession? = remember(sessions, activeId) {
        sessions.find { it.id == activeId } ?: sessions.firstOrNull()
    }

    val sessionState = activeSession?.state?.collectAsState()?.value

    var fontSizeSp by remember { mutableFloatStateOf(12f) }
    var keepScreenOn by remember { mutableStateOf(false) }
    var ctrlSticky by remember { mutableStateOf(false) }
    var altSticky by remember { mutableStateOf(false) }
    var showQuickBar by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showThemeBar by remember { mutableStateOf(false) }
    var themeId by remember { mutableStateOf(controller.prefs.terminalTheme) }
    val termTheme = remember(themeId) { TerminalThemes.byId(themeId) }

    var inputText by remember { mutableStateOf("") }
    var historyIdx by remember { mutableIntStateOf(-1) }

    DisposableEffect(keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    val outputScroll = rememberScrollState()
    val outputText = sessionState?.output.orEmpty()
    val activeQuery = if (showSearchBar) searchQuery else ""
    val matchCount = remember(outputText, activeQuery) {
        AnsiParser.countMatches(outputText, activeQuery)
    }
    val rendered = remember(outputText, termTheme.fg, activeQuery) {
        AnsiParser.toAnnotatedString(outputText, defaultFg = termTheme.fg, searchQuery = activeQuery)
    }

    LaunchedEffect(outputText.length, activeId) {
        if (!showSearchBar || searchQuery.isBlank()) {
            outputScroll.scrollTo(outputScroll.maxValue)
        }
    }

    LaunchedEffect(activeId) {
        historyIdx = -1
        ctrlSticky = false
        altSticky = false
    }

    val submitInput: () -> Unit = {
        val s = activeSession
        if (s != null) {
            when {
                ctrlSticky && inputText.length == 1 && inputText[0].isLetter() -> {
                    s.sendCtrlKey(inputText[0])
                    ctrlSticky = false
                    inputText = ""
                }
                altSticky && inputText.length == 1 -> {
                    s.sendAltKey(inputText[0])
                    altSticky = false
                    inputText = ""
                }
                else -> {
                    s.sendCommand(inputText)
                    inputText = ""
                    historyIdx = -1
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(termTheme.bg),
    ) {
        // Session Tabs Bar (Termux-style)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(termTheme.barBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                sessions.forEach { sess ->
                    val selected = sess.id == activeSession?.id
                    val sState by sess.state.collectAsState()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) termTheme.accent.copy(alpha = 0.18f) else SurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) termTheme.accent.copy(alpha = 0.7f) else BorderSlate,
                                RoundedCornerShape(8.dp),
                            )
                            .clickable { manager.selectSession(sess.id) }
                            .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (sState.running) AccentEmerald else AccentRose),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = sState.title,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) termTheme.accent else TextPrimary,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Tutup tab",
                            tint = TextMuted,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(15.dp)
                                .clickable { manager.closeSession(sess.id) },
                        )
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(termTheme.accent.copy(alpha = 0.15f))
                    .border(1.dp, termTheme.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .clickable {
                        val nextMode = sessionState?.mode ?: TerminalMode.CHROOT
                        manager.createSession(nextMode)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Tab Baru", tint = termTheme.accent, modifier = Modifier.size(18.dp))
            }
        }

        // Compact Toolbar: mode toggle, PTY badge, font size, search, theme, actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(termTheme.bg)
                .border(width = 0.5.dp, color = BorderSlate)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TerminalMode.entries.forEach { m ->
                val isSelected = sessionState?.mode == m
                val isProot = controller.chroot.useProotMode
                val modeText = if (m == TerminalMode.CHROOT) {
                    if (isProot) "PRoot" else "Linux"
                } else {
                    if (isProot) "Host" else "Root"
                }
                Text(
                    text = modeText,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) Color(0xFF04222A) else TextMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) termTheme.accent else SurfaceElevated)
                        .clickable {
                            if (!isSelected) activeSession?.start(m)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            val pty = sessionState?.ptyActive == true
            Text(
                text = if (pty) "PTY" else "PIPE",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (pty) AccentEmerald else AccentAmber,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background((if (pty) AccentEmerald else AccentAmber).copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "A-",
                fontSize = 11.sp,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .clickable { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9f) }
                    .padding(horizontal = 5.dp, vertical = 4.dp),
            )
            Text(
                text = "${fontSizeSp.toInt()}",
                fontSize = 10.sp,
                color = TextMuted,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = "A+",
                fontSize = 11.sp,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .clickable { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(20f) }
                    .padding(horizontal = 5.dp, vertical = 4.dp),
            )
            IconButton(
                onClick = { showSearchBar = !showSearchBar },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "Cari teks",
                    tint = if (showSearchBar) termTheme.accent else TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = { showThemeBar = !showThemeBar },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Rounded.Palette,
                    contentDescription = "Tema terminal",
                    tint = if (showThemeBar) termTheme.accent else TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = { showQuickBar = !showQuickBar },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = "Perintah cepat",
                    tint = if (showQuickBar) termTheme.accent else TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = {
                    keepScreenOn = !keepScreenOn
                    Toast.makeText(
                        context,
                        if (keepScreenOn) "Layar tetap menyala aktif" else "Layar tetap menyala mati",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Rounded.LightMode,
                    contentDescription = "Layar tetap menyala",
                    tint = if (keepScreenOn) AccentAmber else TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = {
                    copyToClipboard(context, "Output Terminal", AnsiParser.stripAnsi(outputText))
                },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin", tint = TextMuted, modifier = Modifier.size(15.dp))
            }
            IconButton(
                onClick = { activeSession?.clear() },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = "Bersihkan", tint = TextMuted, modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = { activeSession?.start(sessionState?.mode ?: TerminalMode.CHROOT) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Restart sesi", tint = termTheme.accent, modifier = Modifier.size(16.dp))
            }
        }

        // Optional in-terminal search bar
        if (showSearchBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(termTheme.barBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(termTheme.bg)
                        .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    if (searchQuery.isEmpty()) {
                        Text("Cari di output terminal...", color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = termTheme.fg, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        cursorBrush = SolidColor(termTheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = if (searchQuery.isBlank()) "0" else "$matchCount cocok",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (matchCount > 0) AccentAmber else TextMuted,
                )
                IconButton(
                    onClick = {
                        searchQuery = ""
                        showSearchBar = false
                    },
                    modifier = Modifier.size(26.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Tutup cari", tint = TextMuted, modifier = Modifier.size(15.dp))
                }
            }
        }

        // Optional theme selector strip
        if (showThemeBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(termTheme.barBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TerminalThemes.ALL.forEach { preset ->
                    val selected = preset.id == themeId
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(if (selected) preset.accent.copy(alpha = 0.22f) else SurfaceElevated)
                            .border(1.dp, if (selected) preset.accent else BorderSlate, RoundedCornerShape(99.dp))
                            .clickable {
                                themeId = preset.id
                                controller.prefs.terminalTheme = preset.id
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(preset.accent),
                        )
                        Text(
                            text = preset.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) preset.accent else TextPrimary,
                        )
                    }
                }
            }
        }

        // Optional quick commands strip
        if (showQuickBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(termTheme.barBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QUICK_CMDS.forEach { cmd ->
                    Text(
                        text = cmd,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = termTheme.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, BorderSlate, RoundedCornerShape(99.dp))
                            .clickable {
                                activeSession?.sendCommand(cmd)
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // Main ANSI Output Viewport
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(termTheme.bg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            SelectionContainer {
                Text(
                    text = rendered,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSizeSp.sp,
                    lineHeight = (fontSizeSp * 1.38f).sp,
                    color = termTheme.fg,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(outputScroll),
                )
            }
        }

        // Termux Extra Keys Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(termTheme.barBg)
                .border(width = 0.5.dp, color = BorderSlate)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ExtraKey("ESC") { activeSession?.sendRaw("\u001B") }
            ExtraKey("CTRL", active = ctrlSticky) {
                ctrlSticky = !ctrlSticky
                if (ctrlSticky) altSticky = false
            }
            ExtraKey("ALT", active = altSticky) {
                altSticky = !altSticky
                if (altSticky) ctrlSticky = false
            }
            ExtraKey("TAB") { activeSession?.sendRaw("\t") }
            ExtraKey("↑") {
                val hist = sessionState?.history.orEmpty()
                if (sessionState?.ptyActive == true && inputText.isEmpty()) {
                    activeSession?.sendRaw("\u001B[A")
                } else if (hist.isNotEmpty()) {
                    val next = if (historyIdx == -1) hist.lastIndex else (historyIdx - 1).coerceAtLeast(0)
                    historyIdx = next
                    inputText = hist[next]
                }
            }
            ExtraKey("↓") {
                val hist = sessionState?.history.orEmpty()
                if (sessionState?.ptyActive == true && inputText.isEmpty()) {
                    activeSession?.sendRaw("\u001B[B")
                } else if (historyIdx != -1) {
                    val next = historyIdx + 1
                    if (next >= hist.size) {
                        historyIdx = -1
                        inputText = ""
                    } else {
                        historyIdx = next
                        inputText = hist[next]
                    }
                }
            }
            ExtraKey("←") { activeSession?.sendRaw("\u001B[D") }
            ExtraKey("→") { activeSession?.sendRaw("\u001B[C") }
            ExtraKey("^C", tint = AccentRose) { activeSession?.sendCtrlKey('C') }
            ExtraKey("^D") { activeSession?.sendCtrlKey('D') }
            ExtraKey("^L") { activeSession?.sendCtrlKey('L') }
            ExtraKey("|") { inputText += "|" }
            ExtraKey("/") { inputText += "/" }
            ExtraKey("-") { inputText += "-" }
            ExtraKey("~") { inputText += "~" }
            ExtraKey("HOME") { activeSession?.sendRaw("\u001B[H") }
            ExtraKey("END") { activeSession?.sendRaw("\u001B[F") }
        }

        // Input Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgObsidian)
                .padding(PaddingValues(horizontal = 10.dp, vertical = 8.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (sessionState?.mode == TerminalMode.ANDROID_ROOT) "#" else "$",
                color = if (ctrlSticky || altSticky) AccentAmber else termTheme.prompt,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier.padding(end = 6.dp),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SurfaceCard)
                    .border(
                        1.dp,
                        if (ctrlSticky || altSticky) termTheme.accent else BorderSlate,
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (inputText.isEmpty()) {
                    Text(
                        text = when {
                            ctrlSticky -> "CTRL aktif — ketik 1 huruf (mis. c, d, z)"
                            altSticky -> "ALT aktif — ketik 1 karakter (mis. b, f, d)"
                            else -> "Ketik perintah shell..."
                        },
                        color = TextMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = inputText,
                    onValueChange = { newVal ->
                        when {
                            ctrlSticky && newVal.length == 1 && newVal[0].isLetter() -> {
                                activeSession?.sendCtrlKey(newVal[0])
                                ctrlSticky = false
                                inputText = ""
                            }
                            altSticky && newVal.length == 1 -> {
                                activeSession?.sendAltKey(newVal[0])
                                altSticky = false
                                inputText = ""
                            }
                            else -> inputText = newVal
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = termTheme.fg,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                    cursorBrush = SolidColor(termTheme.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitInput() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(termTheme.accent)
                    .clickable { submitInput() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Kirim perintah",
                    tint = Color(0xFF04222A),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
private fun ExtraKey(
    label: String,
    active: Boolean = false,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) AccentCyan else SurfaceElevated)
            .border(1.dp, if (active) AccentCyan else BorderSlate, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = if (active) Color(0xFF04222A) else tint,
        )
    }
}
