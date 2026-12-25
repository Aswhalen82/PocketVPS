package com.pocketvps.app.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.core.RootShell
import com.pocketvps.app.core.SystemMonitor
import com.pocketvps.app.core.TunnelManager
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.ConsoleKind
import com.pocketvps.app.model.ConsoleLine
import com.pocketvps.app.model.InstallConsoleState
import com.pocketvps.app.model.PackageStack
import com.pocketvps.app.model.ShellResult
import com.pocketvps.app.model.TerminalEntry
import com.pocketvps.app.model.TerminalMode
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.server.AdminHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

class VpsController private constructor(private val appContext: Context) {
    val prefs = VpsPrefs(appContext)
    val logs = LogStore()
    val monitor = SystemMonitor(appContext)
    val chroot = ChrootManager(appContext, prefs, logs)
    val deployer = com.pocketvps.app.core.AppDeployManager(appContext, chroot, logs)
    val toolbox = com.pocketvps.app.core.VpsToolboxManager(appContext, chroot, logs)
    val terminalSessions = com.pocketvps.app.core.TerminalSessionManager()
    val tunnel = TunnelManager(chroot, prefs, logs)
    val httpServer = AdminHttpServer(appContext, prefs, logs, this)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entryIdGen = AtomicLong(1L)
    private val consoleLock = Any()
    private val consoleBuffer = ArrayDeque<ConsoleLine>(MAX_CONSOLE_LINES)
    private val consoleIdGen = AtomicLong(1L)

    private val _state = MutableStateFlow(
        VpsState(
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
            bindAllInterfaces = prefs.bindAllInterfaces,
            autoStartBoot = prefs.autoStartBoot,
            autoMountOnStart = prefs.autoMountOnStart,
            autoStartSshOnStart = prefs.autoStartSshOnStart,
            bindSdcard = prefs.bindSdcard,
            wakeLockEnabled = prefs.wakeLockEnabled,
            wifiLockEnabled = prefs.wifiLockEnabled,
            thermalLimitC = prefs.thermalLimitC,
        ),
    )
    val state: StateFlow<VpsState> = _state.asStateFlow()

    private val _terminalEntries = MutableStateFlow<List<TerminalEntry>>(emptyList())
    val terminalEntries: StateFlow<List<TerminalEntry>> = _terminalEntries.asStateFlow()

    init {
        scope.launch {
            tunnel.state.collect { tState ->
                _state.value = _state.value.copy(tunnel = tState)
            }
        }
        refreshAllAsync()
    }

    fun startServerService() {
        val intent = Intent(appContext, VpsForegroundService::class.java).apply {
            action = VpsForegroundService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(intent)
        } else {
            appContext.startService(intent)
        }
    }

    fun stopServerService() {
        val intent = Intent(appContext, VpsForegroundService::class.java).apply {
            action = VpsForegroundService.ACTION_STOP
        }
        appContext.startService(intent)
    }

    fun updateServiceRunning(serviceRunning: Boolean, webRunning: Boolean) {
        _state.value = _state.value.copy(
            serviceRunning = serviceRunning,
            webServerRunning = webRunning,
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
        )
    }

    fun syncPrefsToState() {
        _state.value = _state.value.copy(
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
            bindAllInterfaces = prefs.bindAllInterfaces,
            autoStartBoot = prefs.autoStartBoot,
            autoMountOnStart = prefs.autoMountOnStart,
            autoStartSshOnStart = prefs.autoStartSshOnStart,
            bindSdcard = prefs.bindSdcard,
            wakeLockEnabled = prefs.wakeLockEnabled,
            wifiLockEnabled = prefs.wifiLockEnabled,
            thermalLimitC = prefs.thermalLimitC,
        )
    }

    fun sampleMetricsOnly() {
        val m = monitor.sample(prefs.thermalLimitC)
        _state.value = _state.value.copy(metrics = m)
    }

    fun refreshAllAsync() {
        scope.launch {
            refreshAll()
        }
    }

    suspend fun refreshAll() {
        val metrics = monitor.sample(prefs.thermalLimitC)
        val rootStatus = if (!_state.value.root.checked || !_state.value.root.available) {
            RootShell.detectRoot()
        } else {
            _state.value.root
        }
        val rootfsInfo = if (rootStatus.available) {
            chroot.inspectStatus(rootStatus.busyboxPath)
        } else {
            _state.value.rootfs.copy(arch = chroot.detectAlpineArch())
        }
        val apps = if (rootStatus.available && rootfsInfo.installed) {
            runCatching { deployer.listApps() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        if (rootStatus.available) {
            tunnel.refreshExtraAgents()
        }
        _state.value = _state.value.copy(
            root = rootStatus,
            rootfs = rootfsInfo,
            metrics = metrics,
            deployedApps = apps,
            webServerRunning = httpServer.isRunning,
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
        )
    }

    fun recheckRoot() {
        scope.launch {
            beginConsole("Cek Akses Root")
            setBusy(true, "Memeriksa akses root...")
            val root = RootShell.detectRoot()
            _state.value = _state.value.copy(root = root)
            if (root.available) {
                appendConsole("OK: Root terdeteksi (${root.manager}) di ${root.suPath}")
                appendConsole("Info: ${root.details}")
                logs.ok("Root", "Root terdeteksi (${root.manager}) di ${root.suPath}")
                endConsole(0)
            } else {
                appendConsole("ERROR: ${root.details}")
                logs.warn("Root", root.details)
                endConsole(1)
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installDistro(distroId: String) {
        if (_state.value.busy) return
        val preset = ChrootManager.DISTRO_PRESETS.find { it.id == distroId }
        val title = preset?.name ?: distroId
        scope.launch {
            beginConsole("Install $title + OpenSSH")
            setBusy(true, "Menyiapkan $title...")
            val root = ensureRoot() ?: run {
                appendConsole("ERROR: Akses root tidak tersedia.")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val res = chroot.installDistro(
                distroId = distroId,
                busyboxPath = root.busyboxPath,
                onProgress = { p, msg ->
                    _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
                },
                onLine = { line -> appendConsole(line) },
            )
            var finalCode = res.exitCode
            if (res.isSuccess) {
                setBusy(true, "Menjalankan bootstrap OpenSSH & tools dasar...")
                val bootRes = chroot.bootstrapSshAndTools { line ->
                    appendConsole(line)
                    logs.info("Bootstrap", line)
                }
                finalCode = bootRes.exitCode
            }
            endConsole(finalCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installAlpineLatest() = installDistro("alpine")

    fun deployAppFromGit(
        name: String,
        repoUrl: String,
        branch: String,
        type: com.pocketvps.app.model.AppType,
        port: Int,
        installCmd: String = "",
        startCmd: String = "",
    ) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Deploy Git: $name")
            setBusy(true, "Meng-clone & menjalankan $name...")
            val code = if (ensureRoot() != null) {
                deployer.deployFromGit(
                    name = name,
                    repoUrl = repoUrl,
                    branch = branch,
                    type = type,
                    port = port,
                    installCmd = installCmd,
                    startCmd = startCmd,
                    onLine = { appendConsole(it) },
                ).exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun deployAppFromFile(
        name: String,
        uri: Uri,
        fileName: String,
        type: com.pocketvps.app.model.AppType,
        port: Int,
        startCmd: String = "",
    ) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Deploy File: $name")
            setBusy(true, "Mengekstrak & menjalankan $name...")
            val code = if (ensureRoot() != null) {
                deployer.deployFromLocalFile(
                    name = name,
                    uri = uri,
                    fileName = fileName,
                    type = type,
                    port = port,
                    startCmd = startCmd,
                    onLine = { appendConsole(it) },
                ).exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun createWaBotTemplate(name: String) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Template Bot WA (Baileys)")
            setBusy(true, "Membuat starter Bot WA...")
            val code = if (ensureRoot() != null) {
                deployer.createWaBotTemplate(name) { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun startDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        scope.launch {
            beginConsole("Start App: ${app.name}")
            setBusy(true, "Menyalakan ${app.name}...")
            val code = if (ensureRoot() != null) deployer.startApp(app) { appendConsole(it) }.exitCode else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun stopDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        scope.launch {
            beginConsole("Stop App: ${app.name}")
            setBusy(true, "Menghentikan ${app.name}...")
            val code = if (ensureRoot() != null) deployer.stopApp(app) { appendConsole(it) }.exitCode else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun pullAndRestartDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Git Pull & Restart: ${app.name}")
            setBusy(true, "Memperbarui ${app.name}...")
            val code = if (ensureRoot() != null) deployer.pullAndRestart(app) { appendConsole(it) }.exitCode else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun showDeployedAppLogs(app: com.pocketvps.app.model.DeployedApp) {
        scope.launch {
            beginConsole("Log App: ${app.name}")
            val text = deployer.readAppLogs(app)
            text.lineSequence().forEach { appendConsole(it) }
            endConsole(0)
        }
    }

    fun deleteDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        scope.launch {
            beginConsole("Hapus App: ${app.name}")
            setBusy(true, "Menghapus ${app.name}...")
            val code = if (ensureRoot() != null) deployer.deleteApp(app) { appendConsole(it) }.exitCode else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installCustomRootfsUrl(url: String) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Install Custom Rootfs (URL)")
            setBusy(true, "Mengunduh rootfs custom...")
            val root = ensureRoot() ?: run {
                appendConsole("ERROR: Akses root tidak tersedia.")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val res = chroot.installFromCustomUrl(
                urlStr = url,
                busyboxPath = root.busyboxPath,
                onProgress = { p, msg ->
                    _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
                },
                onLine = { line -> appendConsole(line) },
            )
            endConsole(res.exitCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun importLocalRootfs(uri: Uri) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Impor Rootfs Lokal")
            setBusy(true, "Mengimpor rootfs lokal...")
            val root = ensureRoot() ?: run {
                appendConsole("ERROR: Akses root tidak tersedia.")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val res = chroot.importLocalTarball(
                uri = uri,
                busyboxPath = root.busyboxPath,
                onProgress = { p, msg ->
                    _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
                },
                onLine = { line -> appendConsole(line) },
            )
            endConsole(res.exitCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun mountChroot() {
        scope.launch {
            beginConsole("Mount Linux Chroot")
            setBusy(true, "Mounting Linux chroot...")
            val code = if (ensureRoot() != null) {
                val res = chroot.mount { appendConsole(it) }
                if (res.isSuccess) {
                    chroot.runCustomStartupScript()
                }
                res.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun unmountChroot() {
        scope.launch {
            beginConsole("Unmount Linux Chroot")
            setBusy(true, "Unmounting Linux chroot...")
            tunnel.stopTunnel()
            val res = chroot.unmount { appendConsole(it) }
            endConsole(res.exitCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun bootstrapSsh() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Bootstrap OpenSSH, SFTP & Tools")
            setBusy(true, "Memasang OpenSSH, SFTP & tools...")
            val code = if (ensureRoot() != null) {
                chroot.bootstrapSshAndTools { line ->
                    appendConsole(line)
                    logs.info("Bootstrap", line)
                }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun startSsh() {
        scope.launch {
            beginConsole("Start OpenSSH Server")
            setBusy(true, "Menyalakan OpenSSH server...")
            val code = if (ensureRoot() != null) {
                chroot.startSshd { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun stopSsh() {
        scope.launch {
            beginConsole("Stop OpenSSH Server")
            setBusy(true, "Menghentikan OpenSSH server...")
            val code = if (ensureRoot() != null) {
                chroot.stopSshd { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun deleteRootfs() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Hapus Rootfs Linux")
            setBusy(true, "Menghapus rootfs Linux...")
            tunnel.stopTunnel()
            val code = if (ensureRoot() != null) {
                val res = chroot.deleteRootfs()
                appendConsole(res.combined.ifBlank { "Rootfs dihapus." })
                res.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installStackAsync(stack: PackageStack) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Install ${stack.title}")
            setBusy(true, "Memasang ${stack.title}...")
            val code = if (ensureRoot() != null) {
                chroot.installPackageStack(stack) { line ->
                    appendConsole(line)
                    logs.info("APK", line)
                }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installCloudflaredAsync() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Install cloudflared")
            setBusy(true, "Memasang cloudflared...")
            val code = if (ensureRoot() != null) {
                tunnel.installCloudflared { line ->
                    appendConsole(line)
                    logs.info("Tunnel", line)
                }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun backupVpsAsync() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Backup VPS ke /sdcard/PocketVPS-Backup")
            setBusy(true, "Membuat arsip backup...")
            val code = if (ensureRoot() != null) {
                toolbox.createBackupToSdcard { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            setBusy(false, "")
        }
    }

    fun restoreVpsAsync(uri: Uri) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Restore Backup VPS")
            setBusy(true, "Mengekstrak backup...")
            val code = if (ensureRoot() != null) {
                toolbox.restoreBackupFromUri(uri) { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: Akses root tidak tersedia.")
                1
            }
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun setTimezoneAsync(tz: String) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Atur Timezone: $tz")
            setBusy(true, "Mengatur timezone...")
            val code = if (ensureRoot() != null) {
                toolbox.setTimezone(tz) { appendConsole(it) }.exitCode
            } else 1
            endConsole(code)
            setBusy(false, "")
        }
    }

    fun cleanCachesAsync() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Bersihkan Cache Sistem")
            setBusy(true, "Membersihkan cache...")
            val code = if (ensureRoot() != null) {
                toolbox.cleanCaches { appendConsole(it) }.exitCode
            } else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun runNetworkDiagAsync() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Diagnostik Jaringan")
            setBusy(true, "Menjalankan DNS / ping / WAN IP...")
            val code = if (ensureRoot() != null) {
                toolbox.runNetworkDiagnostic { appendConsole(it) }.exitCode
            } else 1
            endConsole(code)
            setBusy(false, "")
        }
    }

    fun setSshPasswordAuthAndApply(enabled: Boolean) {
        prefs.sshPasswordAuthEnabled = enabled
        scope.launch {
            beginConsole("Update Kebijakan SSH")
            setBusy(true, "Menerapkan konfigurasi sshd...")
            val code = if (ensureRoot() != null) {
                val cfg = chroot.configureSsh()
                appendConsole(cfg.combined.ifBlank { if (cfg.isSuccess) "OK: sshd_config diperbarui" else "ERROR" })
                if (cfg.isSuccess && _state.value.rootfs.sshRunning) {
                    chroot.stopSshd { appendConsole(it) }
                    chroot.startSshd { appendConsole(it) }.exitCode
                } else cfg.exitCode
            } else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun clearInstallConsole() {
        synchronized(consoleLock) {
            consoleBuffer.clear()
            _state.value = _state.value.copy(installConsole = InstallConsoleState())
        }
    }

    fun formatInstallConsoleText(): String {
        return _state.value.installConsole.lines.joinToString("\n") { it.text }
    }

    private fun beginConsole(title: String) {
        synchronized(consoleLock) {
            consoleBuffer.clear()
            val header = ConsoleLine(
                id = consoleIdGen.getAndIncrement(),
                text = "==> Memulai: $title",
                kind = ConsoleKind.STEP,
            )
            consoleBuffer.addLast(header)
            _state.value = _state.value.copy(
                installConsole = InstallConsoleState(
                    title = title,
                    running = true,
                    exitCode = null,
                    lines = consoleBuffer.toList(),
                ),
            )
        }
    }

    private fun appendConsole(rawLine: String) {
        val text = rawLine.trimEnd()
        if (text.isEmpty()) return
        val kind = classifyConsoleLine(text)
        synchronized(consoleLock) {
            if (consoleBuffer.size >= MAX_CONSOLE_LINES) {
                consoleBuffer.removeFirst()
            }
            consoleBuffer.addLast(
                ConsoleLine(
                    id = consoleIdGen.getAndIncrement(),
                    text = text,
                    kind = kind,
                ),
            )
            val current = _state.value.installConsole
            _state.value = _state.value.copy(
                installConsole = current.copy(lines = consoleBuffer.toList()),
            )
        }
    }

    private fun endConsole(exitCode: Int) {
        appendConsole(
            if (exitCode == 0) "OK: Selesai dengan status sukses (exit 0)."
            else "ERROR: Proses berhenti dengan error (exit $exitCode).",
        )
        synchronized(consoleLock) {
            val current = _state.value.installConsole
            _state.value = _state.value.copy(
                installConsole = current.copy(
                    running = false,
                    exitCode = exitCode,
                    lines = consoleBuffer.toList(),
                ),
            )
        }
    }

    suspend fun executeCommandDirect(mode: TerminalMode, command: String): ShellResult {
        return when (mode) {
            TerminalMode.CHROOT -> chroot.execInChroot(command, timeoutSec = 180)
            TerminalMode.ANDROID_ROOT -> RootShell.exec(command, timeoutSec = 120)
        }
    }

    fun runTerminalCommand(mode: TerminalMode, command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val id = entryIdGen.getAndIncrement()
        val placeholder = TerminalEntry(
            id = id,
            mode = mode,
            command = trimmed,
            output = "Menjalankan...",
            exitCode = 0,
        )
        _terminalEntries.value = (_terminalEntries.value + placeholder).takeLast(100)
        scope.launch {
            val res = executeCommandDirect(mode, trimmed)
            val updated = _terminalEntries.value.map { entry ->
                if (entry.id == id) {
                    entry.copy(
                        output = res.combined.ifBlank { "(selesai tanpa output)" },
                        exitCode = res.exitCode,
                    )
                } else {
                    entry
                }
            }
            _terminalEntries.value = updated
        }
    }

    fun clearTerminal() {
        _terminalEntries.value = emptyList()
    }

    private suspend fun ensureRoot() = _state.value.root.takeIf { it.available } ?: RootShell.detectRoot().also {
        _state.value = _state.value.copy(root = it)
        if (!it.available) {
            logs.error("Root", it.details)
        }
    }.takeIf { it.available }

    private fun setBusy(busy: Boolean, msg: String) {
        _state.value = _state.value.copy(
            busy = busy,
            busyMessage = msg,
            downloadProgress = if (!busy) 0f else _state.value.downloadProgress,
        )
    }

    companion object {
        private const val MAX_CONSOLE_LINES = 400

        @Volatile
        private var instance: VpsController? = null

        fun get(context: Context): VpsController {
            return instance ?: synchronized(this) {
                instance ?: VpsController(context.applicationContext).also { instance = it }
            }
        }

        fun classifyConsoleLine(line: String): ConsoleKind {
            return when {
                line.startsWith("==>") -> ConsoleKind.STEP
                line.startsWith("OK:") -> ConsoleKind.OK
                line.startsWith("ERROR:") -> ConsoleKind.ERR
                line.startsWith("WARN:") -> ConsoleKind.WARN
                line.contains("berhasil", ignoreCase = true) -> ConsoleKind.OK
                line.contains("ERROR:", ignoreCase = true) ||
                    line.contains("unable to select packages", ignoreCase = true) ||
                    line.contains("permission denied", ignoreCase = true) ||
                    line.contains("no space left", ignoreCase = true) ||
                    line.contains("temporary error", ignoreCase = true) ||
                    line.contains("timeout", ignoreCase = true) ||
                    line.contains("gagal", ignoreCase = true) -> ConsoleKind.ERR
                line.contains("warning", ignoreCase = true) -> ConsoleKind.WARN
                else -> ConsoleKind.OUT
            }
        }
    }
}
