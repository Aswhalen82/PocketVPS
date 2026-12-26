package com.pocketvps.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.core.CronJob
import com.pocketvps.app.core.ListeningPort
import com.pocketvps.app.core.ProcessInfo
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.SurfaceElevated
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary
import kotlinx.coroutines.launch

private val CRON_PRESETS = listOf(
    "Tiap 5 mnt" to "*/5 * * * *",
    "Tiap jam" to "0 * * * *",
    "Tiap hari 03:00" to "0 3 * * *",
    "Saat boot" to "@reboot",
)

private val TIMEZONE_PRESETS = listOf(
    "Asia/Jakarta",
    "Asia/Makassar",
    "Asia/Jayapura",
    "UTC",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolboxScreen(
    state: VpsState,
    controller: VpsController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var crondRunning by remember { mutableStateOf(false) }
    var cronJobs by remember { mutableStateOf<List<CronJob>>(emptyList()) }
    var cronSchedule by remember { mutableStateOf("0 * * * *") }
    var cronCommand by remember { mutableStateOf("") }

    var ports by remember { mutableStateOf<List<ListeningPort>>(emptyList()) }
    var processes by remember { mutableStateOf<List<ProcessInfo>>(emptyList()) }
    var currentTz by remember { mutableStateOf("Asia/Jakarta") }
    var startupScript by remember { mutableStateOf("") }
    var backups by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    val backupSdf = remember { java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale.US) }

    val restorePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            controller.restoreVpsAsync(uri)
        }
    }

    fun refreshAllToolbox() {
        scope.launch {
            if (state.rootfs.installed) {
                val (running, jobs) = controller.toolbox.listCronJobs()
                crondRunning = running
                cronJobs = jobs
                processes = controller.toolbox.listChrootProcesses()
                currentTz = controller.toolbox.readCurrentTimezone()
                startupScript = controller.toolbox.readStartupScript()
            }
            ports = controller.toolbox.listListeningPorts()
            backups = controller.toolbox.listBackups()
        }
    }

    LaunchedEffect(state.rootfs.installed, state.rootfs.mounted, state.lastBackupAtMs) {
        refreshAllToolbox()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("VPS Toolbox", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text("Cron, port aktif, proses, backup, timezone & diagnostik.", color = TextMuted, fontSize = 12.sp)
            }
            IconButton(onClick = { refreshAllToolbox() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentCyan)
            }
        }

        InstallConsoleCard(console = state.installConsole, controller = controller)

        // Quick Maintenance: Backup / Restore / Schedule / Share Sheet / Cache / Network Diag
        VpsCard {
            Text("Perawatan & Auto-Backup", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Backup menyimpan /var/www/apps, /var/www/html, /etc/pocketvps, /root/.ssh & /etc/nginx ke ${controller.toolbox.getPreferredBackupDir().absolutePath}.",
                fontSize = 12.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { controller.backupVpsAsync() },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                ) {
                    Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Backup .tar.gz", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { restorePicker.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream", "*/*")) },
                ) {
                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Restore", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { controller.cleanCachesAsync() }) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Bersihkan Cache", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { controller.runNetworkDiagAsync() }) {
                    Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Diagnostik WAN/DNS", fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Jadwal Auto-Backup", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("off" to "Nonaktif", "daily" to "Harian", "weekly" to "Mingguan").forEach { (id, label) ->
                    FilterChip(
                        selected = state.backupSchedule == id,
                        onClick = { controller.setBackupSchedule(id) },
                        label = { Text(label, fontSize = 11.sp) },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (state.lastBackupAtMs > 0L) "Terakhir: ${backupSdf.format(java.util.Date(state.lastBackupAtMs))}" else "Belum ada auto-backup",
                    fontSize = 11.sp,
                    color = TextMuted,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Simpan maks:", fontSize = 11.sp, color = TextMuted)
                    TextButtonFallback("-", AccentCyan) {
                        controller.setBackupRetention(state.backupRetention - 1)
                    }
                    Text("${state.backupRetention}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextPrimary)
                    TextButtonFallback("+", AccentCyan) {
                        controller.setBackupRetention(state.backupRetention + 1)
                    }
                }
            }

            if (backups.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Backup Tersimpan (${backups.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    backups.take(6).forEach { file ->
                        val sizeKb = (file.length() / 1024L).coerceAtLeast(1L)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceElevated)
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.name, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${sizeKb} KB • ${backupSdf.format(java.util.Date(file.lastModified()))}", fontSize = 10.sp, color = TextMuted)
                            }
                            TextButtonFallback("BAGIKAN", AccentCyan) {
                                scope.launch {
                                    val staged = controller.toolbox.stageBackupForShare(file)
                                    if (staged == null) {
                                        Toast.makeText(context, "Gagal menyiapkan file backup untuk dibagikan", Toast.LENGTH_SHORT).show()
                                    } else {
                                        runCatching {
                                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                staged,
                                            )
                                            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                                type = "application/gzip"
                                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(android.content.Intent.createChooser(shareIntent, "Bagikan Backup PocketVPS"))
                                        }.onFailure {
                                            Toast.makeText(context, "Error share: ${it.message}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            TextButtonFallback("HAPUS", AccentRose) {
                                scope.launch {
                                    controller.toolbox.deleteBackup(file)
                                    refreshAllToolbox()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Timezone Switcher
        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Timezone Linux", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                StatusPill(label = currentTz, color = AccentCyan)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TIMEZONE_PRESETS.forEach { tz ->
                    FilterChip(
                        selected = currentTz == tz,
                        onClick = {
                            currentTz = tz
                            controller.setTimezoneAsync(tz)
                        },
                        label = { Text(tz, fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                    )
                }
            }
        }

        // Cron Scheduler
        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                    Text("Cron Scheduler", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                }
                Switch(
                    checked = crondRunning,
                    onCheckedChange = { enable ->
                        scope.launch {
                            val r = controller.toolbox.toggleCrond(enable)
                            Toast.makeText(context, r.combined.ifBlank { if (enable) "crond aktif" else "crond mati" }, Toast.LENGTH_SHORT).show()
                            refreshAllToolbox()
                        }
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CRON_PRESETS.forEach { (label, expr) ->
                    FilterChip(
                        selected = cronSchedule == expr,
                        onClick = { cronSchedule = expr },
                        label = { Text(label, fontSize = 11.sp) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = cronSchedule,
                onValueChange = { cronSchedule = it },
                singleLine = true,
                label = { Text("Jadwal cron") },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = cronCommand,
                onValueChange = { cronCommand = it },
                singleLine = true,
                label = { Text("Perintah (mis. curl -s http://127.0.0.1:8081/ping)") },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        val r = controller.toolbox.addCronJob(cronSchedule, cronCommand)
                        Toast.makeText(context, if (r.isSuccess) "Cron ditambahkan" else r.combined, Toast.LENGTH_SHORT).show()
                        if (r.isSuccess) cronCommand = ""
                        refreshAllToolbox()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
            ) {
                Text("Tambah Cron Job", fontWeight = FontWeight.Bold)
            }

            if (cronJobs.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cronJobs.forEach { job ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceElevated)
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(job.schedule, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                                Text(job.command, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextPrimary, maxLines = 2)
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        controller.toolbox.deleteCronJob(job.raw)
                                        refreshAllToolbox()
                                    }
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Hapus", tint = AccentRose, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // Active Listening Ports
        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Port Aktif (${ports.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                Text("LISTEN", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = AccentEmerald)
            }
            Spacer(Modifier.height(8.dp))
            if (ports.isEmpty()) {
                Text("Tidak ada port listening terdeteksi.", fontSize = 12.sp, color = TextMuted)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    ports.take(25).forEach { p ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceElevated)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${p.proto.uppercase()} :${p.port}",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = AccentCyan,
                            )
                            Text(
                                "${p.address} (${p.process})",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Chroot Process Manager
        VpsCard {
            Text("Proses Linux Teratas (${processes.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            if (processes.isEmpty()) {
                Text("Chroot belum aktif atau daftar proses kosong.", fontSize = 12.sp, color = TextMuted)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    processes.take(20).forEach { proc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceElevated)
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "PID ${proc.pid} • ${proc.user} • CPU ${proc.cpu} • RAM ${proc.mem}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = AccentAmber,
                                )
                                Text(
                                    proc.command,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButtonFallback("TERM", AccentAmber) {
                                scope.launch {
                                    val r = controller.toolbox.killProcess(proc.pid, force = false)
                                    Toast.makeText(context, r.combined.ifBlank { "TERM dikirim" }, Toast.LENGTH_SHORT).show()
                                    refreshAllToolbox()
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            TextButtonFallback("KILL", AccentRose) {
                                scope.launch {
                                    val r = controller.toolbox.killProcess(proc.pid, force = true)
                                    Toast.makeText(context, r.combined.ifBlank { "KILL dikirim" }, Toast.LENGTH_SHORT).show()
                                    refreshAllToolbox()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Startup Script Editor (/etc/pocketvps/services.sh)
        VpsCard {
            Text("Startup Script (services.sh)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Dijalankan otomatis saat Linux chroot di-mount (file: /etc/pocketvps/services.sh, otomatis chmod +x).",
                fontSize = 12.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = startupScript,
                onValueChange = { startupScript = it },
                minLines = 5,
                maxLines = 12,
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        val r = controller.toolbox.saveStartupScript(startupScript)
                        Toast.makeText(context, if (r.isSuccess) "services.sh disimpan (+x)" else r.combined, Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
            ) {
                Text("Simpan services.sh", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TextButtonFallback(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = color, fontFamily = FontFamily.Monospace)
    }
}
