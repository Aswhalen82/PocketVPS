package com.pocketvps.app.ui.screens

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.pocketvps.app.core.RootShell
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.CopyableRow
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.components.copyToClipboard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.SurfaceElevated
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val BOOKMARKS = listOf(
    "/root",
    "/var/www/apps",
    "/var/www/html",
    "/etc/nginx",
    "/etc/pocketvps",
    "/var/log",
    "/mnt/sdcard",
    "/",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileManagerScreen(
    state: VpsState,
    controller: VpsController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var subTab by remember { mutableStateOf("files") } // "files" | "sftp"

    // File manager state
    var currentPath by remember { mutableStateOf("/root") }
    var pathInput by remember { mutableStateOf("/root") }
    var searchQuery by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    // Dialog states
    var editingPath by remember { mutableStateOf<String?>(null) }
    var editingContent by remember { mutableStateOf("") }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var chmodTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var chmodValue by remember { mutableStateOf("644") }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var pendingExportPath by remember { mutableStateOf<String?>(null) }

    // SFTP & SSH Key state
    var pubKey by remember { mutableStateOf("") }
    var authKeys by remember { mutableStateOf("") }
    var sshSessions by remember { mutableStateOf<List<String>>(emptyList()) }
    var passAuthEnabled by remember { mutableStateOf(controller.prefs.sshPasswordAuthEnabled) }

    fun loadDir(path: String) {
        val norm = RootShell.normalizeChrootPath(path)
        currentPath = norm
        pathInput = norm
        loading = true
        scope.launch {
            entries = if (searchQuery.isNotBlank()) {
                controller.chroot.searchFiles(norm, searchQuery)
            } else {
                controller.chroot.listFiles(norm)
            }
            loading = false
        }
    }

    fun loadSftpData() {
        scope.launch {
            pubKey = controller.chroot.readSshPublicKey()
            authKeys = controller.chroot.readAuthorizedKeys()
            sshSessions = controller.chroot.listActiveSshSessions()
            passAuthEnabled = controller.prefs.sshPasswordAuthEnabled
        }
    }

    LaunchedEffect(subTab, state.rootfs.mounted) {
        if (state.rootfs.installed) {
            if (subTab == "files") loadDir(currentPath) else loadSftpData()
        }
    }

    val uploadPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                var fileName = "upload_${System.currentTimeMillis()}"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) fileName = c.getString(idx) ?: fileName
                }
                val temp = withContext(Dispatchers.IO) {
                    val f = File(context.cacheDir, "fm_up_${System.nanoTime()}")
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        FileOutputStream(f).use { out -> inp.copyTo(out, 32 * 1024) }
                    }
                    f
                }
                val dest = if (currentPath == "/") "/$fileName" else "$currentPath/$fileName"
                val res = controller.chroot.writeUploadedBytes(dest, temp)
                temp.delete()
                Toast.makeText(
                    context,
                    if (res.isSuccess) "Upload selesai: $fileName" else "Upload gagal: ${res.combined}",
                    Toast.LENGTH_SHORT,
                ).show()
                loadDir(currentPath)
            }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val src = pendingExportPath
        pendingExportPath = null
        if (uri != null && src != null) {
            scope.launch {
                val res = controller.toolbox.exportChrootFileToUri(src, uri)
                Toast.makeText(
                    context,
                    if (res.isSuccess) res.stdout else res.stderr,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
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
                Text("Files & SFTP", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text("Kelola file rootfs Linux, arsip, chmod & kunci SSH.", color = TextMuted, fontSize = 12.sp)
            }
            StatusPill(
                label = if (state.rootfs.sshRunning) "SFTP ON" else "SFTP OFF",
                color = if (state.rootfs.sshRunning) AccentEmerald else AccentAmber,
            )
        }

        // Segmented toggle
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = subTab == "files",
                onClick = { subTab = "files" },
                label = { Text("File Manager") },
            )
            FilterChip(
                selected = subTab == "sftp",
                onClick = { subTab = "sftp" },
                label = { Text("SFTP & SSH Key") },
            )
        }

        if (subTab == "files") {
            if (!state.rootfs.installed) {
                VpsCard(borderColor = AccentAmber.copy(alpha = 0.5f)) {
                    Text("Linux Rootfs belum terpasang", fontWeight = FontWeight.SemiBold, color = AccentAmber)
                    Spacer(Modifier.height(4.dp))
                    Text("Pasang distro Linux di tab Linux terlebih dahulu untuk menjelajahi file.", fontSize = 12.sp, color = TextMuted)
                }
            } else {
                // Bookmarks bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BOOKMARKS.forEach { bm ->
                        val active = currentPath == bm
                        Text(
                            text = bm,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = if (active) Color(0xFF04222A) else AccentCyan,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (active) AccentCyan else SurfaceElevated)
                                .border(1.dp, if (active) AccentCyan else BorderSlate, RoundedCornerShape(99.dp))
                                .clickable {
                                    searchQuery = ""
                                    loadDir(bm)
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                // Path & search controls
                VpsCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        IconButton(
                            onClick = {
                                val p = currentPath.trimEnd('/')
                                val parent = if (p.contains('/')) p.substringBeforeLast('/').ifBlank { "/" } else "/"
                                searchQuery = ""
                                loadDir(parent)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Naik", tint = AccentCyan)
                        }
                        OutlinedTextField(
                            value = pathInput,
                            onValueChange = { pathInput = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                            label = { Text("Path Linux") },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = { searchQuery = ""; loadDir(pathInput) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                        ) {
                            Text("Buka", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            placeholder = { Text("Cari nama file (maks depth 3)...", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = { loadDir(currentPath) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentCyan)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { newFileName = ""; showNewFileDialog = true }) {
                            Icon(Icons.Rounded.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("File Baru", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { newFolderName = ""; showNewFolderDialog = true }) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Folder", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { uploadPicker.launch(arrayOf("*/*")) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Upload dari HP", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Entries list
                VpsCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (loading) "Memuat..." else "${entries.size} item di $currentPath",
                            fontSize = 12.sp,
                            color = TextMuted,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (entries.isEmpty() && !loading) {
                        Text("Direktori kosong atau tidak dapat dibaca.", fontSize = 12.sp, color = TextMuted)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            entries.forEach { item ->
                                val name = item["name"] as? String ?: ""
                                val path = item["path"] as? String ?: ""
                                val type = item["type"] as? String ?: "file"
                                val size = (item["size"] as? Number)?.toLong() ?: 0L
                                val mode = item["mode"] as? String ?: ""
                                val isDir = type == "dir"
                                val lower = name.lowercase()
                                val isArchive = lower.endsWith(".zip") || lower.endsWith(".tar.gz") ||
                                    lower.endsWith(".tgz") || lower.endsWith(".tar.xz") || lower.endsWith(".tar")

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceElevated)
                                        .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (isDir) {
                                                searchQuery = ""
                                                loadDir(path)
                                            } else {
                                                scope.launch {
                                                    val res = controller.chroot.readFileText(path)
                                                    if (res.isSuccess) {
                                                        editingPath = path
                                                        editingContent = res.getOrDefault("")
                                                    } else {
                                                        Toast.makeText(context, "Tidak bisa membaca file (biner / permission)", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        }
                                        .padding(10.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = if (isDir) AccentCyan else TextMuted,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (isDir) "$name/" else name,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (isDir) FontWeight.Bold else FontWeight.Medium,
                                                fontSize = 13.sp,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${if (isDir) "DIR" else formatFileBytes(size)} • $mode",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                color = TextMuted,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        MiniActionChip("Rename", Icons.Rounded.DriveFileRenameOutline) {
                                            renameTarget = path to name
                                            renameValue = name
                                        }
                                        MiniActionChip("Chmod", Icons.Rounded.Security) {
                                            chmodTarget = path to name
                                            chmodValue = if (isDir) "755" else "644"
                                        }
                                        if (isArchive) {
                                            MiniActionChip("Extract", Icons.Rounded.Unarchive, AccentEmerald) {
                                                scope.launch {
                                                    val r = controller.chroot.extractArchive(path)
                                                    Toast.makeText(context, r.combined.ifBlank { "Selesai" }, Toast.LENGTH_SHORT).show()
                                                    loadDir(currentPath)
                                                }
                                            }
                                        } else {
                                            MiniActionChip("Zip", Icons.Rounded.FolderZip) {
                                                scope.launch {
                                                    val r = controller.chroot.createZip(path)
                                                    Toast.makeText(context, r.combined.ifBlank { "Terkompres" }, Toast.LENGTH_SHORT).show()
                                                    loadDir(currentPath)
                                                }
                                            }
                                        }
                                        if (!isDir) {
                                            MiniActionChip("Export", Icons.Rounded.Download, AccentCyan) {
                                                pendingExportPath = path
                                                exportPicker.launch(name)
                                            }
                                        }
                                        MiniActionChip("Hapus", Icons.Rounded.Delete, AccentRose) {
                                            deleteTarget = path
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // SFTP & SSH Key Hub
            val ip = state.metrics.primaryIp.ifBlank { "127.0.0.1" }
            val port = state.sshPort
            val sftpUrl = "sftp://root@$ip:$port/var/www/apps"
            val sftpCli = "sftp -P $port root@$ip"
            val scpCmd = "scp -P $port ./file.zip root@$ip:/var/www/apps/"

            InstallConsoleCard(console = state.installConsole, controller = controller)

            VpsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Koneksi SFTP / SCP", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                    IconButton(onClick = { loadSftpData() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = AccentCyan, modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    "Gunakan FileZilla, WinSCP, Termius, atau Solid Explorer (SFTP) untuk upload/download drag-and-drop ke VPS HP.",
                    fontSize = 12.sp,
                    color = TextMuted,
                )
                Spacer(Modifier.height(10.dp))
                CopyableRow("SFTP URL (FileZilla/WinSCP)", sftpUrl)
                Spacer(Modifier.height(6.dp))
                CopyableRow("SFTP CLI", sftpCli)
                Spacer(Modifier.height(6.dp))
                CopyableRow("SCP Upload", scpCmd)
                Spacer(Modifier.height(6.dp))
                CopyableRow("Password root SSH", controller.prefs.sshRootPassword)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { controller.startSsh() },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                    ) {
                        Text(if (state.rootfs.sshRunning) "Restart SSH" else "Start SSH/SFTP", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { controller.stopSsh() }) {
                        Text("Stop")
                    }
                }
            }

            VpsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Login dengan Password", fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 14.sp)
                        Text(
                            "Matikan jika hanya ingin login memakai SSH Key (lebih aman).",
                            fontSize = 11.sp,
                            color = TextMuted,
                        )
                    }
                    Switch(
                        checked = passAuthEnabled,
                        onCheckedChange = {
                            passAuthEnabled = it
                            controller.setSshPasswordAuthAndApply(it)
                        },
                    )
                }
            }

            VpsCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                    Text("SSH Keypair (Ed25519)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Buat kunci SSH di dalam chroot untuk clone Git privat atau koneksi ke VPS lain.",
                    fontSize = 12.sp,
                    color = TextMuted,
                )
                Spacer(Modifier.height(8.dp))
                if (pubKey.isNotBlank()) {
                    CopyableRow("Public Key (id_ed25519.pub)", pubKey)
                    Spacer(Modifier.height(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                val r = controller.chroot.generateSshKeypair(overwrite = false)
                                pubKey = controller.chroot.readSshPublicKey()
                                Toast.makeText(context, if (r.isSuccess) "Keypair siap" else r.combined, Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                    ) {
                        Text(if (pubKey.isBlank()) "Generate Ed25519" else "Cek Key", fontWeight = FontWeight.Bold)
                    }
                    if (pubKey.isNotBlank()) {
                        OutlinedButton(
                            onClick = { copyToClipboard(context, "Public Key", pubKey) },
                        ) {
                            Text("Salin Key")
                        }
                    }
                }
            }

            VpsCard {
                Text("authorized_keys (Login tanpa password)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text("Tempel public key laptop (~/.ssh/id_ed25519.pub), satu key per baris.", fontSize = 12.sp, color = TextMuted)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = authKeys,
                    onValueChange = { authKeys = it },
                    minLines = 4,
                    maxLines = 8,
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    placeholder = { Text("ssh-ed25519 AAAA... user@laptop", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val r = controller.chroot.saveAuthorizedKeys(authKeys)
                            controller.prefs.sshAuthorizedKey = authKeys
                            Toast.makeText(context, if (r.isSuccess) "authorized_keys tersimpan" else r.combined, Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
                ) {
                    Text("Simpan authorized_keys", fontWeight = FontWeight.Bold)
                }
            }

            VpsCard {
                Text("Sesi SSH Aktif (${sshSessions.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextPrimary)
                Spacer(Modifier.height(6.dp))
                if (sshSessions.isEmpty()) {
                    Text("Belum ada sesi login SSH aktif.", fontSize = 12.sp, color = TextMuted)
                } else {
                    sshSessions.forEach { line ->
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = AccentEmerald)
                    }
                }
            }
        }
    }

    // --- Dialogs ---
    editingPath?.let { path ->
        AlertDialog(
            onDismissRequest = { editingPath = null },
            title = { Text(path.substringAfterLast('/'), fontFamily = FontFamily.Monospace, fontSize = 14.sp) },
            text = {
                Column {
                    Text(path, fontSize = 10.sp, color = TextMuted, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editingContent,
                        onValueChange = { editingContent = it },
                        minLines = 10,
                        maxLines = 16,
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val r = controller.chroot.writeFileText(path, editingContent)
                        Toast.makeText(context, if (r.isSuccess) "File disimpan" else "Gagal: ${r.combined}", Toast.LENGTH_SHORT).show()
                        editingPath = null
                        loadDir(currentPath)
                    }
                }) { Text("Simpan") }
            },
            dismissButton = {
                TextButton(onClick = { editingPath = null }) { Text("Batal") }
            },
        )
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Buat File Baru") },
            text = {
                OutlinedTextField(
                    value = newFileName,
                    onValueChange = { newFileName = it },
                    singleLine = true,
                    label = { Text("Nama file (mis. .env / index.html)") },
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newFileName.trim()
                    if (name.isNotEmpty()) {
                        val full = if (currentPath == "/") "/$name" else "$currentPath/$name"
                        scope.launch {
                            controller.chroot.writeFileText(full, "")
                            showNewFileDialog = false
                            loadDir(currentPath)
                            editingPath = full
                            editingContent = ""
                        }
                    }
                }) { Text("Buat & Edit") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Batal") }
            },
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Buat Folder Baru") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    label = { Text("Nama folder") },
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newFolderName.trim()
                    if (name.isNotEmpty()) {
                        val full = if (currentPath == "/") "/$name" else "$currentPath/$name"
                        scope.launch {
                            controller.chroot.mkdir(full)
                            showNewFolderDialog = false
                            loadDir(currentPath)
                        }
                    }
                }) { Text("Buat") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Batal") }
            },
        )
    }

    renameTarget?.let { (oldPath, _) ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Ganti Nama") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true,
                    label = { Text("Nama baru") },
                )
            },
            confirmButton = {
                Button(onClick = {
                    val newName = renameValue.trim()
                    if (newName.isNotEmpty()) {
                        val parent = oldPath.substringBeforeLast('/').ifBlank { "/" }
                        val newPath = if (parent == "/") "/$newName" else "$parent/$newName"
                        scope.launch {
                            val r = controller.chroot.renamePath(oldPath, newPath)
                            Toast.makeText(context, if (r.isSuccess) "Berhasil diubah" else r.combined, Toast.LENGTH_SHORT).show()
                            renameTarget = null
                            loadDir(currentPath)
                        }
                    }
                }) { Text("Simpan") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Batal") }
            },
        )
    }

    chmodTarget?.let { (targetPath, name) ->
        AlertDialog(
            onDismissRequest = { chmodTarget = null },
            title = { Text("Chmod: $name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("644", "755", "600", "777").forEach { preset ->
                            FilterChip(
                                selected = chmodValue == preset,
                                onClick = { chmodValue = preset },
                                label = { Text(preset, fontFamily = FontFamily.Monospace) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = chmodValue,
                        onValueChange = { chmodValue = it },
                        singleLine = true,
                        label = { Text("Mode octal") },
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val r = controller.chroot.chmodPath(targetPath, chmodValue)
                        Toast.makeText(context, if (r.isSuccess) "Chmod $chmodValue diterapkan" else r.combined, Toast.LENGTH_SHORT).show()
                        chmodTarget = null
                        loadDir(currentPath)
                    }
                }) { Text("Terapkan") }
            },
            dismissButton = {
                TextButton(onClick = { chmodTarget = null }) { Text("Batal") }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Hapus Item?") },
            text = { Text("Yakin hapus permanen:\n$target", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val r = controller.chroot.deletePath(target)
                            Toast.makeText(context, if (r.isSuccess) "Dihapus" else r.combined, Toast.LENGTH_SHORT).show()
                            deleteTarget = null
                            loadDir(currentPath)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRose, contentColor = Color.White),
                ) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Batal") }
            },
        )
    }
}

@Composable
private fun MiniActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, BorderSlate, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(3.dp))
        Text(label, fontSize = 10.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}

private fun formatFileBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024f)
    bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024f * 1024f))
    else -> String.format("%.2f GB", bytes / (1024f * 1024f * 1024f))
}
