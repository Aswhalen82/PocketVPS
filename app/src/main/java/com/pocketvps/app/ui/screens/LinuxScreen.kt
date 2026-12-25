package com.pocketvps.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.model.ConsoleKind
import com.pocketvps.app.model.InstallConsoleState
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.components.copyToClipboard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

@Composable
fun LinuxScreen(
    state: VpsState,
    controller: VpsController,
) {
    val r = state.rootfs
    var customUrl by remember { mutableStateOf(controller.prefs.customRootfsUrl) }
    var confirmDelete by remember { mutableStateOf(false) }

    val tarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            controller.importLocalRootfs(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Linux Chroot VPS", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(
            "Menjalankan Linux penuh langsung di atas kernel Android via chroot (performa native tanpa overhead proot).",
            color = TextMuted,
            fontSize = 12.sp,
        )

        if (state.busy) {
            VpsCard(borderColor = AccentCyan) {
                Text(state.busyMessage, color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                if (state.downloadProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { state.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = AccentCyan,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentCyan)
                }
            }
        }

        // Live Installer Terminal Console (always visible so errors from Node.js/Python/apk show clearly!)
        InstallConsoleCard(
            console = state.installConsole,
            controller = controller,
        )

        // Current rootfs status
        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(r.distro, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Text(r.path, color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
                StatusPill(
                    label = when {
                        r.mounted -> "MOUNTED"
                        r.installed -> "UNMOUNTED"
                        else -> "KOSONG"
                    },
                    color = if (r.mounted) AccentEmerald else AccentAmber,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Arch: ${r.arch} • Ukuran: ${r.sizeMb} MB • SSH: ${if (r.sshInstalled) "Terpasang" else "Belum"}",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { if (r.mounted) controller.unmountChroot() else controller.mountChroot() },
                    enabled = r.installed && !state.busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (r.mounted) AccentAmber else AccentCyan,
                        contentColor = Color(0xFF061B22),
                    ),
                ) {
                    Text(if (r.mounted) "Unmount" else "Mount Chroot", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { if (r.sshRunning) controller.stopSsh() else controller.startSsh() },
                    enabled = r.installed && r.sshInstalled && !state.busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (r.sshRunning) AccentRose else AccentEmerald,
                        contentColor = if (r.sshRunning) Color.White else Color(0xFF04241A),
                    ),
                ) {
                    Text(if (r.sshRunning) "Stop SSH" else "Start SSH", fontWeight = FontWeight.SemiBold)
                }
            }
            if (r.installed) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { controller.bootstrapSsh() },
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Bootstrap SSH", color = AccentCyan, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Hapus Rootfs", color = AccentRose, fontSize = 12.sp)
                    }
                }
            }
        }

        // Install Linux rootfs
        VpsCard {
            Text("Install / Ganti Rootfs Linux", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                "Direkomendasikan: Alpine Linux minirootfs (~4 MB, terverifikasi SHA-256 otomatis, langsung aktifkan repo main + community dan bootstrap OpenSSH/SFTP).",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { controller.installAlpineLatest() },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
            ) {
                Text("Install Alpine Linux Terbaru + SSH", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { tarPicker.launch(arrayOf("*/*")) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Impor Rootfs Lokal (.tar.gz / .tar.xz)", color = TextPrimary)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                label = { Text("Atau URL tarball (Ubuntu/Debian/Alpine)") },
                placeholder = { Text("https://.../rootfs.tar.gz") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    controller.prefs.customRootfsUrl = customUrl
                    controller.installCustomRootfsUrl(customUrl)
                },
                enabled = customUrl.isNotBlank() && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Unduh & Pasang dari URL", color = AccentCyan)
            }
        }

        // One-tap package stacks
        Text("Install Stack Server (Satu Klik)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
        ChrootManager.PACKAGE_STACKS.forEach { stack ->
            VpsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stack.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                        Spacer(Modifier.height(2.dp))
                        Text(stack.description, color = TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stack.apkPackages.joinToString(" · "),
                            color = AccentCyan,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { controller.installStackAsync(stack) },
                        enabled = r.installed && !state.busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                    ) {
                        Text("Pasang", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Hapus Rootfs Linux?") },
            text = { Text("Seluruh file di dalam ${r.path} akan dihapus permanen.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    controller.deleteRootfs()
                }) {
                    Text("Hapus", color = AccentRose)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Batal") }
            },
        )
    }
}

@Composable
private fun InstallConsoleCard(
    console: InstallConsoleState,
    controller: VpsController,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(console.lines.size) {
        if (console.lines.isNotEmpty()) {
            listState.animateScrollToItem(console.lines.lastIndex)
        }
    }

    val borderColor = when {
        console.running -> AccentCyan
        console.exitCode != null && console.exitCode != 0 -> AccentRose
        console.exitCode == 0 -> AccentEmerald.copy(alpha = 0.7f)
        else -> BorderSlate
    }

    VpsCard(borderColor = borderColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Terminal Installer",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = TextPrimary,
                )
                Text(
                    text = console.title,
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                )
            }
            StatusPill(
                label = when {
                    console.running -> "BERJALAN..."
                    console.exitCode == 0 -> "OK (0)"
                    console.exitCode != null -> "ERROR (${console.exitCode})"
                    else -> "SIAP"
                },
                color = when {
                    console.running -> AccentCyan
                    console.exitCode == 0 -> AccentEmerald
                    console.exitCode != null -> AccentRose
                    else -> TextMuted
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (expanded) 340.dp else 190.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF05080F))
                .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (console.lines.isEmpty()) {
                item {
                    Text(
                        "Output live saat install Alpine, OpenSSH, Node.js, Python, Nginx, Redis, dan cloudflared akan tampil di sini beserta pesan error lengkapnya.",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = TextMuted,
                    )
                }
            }
            items(console.lines, key = { it.id }) { line ->
                val color = when (line.kind) {
                    ConsoleKind.STEP -> AccentCyan
                    ConsoleKind.OK -> AccentEmerald
                    ConsoleKind.WARN -> AccentAmber
                    ConsoleKind.ERR -> AccentRose
                    ConsoleKind.OUT -> TextPrimary.copy(alpha = 0.92f)
                }
                Text(
                    text = line.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = color,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Perkecil" else "Perbesar", color = TextMuted, fontSize = 11.sp)
            }
            TextButton(
                onClick = { copyToClipboard(context, "Log Installer", controller.formatInstallConsoleText()) },
                enabled = console.lines.isNotEmpty(),
            ) {
                Text("Salin", color = AccentCyan, fontSize = 11.sp)
            }
            TextButton(
                onClick = { controller.clearInstallConsole() },
                enabled = console.lines.isNotEmpty() && !console.running,
            ) {
                Text("Bersihkan", color = AccentRose, fontSize = 11.sp)
            }
        }
    }
}
