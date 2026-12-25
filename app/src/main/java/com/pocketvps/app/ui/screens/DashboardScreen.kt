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
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.pocketvps.app.ui.components.MetricBar
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.components.formatUptime
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentBlue
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    state: VpsState,
    controller: VpsController,
) {
    val m = state.metrics
    val r = state.rootfs
    val t = state.tunnel
    val isActive = state.serviceRunning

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
                Text(
                    if (state.root.available) "${state.root.manager} • ${r.arch.ifBlank { "arm64" }}" else "Akses root belum aktif",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
            IconButton(onClick = { controller.refreshAllAsync() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentCyan)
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

        // Hero status card
        VpsCard(borderColor = if (isActive) AccentEmerald.copy(alpha = 0.6f) else Color(0xFF25324A)) {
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

        // Service status pills
        VpsCard {
            Text("Status Komponen", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    label = if (state.root.available) "Root: OK" else "Root: OFF",
                    color = if (state.root.available) AccentEmerald else AccentRose,
                )
                StatusPill(
                    label = when {
                        r.mounted -> "Chroot: Mounted"
                        r.installed -> "Chroot: Ready"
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

        // Resource metrics
        VpsCard {
            Text("Monitor Resource Realtime", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(12.dp))
            MetricBar(
                label = "CPU (${m.cpuCores} core)",
                valueText = "${String.format("%.1f", m.cpuPercent)}%",
                fraction = m.cpuPercent / 100f,
                color = AccentCyan,
            )
            Spacer(Modifier.height(12.dp))
            val ramFrac = if (m.ramTotalMb > 0) m.ramUsedMb.toFloat() / m.ramTotalMb.toFloat() else 0f
            MetricBar(
                label = "RAM",
                valueText = "${m.ramUsedMb} / ${m.ramTotalMb} MB",
                fraction = ramFrac,
                color = AccentEmerald,
            )
            Spacer(Modifier.height(12.dp))
            val stFrac = if (m.storageTotalGb > 0) m.storageUsedGb / m.storageTotalGb else 0f
            MetricBar(
                label = "Storage Internal",
                valueText = "${String.format("%.1f", m.storageUsedGb)} / ${String.format("%.1f", m.storageTotalGb)} GB",
                fraction = stFrac,
                color = AccentBlue,
                subText = "Ukuran Rootfs Linux: ${r.sizeMb} MB",
            )
            Spacer(Modifier.height(12.dp))
            MetricBar(
                label = "Baterai & Suhu",
                valueText = "${m.batteryPercent}% • ${String.format("%.1f", m.batteryTempC)}°C",
                fraction = m.batteryPercent / 100f,
                color = if (m.thermalWarning) AccentRose else AccentAmber,
                subText = "${if (m.isCharging) "Sedang mengisi daya" else "Tidak mengisi daya"} • Uptime ${formatUptime(m.uptimeSeconds)}",
            )
        }

        // Host info
        VpsCard {
            Text("Info Perangkat", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            InfoLine("Model", m.deviceModel)
            InfoLine("OS", m.androidVersion)
            InfoLine("Kernel", m.kernelVersion)
            InfoLine("Distro", r.distro)
            InfoLine("Jaringan", "${m.networkType} (${m.primaryIp})")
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
