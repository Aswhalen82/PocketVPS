package com.pocketvps.app.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.model.AppType
import com.pocketvps.app.model.DeployedApp
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.CopyableRow
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeployScreen(
    state: VpsState,
    controller: VpsController,
) {
    val context = LocalContext.current
    var sourceTab by remember { mutableStateOf("git") } // "git", "file", "wabot"

    var appName by remember { mutableStateOf("") }
    var repoUrl by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf("main") }
    var portStr by remember { mutableStateOf("8081") }
    var installCmd by remember { mutableStateOf("") }
    var startCmd by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(AppType.STATIC) }
    var pendingDelete by remember { mutableStateOf<DeployedApp?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            var fileName = "site.zip"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && cursor.moveToFirst()) {
                    fileName = cursor.getString(nameIdx) ?: fileName
                }
            }
            val finalName = appName.trim().ifBlank { fileName.substringBeforeLast('.') }
            val port = portStr.toIntOrNull() ?: 8081
            controller.deployAppFromFile(finalName, uri, fileName, selectedType, port, startCmd)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Deploy Web, Git & Bot", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(
            "Jalankan website dari file .zip/.html, clone repository GitHub, atau jalankan Bot WA / API 24/7 seperti VPS sungguhan.",
            color = TextMuted,
            fontSize = 12.sp,
        )

        InstallConsoleCard(
            console = state.installConsole,
            controller = controller,
        )

        // Deploy source selector
        VpsCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sourceTab == "git",
                    onClick = { sourceTab = "git" },
                    label = { Text("Via Git") },
                )
                FilterChip(
                    selected = sourceTab == "file",
                    onClick = { sourceTab = "file" },
                    label = { Text("Via File") },
                )
                FilterChip(
                    selected = sourceTab == "wabot",
                    onClick = { sourceTab = "wabot" },
                    label = { Text("Bot WA") },
                )
            }

            Spacer(Modifier.height(10.dp))

            when (sourceTab) {
                "git", "file" -> {
                    OutlinedTextField(
                        value = appName,
                        onValueChange = { appName = it },
                        label = { Text("Nama App / Website") },
                        placeholder = { Text("mis: portofolio / api-ku / bot-wa") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Tipe Project", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppType.entries.forEach { t ->
                            FilterChip(
                                selected = selectedType == t,
                                onClick = { selectedType = t },
                                label = { Text(t.label, fontSize = 11.sp) },
                            )
                        }
                    }
                    val estRam = when (selectedType) {
                        AppType.STATIC -> 32
                        AppType.PYTHON -> 96
                        AppType.PHP -> 128
                        AppType.NODE -> 160
                    }
                    val ramFit = com.pocketvps.app.core.ChrootManager.evaluateRamFit(estRam, state.metrics.ramAvailMb)
                    Text(
                        when (ramFit) {
                            com.pocketvps.app.model.RamFit.LOW -> "⚠ Estimasi RAM ~$estRam MB (sisa RAM HP: ${state.metrics.ramAvailMb} MB — berisiko OOM!)"
                            com.pocketvps.app.model.RamFit.TIGHT -> "Estimasi RAM ~$estRam MB (sisa RAM HP: ${state.metrics.ramAvailMb} MB — cukup ketat)"
                            com.pocketvps.app.model.RamFit.OK -> "Estimasi RAM: ~$estRam MB • Sisa RAM HP: ${state.metrics.ramAvailMb} MB"
                        },
                        fontSize = 11.sp,
                        color = when (ramFit) {
                            com.pocketvps.app.model.RamFit.LOW -> AccentRose
                            com.pocketvps.app.model.RamFit.TIGHT -> AccentAmber
                            com.pocketvps.app.model.RamFit.OK -> TextMuted
                        },
                    )

                    if (sourceTab == "git") {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = repoUrl,
                            onValueChange = { repoUrl = it },
                            label = { Text("Git Repository URL") },
                            placeholder = { Text("https://github.com/user/repo.git") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = branch,
                                onValueChange = { branch = it },
                                label = { Text("Branch") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = portStr,
                                onValueChange = { portStr = it.filter(Char::isDigit) },
                                label = { Text("Port (Web/PHP)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (selectedType == AppType.NODE || selectedType == AppType.PYTHON) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = installCmd,
                                onValueChange = { installCmd = it },
                                label = { Text("Install Cmd (Opsional)") },
                                placeholder = {
                                    Text(if (selectedType == AppType.NODE) "npm install" else "pip install -r requirements.txt")
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = startCmd,
                                onValueChange = { startCmd = it },
                                label = { Text("Start Cmd (Opsional)") },
                                placeholder = {
                                    Text(if (selectedType == AppType.NODE) "npm start / node index.js" else "python3 app.py")
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                controller.deployAppFromGit(
                                    name = appName.trim(),
                                    repoUrl = repoUrl.trim(),
                                    branch = branch.trim().ifBlank { "main" },
                                    type = selectedType,
                                    port = portStr.toIntOrNull() ?: 8081,
                                    installCmd = installCmd,
                                    startCmd = startCmd,
                                )
                            },
                            enabled = state.rootfs.installed && !state.busy && appName.isNotBlank() && repoUrl.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                        ) {
                            Text("Clone & Deploy Sekarang", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = portStr,
                            onValueChange = { portStr = it.filter(Char::isDigit) },
                            label = { Text("Port (Web Statis / PHP)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (selectedType == AppType.NODE || selectedType == AppType.PYTHON) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = startCmd,
                                onValueChange = { startCmd = it },
                                label = { Text("Start Cmd (Opsional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Pilih file .zip (project website/bot) atau file .html tunggal. Jika .zip punya 1 folder pembungkus, otomatis diratakan.",
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            enabled = state.rootfs.installed && !state.busy,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                        ) {
                            Text("Pilih File (.zip / .html) & Deploy", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                "wabot" -> {
                    Text("Jalankan Bot WhatsApp 24/7", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "PocketVPS bisa menjalankan bot WA, Telegram, Discord, API & cron job layaknya VPS sungguhan:\n" +
                            "• Paling lancar: Baileys (WebSocket, ringan ~60–150 MB RAM, jalan mulus di Alpine maupun Ubuntu).\n" +
                            "• whatsapp-web.js / Puppeteer: butuh Chromium + RAM besar (400–800 MB), lebih cocok di Ubuntu 24.04.\n" +
                            "• Pasang stack 'Bot WA & Media Tools' di tab Linux terlebih dulu agar Node.js, FFmpeg, ImageMagick, WebP & PM2 siap.",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = appName,
                        onValueChange = { appName = it },
                        label = { Text("Nama Folder Bot WA") },
                        placeholder = { Text("bot-wa") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            controller.createWaBotTemplate(appName.ifBlank { "bot-wa" })
                        },
                        enabled = state.rootfs.installed && !state.busy,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                    ) {
                        Text("Buat Starter Bot WA (Baileys)", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    CopyableRow(
                        "Pairing QR di tab Shell (Linux Chroot)",
                        "cd /var/www/apps/${appName.trim().ifBlank { "bot-wa" }.lowercase().replace(Regex("[^a-z0-9]+"), "-")} && npm install && npm start",
                    )
                }
            }
        }

        // Deployed apps list
        Text(
            "Aplikasi & Website Terdeploy (${state.deployedApps.size})",
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            color = TextPrimary,
        )

        if (state.deployedApps.isEmpty()) {
            VpsCard {
                Text(
                    "Belum ada app terdeploy. Deploy website statis/PHP, repo Git, atau starter Bot WA dari form di atas.",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        } else {
            state.deployedApps.forEach { app ->
                VpsCard(borderColor = if (app.running) AccentEmerald.copy(alpha = 0.5f) else Color(0xFF25324A)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                            Text(
                                "${app.type.label} • ${app.sourceKind.uppercase()}${if (app.pid != null) " • PID ${app.pid}" else ""}",
                                color = TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                        StatusPill(
                            label = if (app.running) "AKTIF" else "MATI",
                            color = if (app.running) AccentEmerald else AccentAmber,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(app.path, color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    if (app.port > 0) {
                        Spacer(Modifier.height(6.dp))
                        CopyableRow("URL App", "http://${state.metrics.primaryIp}:${app.port}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Auto-Restart", fontSize = 11.sp, color = TextMuted)
                            androidx.compose.material3.Switch(
                                checked = app.autoRestart,
                                onCheckedChange = { controller.setAppAutoRestart(app, it) },
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Urutan", fontSize = 11.sp, color = TextMuted)
                            TextButton(
                                onClick = { controller.setAppStartOrder(app, app.startOrder - 1) },
                                enabled = app.startOrder > 1,
                            ) { Text("-", color = AccentCyan, fontWeight = FontWeight.Bold) }
                            Text("#${app.startOrder}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextPrimary)
                            TextButton(
                                onClick = { controller.setAppStartOrder(app, app.startOrder + 1) },
                                enabled = app.startOrder < 99,
                            ) { Text("+", color = AccentCyan, fontWeight = FontWeight.Bold) }
                        }
                    }
                    if (app.restartCount > 0) {
                        Text(
                            "Supervisor restart: ${app.restartCount}x",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = AccentAmber,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (app.running) controller.stopDeployedApp(app)
                                else controller.startDeployedApp(app)
                            },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (app.running) AccentAmber else AccentEmerald,
                                contentColor = Color(0xFF061B22),
                            ),
                        ) {
                            Text(if (app.running) "Stop" else "Start", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (app.sourceKind == "git") {
                            OutlinedButton(
                                onClick = { controller.pullAndRestartDeployedApp(app) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Pull", color = AccentCyan, fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { controller.showDeployedAppLogs(app) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Log", color = TextPrimary, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { pendingDelete = app },
                            enabled = !state.busy,
                        ) {
                            Text("Hapus", color = AccentRose, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { app ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Hapus ${app.name}?") },
            text = { Text("Folder ${app.path} dan konfigurasi proses/Nginx akan dihapus.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    controller.deleteDeployedApp(app)
                }) { Text("Hapus", color = AccentRose) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Batal") }
            },
        )
    }
}
