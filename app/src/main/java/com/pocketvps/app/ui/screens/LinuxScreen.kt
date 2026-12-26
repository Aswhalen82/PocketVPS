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
import com.pocketvps.app.model.DistroPreset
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
    var pendingDistro by remember { mutableStateOf<DistroPreset?>(null) }
    var showNewContainerDialog by remember { mutableStateOf(false) }
    var newContainerName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<com.pocketvps.app.model.ContainerInfo?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteContainerTarget by remember { mutableStateOf<com.pocketvps.app.model.ContainerInfo?>(null) }
    var resetContainerTarget by remember { mutableStateOf<com.pocketvps.app.model.ContainerInfo?>(null) }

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
        val isProot = state.activeRuntime == "proot"
        Text(
            if (isProot) "Linux PRoot (Non-Root)" else "Linux Chroot VPS",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
        )
        Text(
            if (isProot) {
                "Berjalan tanpa root menggunakan PRoot (port >= 1024). Kelola banyak container Linux terpisah & pasang stack VPS."
            } else {
                "Pilih distro Linux (Alpine, Ubuntu, Debian, Kali, Arch), jalankan multi-container, & pasang stack VPS."
            },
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

        InstallConsoleCard(
            console = state.installConsole,
            controller = controller,
        )

        // Multi-Container manager
        VpsCard(borderColor = AccentCyan.copy(alpha = 0.45f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Multi-Container (${state.containers.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                    Text("Aktif: ${state.activeContainerName} (${state.activeContainerId})", fontSize = 11.sp, color = AccentCyan)
                }
                Button(
                    onClick = {
                        newContainerName = ""
                        showNewContainerDialog = true
                    },
                    enabled = !state.busy,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                ) {
                    Text("+ Baru", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            state.containers.forEach { c ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (c.active) AccentCyan.copy(alpha = 0.12f) else Color(0xFF0F172A))
                        .border(1.dp, if (c.active) AccentCyan else BorderSlate, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
                            if (c.active) StatusPill("AKTIF", AccentEmerald)
                        }
                        Text(
                            "${c.id} • ${c.runtime.uppercase()} • ${c.distro} • ${c.sizeMb} MB",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextMuted,
                        )
                    }
                    if (!c.active) {
                        TextButton(onClick = { controller.selectContainer(c.id) }, enabled = !state.busy) {
                            Text("Pakai", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(
                        onClick = {
                            renameTarget = c
                            renameText = c.name
                        },
                        enabled = !state.busy,
                    ) { Text("Ubah", color = TextMuted, fontSize = 11.sp) }
                    TextButton(
                        onClick = {
                            if (c.id == "default") resetContainerTarget = c else deleteContainerTarget = c
                        },
                        enabled = !state.busy,
                    ) { Text(if (c.id == "default") "Reset" else "Hapus", color = AccentRose, fontSize = 11.sp) }
                }
            }
        }

        // Current rootfs status
        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(r.distro, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Text("${r.path} • ${r.pkgManager}", color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
                StatusPill(
                    label = when {
                        r.mounted -> if (isProot) "PROOT SIAP" else "MOUNTED"
                        r.installed -> if (isProot) "NONAKTIF" else "UNMOUNTED"
                        else -> "KOSONG"
                    },
                    color = if (r.mounted) AccentEmerald else AccentAmber,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Arch: ${r.arch} • Ukuran: ${r.sizeMb} MB • SSH: ${if (r.sshInstalled) "Terpasang" else "Belum"} • PM2: ${if (r.pm2Installed) "OK" else "Belum"}",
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
                    Text(
                        if (r.mounted) {
                            if (isProot) "Hentikan PRoot" else "Unmount"
                        } else {
                            if (isProot) "Siapkan PRoot" else "Mount Chroot"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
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
                        Text(if (r.sshInstalled) "Perbarui SSH" else "Bootstrap SSH", color = AccentCyan, fontSize = 12.sp)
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

        // One-tap package stacks with REAL installed state detection & RAM estimates
        Text("Tools & Stack Server (${r.pkgManager.uppercase()})", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
        ChrootManager.PACKAGE_STACKS.forEach { stack ->
            val installedVer = r.installedStacks[stack.id]
            val isInstalled = installedVer != null
            val ramFit = ChrootManager.evaluateRamFit(stack.ramEstimateMb, state.metrics.ramAvailMb)
            val pkgs = when (r.pkgManager) {
                "apt" -> stack.aptPackages
                "pacman" -> stack.pacmanPackages
                else -> stack.apkPackages
            }
            VpsCard(borderColor = if (isInstalled) AccentEmerald.copy(alpha = 0.55f) else BorderSlate) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stack.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                            if (isInstalled) {
                                StatusPill(label = "TERPASANG", color = AccentEmerald)
                            } else {
                                StatusPill(
                                    label = "~${stack.ramEstimateMb}MB",
                                    color = when (ramFit) {
                                        com.pocketvps.app.model.RamFit.LOW -> AccentRose
                                        com.pocketvps.app.model.RamFit.TIGHT -> AccentAmber
                                        com.pocketvps.app.model.RamFit.OK -> AccentCyan
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(stack.description, color = TextMuted, fontSize = 12.sp)
                        if (!isInstalled && ramFit != com.pocketvps.app.model.RamFit.OK) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (ramFit == com.pocketvps.app.model.RamFit.LOW)
                                    "⚠ Sisa RAM HP ${state.metrics.ramAvailMb} MB < kebutuhan ~${stack.ramEstimateMb} MB"
                                else
                                    "RAM tersisa ${state.metrics.ramAvailMb} MB cukup ketat untuk ~${stack.ramEstimateMb} MB",
                                fontSize = 10.sp,
                                color = if (ramFit == com.pocketvps.app.model.RamFit.LOW) AccentRose else AccentAmber,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (isInstalled) "Versi: $installedVer • ${pkgs.joinToString(" · ")}"
                            else pkgs.joinToString(" · "),
                            color = if (isInstalled) AccentEmerald else AccentCyan,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Button(
                            onClick = { controller.installStackAsync(stack) },
                            enabled = r.installed && !state.busy && !isInstalled,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentEmerald,
                                contentColor = Color(0xFF04241A),
                                disabledContainerColor = Color(0xFF1F2A3E),
                                disabledContentColor = if (isInstalled) AccentEmerald else TextMuted,
                            ),
                        ) {
                            Text(if (isInstalled) "Terpasang" else "Pasang", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (isInstalled) {
                            TextButton(
                                onClick = { controller.installStackAsync(stack) },
                                enabled = !state.busy,
                            ) {
                                Text("Perbarui", color = TextMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }

        // Daemonless Docker / OCI Image Puller
        var ociImageRef by remember { mutableStateOf("alpine:3.20") }
        VpsCard(borderColor = AccentCyan.copy(alpha = 0.4f)) {
            Text("Pull Image Docker / OCI (Tanpa Daemon)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(3.dp))
            Text(
                "Tarik layer image publik dari Docker Hub atau GHCR langsung ke container baru tanpa butuh Docker daemon.",
                color = TextMuted,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("alpine:3.20", "nginx:alpine", "node:20-alpine", "python:3.12-alpine").forEach { preset ->
                    androidx.compose.material3.FilterChip(
                        selected = ociImageRef == preset,
                        onClick = { ociImageRef = preset },
                        label = { Text(preset.substringBefore(':'), fontSize = 10.sp) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = ociImageRef,
                onValueChange = { ociImageRef = it },
                label = { Text("Referensi Image (mis. nginx:alpine / ghcr.io/org/app:tag)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { controller.pullOciImage(ociImageRef, createNewContainer = true) },
                enabled = ociImageRef.isNotBlank() && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
            ) {
                Text("Pull ke Container Baru", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }

        // Multi-Distro Download Catalog
        Text("Katalog Download Linux", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = TextPrimary)
        Text(
            "Alpine & Ubuntu memakai .tar.gz (paling lancar). Debian/Kali/Arch memakai .tar.xz (butuh xz/BusyBox di HP).",
            color = TextMuted,
            fontSize = 11.sp,
        )
        ChrootManager.DISTRO_PRESETS.forEach { preset ->
            val ramFit = ChrootManager.evaluateRamFit(preset.ramEstimateMb, state.metrics.ramAvailMb)
            VpsCard(borderColor = if (preset.recommended) AccentCyan.copy(alpha = 0.55f) else BorderSlate) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(preset.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                            StatusPill(
                                label = preset.badge,
                                color = if (preset.recommended) AccentCyan else AccentAmber,
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(preset.description, color = TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "${preset.approxSize} • ${preset.pkgManager} • ~${preset.ramEstimateMb} MB RAM",
                            color = when (ramFit) {
                                com.pocketvps.app.model.RamFit.LOW -> AccentRose
                                com.pocketvps.app.model.RamFit.TIGHT -> AccentAmber
                                com.pocketvps.app.model.RamFit.OK -> AccentCyan
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            if (r.installed) pendingDistro = preset
                            else controller.installDistro(preset.id)
                        },
                        enabled = !state.busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (preset.recommended) AccentCyan else Color(0xFF1F2A3E),
                            contentColor = if (preset.recommended) Color(0xFF04222A) else TextPrimary,
                        ),
                    ) {
                        Text("Pasang", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Custom URL / Local tarball
        VpsCard {
            Text("Impor Lokal / URL Custom", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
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
                label = { Text("URL tarball (Ubuntu/Debian/Alpine/dll)") },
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
    }

    pendingDistro?.let { preset ->
        AlertDialog(
            onDismissRequest = { pendingDistro = null },
            title = { Text("Ganti Rootfs ke ${preset.name}?") },
            text = {
                Text("Rootfs saat ini (${r.distro}) di ${r.path} akan diganti dengan ${preset.name}. Pastikan file penting sudah di-backup!")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDistro = null
                    controller.installDistro(preset.id)
                }) { Text("Ganti & Pasang", color = AccentAmber) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDistro = null }) { Text("Batal") }
            },
        )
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

    if (showNewContainerDialog) {
        AlertDialog(
            onDismissRequest = { showNewContainerDialog = false },
            title = { Text("Container Baru") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Buat ruang Linux terpisah di mode ${state.activeRuntime.uppercase()} (mis. bot-wa, dev-ubuntu, staging).",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    OutlinedTextField(
                        value = newContainerName,
                        onValueChange = { newContainerName = it },
                        label = { Text("Nama Container") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNewContainerDialog = false
                        controller.createContainer(newContainerName)
                    },
                    enabled = newContainerName.isNotBlank(),
                ) { Text("Buat", color = AccentCyan) }
            },
            dismissButton = {
                TextButton(onClick = { showNewContainerDialog = false }) { Text("Batal") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Ubah Nama Container") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Nama Baru") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renameTarget = null
                        controller.renameContainer(target.id, renameText)
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("Simpan", color = AccentCyan) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Batal") }
            },
        )
    }

    resetContainerTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { resetContainerTarget = null },
            title = { Text("Reset Container '${target.name}'?") },
            text = { Text("Semua file rootfs di container '${target.id}' akan dibersihkan. Anda bisa memasang ulang distro baru sesudahnya.") },
            confirmButton = {
                TextButton(onClick = {
                    resetContainerTarget = null
                    controller.resetContainer(target.id)
                }) { Text("Reset", color = AccentRose) }
            },
            dismissButton = {
                TextButton(onClick = { resetContainerTarget = null }) { Text("Batal") }
            },
        )
    }

    deleteContainerTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteContainerTarget = null },
            title = { Text("Hapus Container '${target.name}'?") },
            text = { Text("Seluruh file & konfigurasi container '${target.id}' akan dihapus permanen.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteContainerTarget = null
                    controller.deleteContainer(target.id)
                }) { Text("Hapus", color = AccentRose) }
            },
            dismissButton = {
                TextButton(onClick = { deleteContainerTarget = null }) { Text("Batal") }
            },
        )
    }
}

@Composable
fun InstallConsoleCard(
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
                .height(if (expanded) 340.dp else 180.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF05080F))
                .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (console.lines.isEmpty()) {
                item {
                    Text(
                        "Output live saat install distro, OpenSSH, Node.js, Bot WA, Python, PHP, Nginx, deploy Git, dan log app akan tampil di sini.",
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
