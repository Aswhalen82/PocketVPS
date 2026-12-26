package com.pocketvps.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.LogLevel
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.CopyableRow
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.components.copyToClipboard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    state: VpsState,
    controller: VpsController,
) {
    val context = LocalContext.current
    val prefs = controller.prefs
    val logs by controller.logs.logs.collectAsState()

    var webPort by remember { mutableStateOf(prefs.webPort.toString()) }
    var sshPort by remember { mutableStateOf(prefs.sshPort.toString()) }
    var adminPass by remember { mutableStateOf(prefs.adminPassword) }
    var sshPass by remember { mutableStateOf(prefs.sshRootPassword) }
    var sshPubKey by remember { mutableStateOf(prefs.sshAuthorizedKey) }
    var thermalLimit by remember { mutableStateOf(prefs.thermalLimitC.toInt().toString()) }

    var bindAll by remember { mutableStateOf(prefs.bindAllInterfaces) }
    var autoStartBoot by remember { mutableStateOf(prefs.autoStartBoot) }
    var autoMount by remember { mutableStateOf(prefs.autoMountOnStart) }
    var autoSsh by remember { mutableStateOf(prefs.autoStartSshOnStart) }
    var bindSdcard by remember { mutableStateOf(prefs.bindSdcard) }
    var wakeLock by remember { mutableStateOf(prefs.wakeLockEnabled) }
    var wifiLock by remember { mutableStateOf(prefs.wifiLockEnabled) }
    var prootNoSeccomp by remember { mutableStateOf(prefs.prootNoSeccomp) }

    val sdf = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings & Logs", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)

        VpsCard {
            Text("Mode Runtime (Root / Non-Root)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Pilih Root (Chroot) untuk performa native, Non-Root (PRoot) untuk HP tanpa root, atau Auto.",
                fontSize = 12.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                com.pocketvps.app.model.RuntimeMode.entries.forEach { mode ->
                    val selected = state.runtimeMode == mode
                    if (selected) {
                        Button(
                            onClick = { controller.setRuntimeMode(mode) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                        ) { Text(mode.shortLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
                    } else {
                        OutlinedButton(
                            onClick = { controller.setRuntimeMode(mode) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text(mode.shortLabel, fontSize = 12.sp, color = TextPrimary, maxLines = 1) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Status: ${if (state.activeRuntime == "proot") state.prootDetails else if (state.root.available) "${state.root.manager} (${state.root.details})" else "Root tidak tersedia"}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = AccentCyan,
            )
            Spacer(Modifier.height(6.dp))
            SettingToggle("PRoot Compatibility (PROOT_NO_SECCOMP)", prootNoSeccomp) {
                prootNoSeccomp = it
                prefs.prootNoSeccomp = it
            }
        }

        VpsCard {
            Text("Kredensial & Port", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = webPort,
                    onValueChange = { webPort = it.filter(Char::isDigit) },
                    label = { Text("Port Web Panel") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = sshPort,
                    onValueChange = { sshPort = it.filter(Char::isDigit) },
                    label = { Text("Port SSH") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = adminPass,
                onValueChange = { adminPass = it },
                label = { Text("Password Web Admin Panel") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            CopyableRow("Password Panel Aktif", adminPass)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = sshPass,
                onValueChange = { sshPass = it },
                label = { Text("Password Root SSH Linux") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            CopyableRow("Password SSH Aktif", sshPass)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = sshPubKey,
                onValueChange = { sshPubKey = it },
                label = { Text("SSH Public Key (Opsional)") },
                placeholder = { Text("ssh-ed25519 AAAA...") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        adminPass = VpsPrefs.generateStrongPassword(14)
                        sshPass = VpsPrefs.generateStrongPassword(16)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Acak Password", color = AccentCyan, fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        prefs.webPort = webPort.toIntOrNull() ?: 8080
                        prefs.sshPort = sshPort.toIntOrNull() ?: 2222
                        prefs.adminPassword = adminPass
                        prefs.sshRootPassword = sshPass
                        prefs.sshAuthorizedKey = sshPubKey
                        prefs.thermalLimitC = thermalLimit.toFloatOrNull() ?: 44f
                        prefs.bindAllInterfaces = bindAll
                        prefs.autoStartBoot = autoStartBoot
                        prefs.autoMountOnStart = autoMount
                        prefs.autoStartSshOnStart = autoSsh
                        prefs.bindSdcard = bindSdcard
                        prefs.wakeLockEnabled = wakeLock
                        prefs.wifiLockEnabled = wifiLock
                        controller.syncPrefsToState()
                        Toast.makeText(context, "Pengaturan disimpan! Restart service/SSH untuk menerapkan port baru.", Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                ) {
                    Text("Simpan", fontWeight = FontWeight.Bold)
                }
            }
        }

        VpsCard {
            Text("Performa 24/7 & Sistem", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            SettingToggle("Ekspos Web Panel ke LAN (0.0.0.0)", bindAll) { bindAll = it }
            SettingToggle("Auto-start saat HP menyala (Boot)", autoStartBoot) { autoStartBoot = it }
            SettingToggle("Auto-mount chroot saat service aktif", autoMount) { autoMount = it }
            SettingToggle("Auto-start SSHD saat chroot mount", autoSsh) { autoSsh = it }
            SettingToggle("Bind /sdcard ke /mnt/sdcard", bindSdcard) { bindSdcard = it }
            SettingToggle("CPU Partial WakeLock", wakeLock) { wakeLock = it }
            SettingToggle("Wi-Fi Low Latency Lock", wifiLock) { wifiLock = it }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = thermalLimit,
                onValueChange = { thermalLimit = it.filter(Char::isDigit) },
                label = { Text("Batas Peringatan Suhu Baterai (°C)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Matikan Optimasi Baterai (Wajib 24/7)", color = AccentAmber)
            }
        }

        // Android 12+ Phantom Process Killer Fix (Shizuku + ADB fallback)
        VpsCard(borderColor = if (state.shizukuStatus.permissionGranted) AccentEmerald.copy(alpha = 0.5f) else BorderSlate) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Fix Phantom Process Killer", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary, modifier = Modifier.weight(1f))
                com.pocketvps.app.ui.components.StatusPill(
                    label = when {
                        state.shizukuStatus.permissionGranted -> "SHIZUKU OK"
                        state.shizukuStatus.running -> "PERLU IZIN"
                        state.shizukuStatus.installed -> "MATI"
                        else -> "NO SHIZUKU"
                    },
                    color = when {
                        state.shizukuStatus.permissionGranted -> AccentEmerald
                        state.shizukuStatus.running -> AccentAmber
                        else -> TextMuted
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Android 12+ dapat membunuh proses background berat (Node/Bot/PRoot). Gunakan Shizuku 1-Tap Fix atau salin perintah ADB Wireless Debugging.",
                fontSize = 12.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(6.dp))
            Text(state.shizukuStatus.message, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = AccentCyan)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { controller.refreshShizukuStatus() },
                    modifier = Modifier.weight(1f),
                ) { Text("Cek Status", fontSize = 11.sp, color = TextPrimary) }
                if (state.shizukuStatus.running && !state.shizukuStatus.permissionGranted) {
                    Button(
                        onClick = {
                            com.pocketvps.app.core.ShizukuHelper.requestPermission()
                            Toast.makeText(context, "Berikan izin Shizuku lalu tekan Cek Status.", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color(0xFF061B22)),
                    ) { Text("Izinkan", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                } else {
                    Button(
                        onClick = { controller.applyShizukuPhantomFix() },
                        enabled = state.shizukuStatus.permissionGranted && !state.busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                    ) { Text("1-Tap Fix", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(8.dp))
            CopyableRow("Perintah ADB Fallback (PC / Wireless Debugging)", com.pocketvps.app.core.ShizukuHelper.ADB_COMMAND_TEXT)
        }

        VpsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("System Logs (${logs.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                Row {
                    TextButton(onClick = { copyToClipboard(context, "Log PocketVPS", controller.logs.formatPlainText()) }) {
                        Text("Salin", color = AccentCyan, fontSize = 12.sp)
                    }
                    TextButton(onClick = { controller.logs.clear() }) {
                        Text("Hapus", color = AccentRose, fontSize = 12.sp)
                    }
                }
            }
            SettingToggle("Log Hanya di RAM (Hemat Flash)", state.logsInMemoryOnly) {
                controller.setLogsInMemoryOnly(it)
            }
            Text(
                "Password, token, Bearer, JWT, dan private key disamarkan otomatis sebelum masuk log.",
                fontSize = 11.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF070A10))
                    .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (logs.isEmpty()) {
                    Text("(belum ada aktivitas)", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMuted)
                } else {
                    logs.asReversed().forEach { entry ->
                        val color = when (entry.level) {
                            LogLevel.OK -> AccentEmerald
                            LogLevel.WARN -> AccentAmber
                            LogLevel.ERROR -> AccentRose
                            LogLevel.INFO -> TextPrimary
                        }
                        Text(
                            "[${sdf.format(Date(entry.timestamp))}] [${entry.source}] ${entry.message}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = color,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
