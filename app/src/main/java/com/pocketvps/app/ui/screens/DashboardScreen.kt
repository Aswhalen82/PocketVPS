package com.pocketvps.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.CopyableRow
import com.pocketvps.app.ui.components.ResourceTile
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.components.formatSpeed
import com.pocketvps.app.ui.components.formatUptime
import com.pocketvps.app.ui.components.usageColor
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentBlue
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    state: VpsState,
    controller: VpsController,
    onOpenSettings: () -> Unit = {},
) {
    val m = state.metrics
    val r = state.rootfs
    val t = state.tunnel
    val isActive = state.serviceRunning

    val ramPct = if (m.ramTotalMb > 0) (m.ramUsedMb.toFloat() / m.ramTotalMb.toFloat()) * 100f else 0f
    val stPct = if (m.storageTotalGb > 0) (m.storageUsedGb / m.storageTotalGb) * 100f else 0f
    val batColor = when {
        m.thermalWarning -> AccentRose
        m.batteryPercent <= 20 -> AccentRose
        m.batteryTempC >= 39f -> AccentAmber
        else -> AccentEmerald
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("PocketVPS", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                val runtimeSubtitle = if (state.activeRuntime == "proot") {
                    "Mode Non-Root (PRoot) • ${r.arch.ifBlank { "arm64" }}"
                } else if (state.root.available) {
                    "${state.root.manager}${if (state.root.mountMasterSupported) " (-mm)" else ""} • ${r.arch.ifBlank { "arm64" }}"
                } else {
                    "Non-root terdeteksi • Pilih PRoot"
                }
                Text(
                    runtimeSubtitle,
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
            Row {
                IconButton(onClick = { controller.refreshAllAsync() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentCyan)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Rounded.Settings,
                        contentDescription = "Setelan & Logs",
                        tint = TextPrimary,
                    )
                }
            }
        }

        // Thermal warning banner
        if (m.thermalWarning) {
            VpsCard(borderColor = AccentRose) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = AccentRose)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Suhu baterai tinggi: ${String.format("%.1f", m.batteryTempC)}°C (batas ${state.thermalLimitC.toInt()}°C). Pastikan ventilasi aman!",
                        color = AccentRose,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // Runtime Mode Selector (Auto / Root Chroot / Non-Root PRoot)
        VpsCard(borderColor = if (state.activeRuntime == "proot") AccentCyan.copy(alpha = 0.55f) else BorderSlate) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mode Runtime VPS", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextPrimary)
                StatusPill(
                    label = if (state.activeRuntime == "proot") "AKTIF: PRoot" else "AKTIF: Root Chroot",
                    color = if (state.activeRuntime == "proot") AccentCyan else AccentEmerald,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.pocketvps.app.model.RuntimeMode.entries.forEach { mode ->
                    val selected = state.runtimeMode == mode
                    if (selected) {
                        Button(
                            onClick = { controller.setRuntimeMode(mode) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentCyan,
                                contentColor = Color(0xFF04222A),
                            ),
                        ) {
                            Text(mode.shortLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { controller.setRuntimeMode(mode) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        ) {
                            Text(mode.shortLabel, fontSize = 12.sp, color = TextPrimary, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    state.activeRuntime == "proot" && !state.prootAvailable -> state.prootDetails
                    state.activeRuntime == "proot" ->
                        "Tanpa root: memakai PRoot (${r.path}). Gunakan port >= 1024 & matikan optimasi baterai. Di Android 12+, matikan Phantom Process Killer bila proses berat berhenti."
                    state.root.available ->
                        "Root aktif (${state.root.manager}): performa Linux chroot native & semua port terbuka."
                    else ->
                        "Root tidak terdeteksi — aktifkan PRoot (Non-Root) atau pakai mode Auto."
                },
                fontSize = 11.sp,
                color = if (state.activeRuntime == "proot" && !state.prootAvailable) AccentRose else TextMuted,
            )
            if (state.activeRuntime == "proot" && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                Spacer(Modifier.height(4.dp))
                androidx.compose.material3.TextButton(
                    onClick = onOpenSettings,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                ) {
                    Text(
                        "Android 12+: Fix Phantom Process Killer (Shizuku) →",
                        fontSize = 11.sp,
                        color = AccentCyan,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Hero status card
        VpsCard(borderColor = if (isActive) AccentEmerald.copy(alpha = 0.6f) else BorderSlate) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (isActive) "Server VPS Aktif" else "Server Berhenti",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isActive) AccentEmerald else TextPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (isActive) "Web Admin & background service berjalan 24/7."
                        else "Nyalakan service untuk menjalankan Web Panel, chroot & SSH.",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
                StatusPill(
                    label = if (isActive) "ONLINE" else "OFFLINE",
                    color = if (isActive) AccentEmerald else AccentAmber,
                )
            }

            if (state.busy) {
                Spacer(Modifier.height(12.dp))
                Text(state.busyMessage, color = AccentCyan, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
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

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { if (isActive) controller.stopServerService() else controller.startServerService() },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isActive) AccentRose else AccentCyan,
                    contentColor = if (isActive) Color.White else Color(0xFF04222A),
                ),
            ) {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isActive) "Hentikan Server" else "Nyalakan Server 24/7", fontWeight = FontWeight.Bold)
            }
        }

        // Resource Overview 2x2 Grid with live sparklines
        Text("Penggunaan Resource HP (Live)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            ResourceTile(
                title = "CPU • ${m.cpuCores} CORE",
                primaryValue = "${String.format("%.1f", m.cpuPercent)}%",
                detail = if (m.cpuFreqMhz > 0) "${m.cpuFreqMhz} MHz • L ${String.format("%.2f", m.loadAvg1m)}" else "Load ${String.format("%.2f", m.loadAvg1m)}",
                fraction = m.cpuPercent / 100f,
                color = if (m.cpuPercent >= 85f) AccentRose else AccentCyan,
                sparkValues = m.cpuHistory,
                modifier = Modifier.weight(1f),
            )
            ResourceTile(
                title = "MEMORI (RAM)",
                primaryValue = "${String.format("%.0f", ramPct)}%",
                detail = "${String.format("%.1f", m.ramUsedMb / 1024f)}/${String.format("%.1f", m.ramTotalMb / 1024f)} GB",
                fraction = ramPct / 100f,
                color = usageColor(ramPct),
                sparkValues = m.ramHistory,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            ResourceTile(
                title = "STORAGE INTERNAL",
                primaryValue = "${String.format("%.0f", stPct)}%",
                detail = "Sisa ${String.format("%.1f", m.storageFreeGb)} GB",
                fraction = stPct / 100f,
                color = if (stPct >= 85f) AccentRose else AccentBlue,
                modifier = Modifier.weight(1f),
            )
            ResourceTile(
                title = "BATERAI & SUHU",
                primaryValue = "${m.batteryPercent}%",
                detail = "${String.format("%.1f", m.batteryTempC)}°C • ${m.batteryHealth}",
                fraction = m.batteryPercent / 100f,
                color = batColor,
                modifier = Modifier.weight(1f),
            )
        }

        // Detailed resource breakdown card
        VpsCard {
            Text("Rincian Performa Perangkat", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            InfoLine("CPU / Load Avg", "${m.cpuCores} core • ${String.format("%.2f", m.loadAvg1m)} / ${String.format("%.2f", m.loadAvg5m)}")
            if (m.cpuFreqMhz > 0) {
                InfoLine("Frekuensi CPU", "${m.cpuFreqMhz} MHz")
            }
            InfoLine("RAM Terpakai", "${m.ramUsedMb} MB")
            InfoLine("RAM Tersedia", "${m.ramAvailMb} MB / ${m.ramTotalMb} MB")
            if (m.swapTotalMb > 0) {
                InfoLine("Swap / ZRAM", "${m.swapUsedMb} MB / ${m.swapTotalMb} MB")
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = BorderSlate)
            InfoLine("Storage Terpakai", "${String.format("%.2f", m.storageUsedGb)} GB / ${String.format("%.2f", m.storageTotalGb)} GB")
            InfoLine("Storage Kosong", "${String.format("%.2f", m.storageFreeGb)} GB")
            InfoLine("Ukuran Rootfs Linux", "${r.sizeMb} MB")
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = BorderSlate)
            InfoLine("Status Baterai", "${if (m.isCharging) "Mengisi daya" else "Pakai baterai"} (${m.batteryHealth})")
            InfoLine(
                "Daya / Tegangan",
                buildString {
                    if (m.batteryVoltageMv > 0) append("${String.format("%.2f", m.batteryVoltageMv / 1000f)} V")
                    if (m.batteryCurrentMa != 0) {
                        if (isNotEmpty()) append(" • ")
                        append("${m.batteryCurrentMa} mA")
                    }
                    if (m.batteryPowerW > 0f) {
                        if (isNotEmpty()) append(" • ")
                        append("${String.format("%.1f", m.batteryPowerW)} W")
                    }
                    if (isEmpty()) append("-")
                },
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = BorderSlate)
            InfoLine("Jaringan Live", "↓ ${formatSpeed(m.rxSpeedKbps)}  ↑ ${formatSpeed(m.txSpeedKbps)}")
            InfoLine("Total Trafik", "↓ ${String.format("%.1f", m.rxTotalMb)} MB  ↑ ${String.format("%.1f", m.txTotalMb)} MB")
            InfoLine("Koneksi", "${m.networkType} (${m.primaryIp})")
            InfoLine("Uptime HP", formatUptime(m.uptimeSeconds))
        }

        // Service status pills
        VpsCard {
            Text("Status Komponen", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    label = if (state.activeRuntime == "proot") {
                        if (state.prootAvailable) "PRoot: OK" else "PRoot: N/A"
                    } else {
                        if (state.root.available) "Root: OK" else "Root: OFF"
                    },
                    color = if (state.activeRuntime == "proot") {
                        if (state.prootAvailable) AccentCyan else AccentRose
                    } else {
                        if (state.root.available) AccentEmerald else AccentRose
                    },
                )
                StatusPill(
                    label = when {
                        r.mounted -> if (state.activeRuntime == "proot") "PRoot: Ready" else "Chroot: Mounted"
                        r.installed -> "Linux: Terpasang"
                        else -> "Linux: Kosong"
                    },
                    color = if (r.mounted) AccentEmerald else AccentAmber,
                )
                StatusPill(
                    label = "SSH :${state.sshPort} ${if (r.sshRunning) "ON" else "OFF"}",
                    color = if (r.sshRunning) AccentEmerald else AccentAmber,
                )
                StatusPill(
                    label = "Web :${state.webPort} ${if (state.webServerRunning) "ON" else "OFF"}",
                    color = if (state.webServerRunning) AccentEmerald else AccentAmber,
                )
                StatusPill(
                    label = "Tunnel: ${if (t.running) "ON" else "OFF"}",
                    color = if (t.running) AccentEmerald else TextMuted,
                )
            }
        }

        // Quick access rows
        VpsCard {
            Text("Akses Cepat", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            CopyableRow("Web Admin Panel (LAN)", "http://${m.primaryIp}:${state.webPort}")
            Spacer(Modifier.height(8.dp))
            CopyableRow("Perintah SSH", "ssh root@${m.primaryIp} -p ${state.sshPort}")
            if (t.publicUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                CopyableRow("URL Publik Cloudflare", t.publicUrl)
            }
            if (!state.root.available) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { controller.recheckRoot() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Cek Ulang Akses Root", color = AccentCyan)
                }
            }
        }

        // Host info
        VpsCard {
            Text("Info Sistem", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            InfoLine("Perangkat", m.deviceModel)
            InfoLine("OS", m.androidVersion)
            InfoLine("Kernel", m.kernelVersion)
            InfoLine("Distro Linux", r.distro)
            InfoLine("Semua IP Lokal", m.localIps.joinToString(", ").ifBlank { m.primaryIp })
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = TextMuted, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}
