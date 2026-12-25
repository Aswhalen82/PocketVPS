package com.pocketvps.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.model.TerminalMode
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

private val QUICK_CHROOT_CMDS = listOf(
    "uname -a",
    "cat /etc/os-release",
    "ip addr",
    "df -h",
    "free -m",
    "ps aux",
    "ls -la /root",
)

@Composable
fun TerminalScreen(controller: VpsController) {
    val entries by controller.terminalEntries.collectAsState()
    var mode by remember { mutableStateOf(TerminalMode.CHROOT) }
    var command by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    val send = {
        if (command.isNotBlank()) {
            controller.runTerminalCommand(mode, command)
            command = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Terminal", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            TextButton(onClick = { controller.clearTerminal() }) {
                Text("Bersihkan", color = TextMuted)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TerminalMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m },
                    label = { Text(m.label, fontSize = 12.sp) },
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QUICK_CHROOT_CMDS.forEach { cmd ->
                OutlinedButton(
                    onClick = { command = cmd },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(cmd, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = AccentCyan)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF070A10))
                .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (entries.isEmpty()) {
                item {
                    Text(
                        "PocketVPS Console siap.\nPilih mode 'Linux Chroot' atau 'Android Root', lalu jalankan perintah.\nTips: untuk sesi interaktif SSH penuh, gunakan Termux / JuicSSH / OpenSSH laptop ke IP HP.",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
            }
            items(entries, key = { it.id }) { item ->
                Column {
                    val prompt = if (item.mode == TerminalMode.CHROOT) "root@pocketvps:~#" else "android-root:/#"
                    Text(
                        "$prompt ${item.command}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentEmerald,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        item.output,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = if (item.exitCode == 0) TextPrimary else AccentRose,
                    )
                    if (item.exitCode != 0) {
                        Text(
                            "[exit ${item.exitCode}]",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = AccentRose,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                placeholder = { Text("Ketik perintah...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = send,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
            ) {
                Text("Run", fontWeight = FontWeight.Bold)
            }
        }
    }
}
