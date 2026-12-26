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
    val logs = LogStore(
        logFile = java.io.File(appContext.filesDir, "logs/pocketvps.log"),
        memoryOnly = prefs.logsInMemoryOnly,
    )
    val monitor = SystemMonitor(appContext)
    val chroot = ChrootManager(appContext, prefs, logs)
    val ociPuller = com.pocketvps.app.core.OciImagePuller(appContext, chroot, logs)
    val deployer = com.pocketvps.app.core.AppDeployManager(appContext, chroot, logs)
    val supervisor = com.pocketvps.app.core.ProcessSupervisor(deployer, logs)
    val toolbox = com.pocketvps.app.core.VpsToolboxManager(appContext, chroot, logs)
    val terminalSessions = com.pocketvps.app.core.TerminalSessionManager(
        prootProvider = { chroot.proot },
        isProotModeProvider = { chroot.useProotMode },
        rootfsDirProvider = { chroot.activeRootRootfsDir },
    )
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
            runtimeMode = prefs.runtimeMode,
            activeRuntime = if (prefs.runtimeMode == com.pocketvps.app.model.RuntimeMode.NON_ROOT_PROOT) "proot" else "root",
            prootAvailable = chroot.proot.isAvailable(),
            prootDetails = chroot.proot.describeAvailability(),
            activeContainerId = prefs.activeContainerId,
            bindAllInterfaces = prefs.bindAllInterfaces,
            autoStartBoot = prefs.autoStartBoot,
            autoMountOnStart = prefs.autoMountOnStart,
            autoStartSshOnStart = prefs.autoStartSshOnStart,
            bindSdcard = prefs.bindSdcard,
            wakeLockEnabled = prefs.wakeLockEnabled,
            wifiLockEnabled = prefs.wifiLockEnabled,
            thermalLimitC = prefs.thermalLimitC,
            logsInMemoryOnly = prefs.logsInMemoryOnly,
            backupSchedule = prefs.backupSchedule,
            backupRetention = prefs.backupRetention,
            lastBackupAtMs = prefs.lastBackupAtMs,
            batteryGuardEnabled = prefs.batteryGuardEnabled,
            batteryGuardMinPct = prefs.batteryGuardMinPct,
            batteryGuardMaxTempC = prefs.batteryGuardMaxTempC,
            batteryGuardAction = prefs.batteryGuardAction,
        ),
    )
    val state: StateFlow<VpsState> = _state.asStateFlow()

    private val _terminalEntries = MutableStateFlow<List<TerminalEntry>>(emptyList())
    val terminalEntries: StateFlow<List<TerminalEntry>> = _terminalEntries.asStateFlow()

    init {
        chroot.activeContainerId = prefs.activeContainerId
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
        logs.setMemoryOnlyMode(prefs.logsInMemoryOnly)
        _state.value = _state.value.copy(
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
            runtimeMode = prefs.runtimeMode,
            bindAllInterfaces = prefs.bindAllInterfaces,
            autoStartBoot = prefs.autoStartBoot,
            autoMountOnStart = prefs.autoMountOnStart,
            autoStartSshOnStart = prefs.autoStartSshOnStart,
            bindSdcard = prefs.bindSdcard,
            wakeLockEnabled = prefs.wakeLockEnabled,
            wifiLockEnabled = prefs.wifiLockEnabled,
            thermalLimitC = prefs.thermalLimitC,
            logsInMemoryOnly = prefs.logsInMemoryOnly,
            backupSchedule = prefs.backupSchedule,
            backupRetention = prefs.backupRetention,
            lastBackupAtMs = prefs.lastBackupAtMs,
            batteryGuardEnabled = prefs.batteryGuardEnabled,
            batteryGuardMinPct = prefs.batteryGuardMinPct,
            batteryGuardMaxTempC = prefs.batteryGuardMaxTempC,
            batteryGuardAction = prefs.batteryGuardAction,
        )
    }

    fun setRuntimeMode(mode: com.pocketvps.app.model.RuntimeMode) {
        prefs.runtimeMode = mode
        val prootOk = chroot.proot.isAvailable()
        val effective = com.pocketvps.app.core.ProotRuntime.resolveEffectiveRuntime(
            requestedMode = mode,
            rootAvailable = _state.value.root.available,
            prootAvailable = prootOk,
        )
        chroot.useProotMode = (effective == "proot")
        logs.info("Runtime", "Mode runtime diubah ke ${mode.label} (aktif: ${effective.uppercase()})")
        _state.value = _state.value.copy(
            runtimeMode = mode,
            activeRuntime = effective,
            prootAvailable = prootOk,
            prootDetails = chroot.proot.describeAvailability(),
        )
        refreshAllAsync()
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
        val rootStatus = if (!_state.value.root.checked || (!_state.value.root.available && prefs.runtimeMode != com.pocketvps.app.model.RuntimeMode.NON_ROOT_PROOT)) {
            RootShell.detectRoot()
        } else {
            _state.value.root
        }
        val prootOk = chroot.proot.isAvailable()
        val prootDesc = chroot.proot.describeAvailability()
        val effective = com.pocketvps.app.core.ProotRuntime.resolveEffectiveRuntime(
            requestedMode = prefs.runtimeMode,
            rootAvailable = rootStatus.available,
            prootAvailable = prootOk,
        )
        val isProot = effective == "proot"
        chroot.useProotMode = isProot

        val runtimeReady = if (isProot) prootOk else rootStatus.available
        val rootfsInfo = if (runtimeReady) {
            chroot.inspectStatus(rootStatus.busyboxPath)
        } else {
            _state.value.rootfs.copy(
                installed = false,
                mounted = false,
                arch = chroot.detectAlpineArch(),
                path = chroot.activeRootfsDir,
            )
        }
        val apps = if (runtimeReady && rootfsInfo.installed) {
            runCatching { deployer.listApps() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        if (runtimeReady) {
            tunnel.refreshExtraAgents()
        }
        val effSshPort = com.pocketvps.app.core.ProotRuntime.effectiveSshPortForMode(prefs.sshPort, isProot)
        val activeId = chroot.activeContainerId
        val reg = ChrootManager.parseContainersJson(prefs.containersJson, effective).map { c ->
            if (c.id == activeId) {
                c.copy(
                    runtime = effective,
                    distro = rootfsInfo.distro,
                    path = rootfsInfo.path,
                    sizeMb = rootfsInfo.sizeMb,
                    active = true,
                )
            } else {
                c.copy(active = false)
            }
        }
        prefs.containersJson = ChrootManager.serializeContainersJson(reg)
        val activeName = reg.find { it.id == activeId }?.name ?: "Default"
        val decoratedApps = supervisor.decorateApps(apps)
        val shizukuStatus = com.pocketvps.app.core.ShizukuHelper.checkStatus(appContext)
        _state.value = _state.value.copy(
            root = rootStatus,
            runtimeMode = prefs.runtimeMode,
            activeRuntime = effective,
            prootAvailable = prootOk,
            prootDetails = prootDesc,
            activeContainerId = activeId,
            activeContainerName = activeName,
            containers = reg,
            rootfs = rootfsInfo,
            metrics = metrics,
            deployedApps = decoratedApps,
            webServerRunning = httpServer.isRunning,
            webPort = prefs.webPort,
            sshPort = effSshPort,
            logsInMemoryOnly = prefs.logsInMemoryOnly,
            backupSchedule = prefs.backupSchedule,
            backupRetention = prefs.backupRetention,
            lastBackupAtMs = prefs.lastBackupAtMs,
            shizukuStatus = shizukuStatus,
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
            if (!ensureRuntimeReady()) {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val busybox = if (chroot.useProotMode) "" else _state.value.root.busyboxPath
            val res = chroot.installDistro(
                distroId = distroId,
                busyboxPath = busybox,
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
            val code = if (ensureRuntimeReady()) {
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
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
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
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                deployer.createWaBotTemplate(name) { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                deployer.updateAppConfig(app.slug, manuallyStopped = false)
                supervisor.markStarted(app.slug)
                deployer.startApp(app) { appendConsole(it) }.exitCode
            } else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun stopDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        scope.launch {
            beginConsole("Stop App: ${app.name}")
            setBusy(true, "Menghentikan ${app.name}...")
            val code = if (ensureRuntimeReady()) {
                supervisor.markManualStop(app.slug)
                deployer.updateAppConfig(app.slug, manuallyStopped = true)
                deployer.stopApp(app) { appendConsole(it) }.exitCode
            } else 1
            endConsole(code)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun setAppAutoRestart(app: com.pocketvps.app.model.DeployedApp, enabled: Boolean) {
        scope.launch {
            if (ensureRuntimeReady()) {
                deployer.updateAppConfig(app.slug, autoRestart = enabled)
                logs.info("Supervisor", "Auto-restart ${app.name}: ${if (enabled) "ON" else "OFF"}")
                refreshAll()
            }
        }
    }

    fun setAppStartOrder(app: com.pocketvps.app.model.DeployedApp, order: Int) {
        scope.launch {
            if (ensureRuntimeReady()) {
                val clamped = order.coerceIn(1, 99)
                deployer.updateAppConfig(app.slug, startOrder = clamped)
                logs.info("Supervisor", "Urutan start ${app.name}: #$clamped")
                refreshAll()
            }
        }
    }

    fun pullAndRestartDeployedApp(app: com.pocketvps.app.model.DeployedApp) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Git Pull & Restart: ${app.name}")
            setBusy(true, "Memperbarui ${app.name}...")
            val code = if (ensureRuntimeReady()) deployer.pullAndRestart(app) { appendConsole(it) }.exitCode else 1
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
            val code = if (ensureRuntimeReady()) deployer.deleteApp(app) { appendConsole(it) }.exitCode else 1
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
            if (!ensureRuntimeReady()) {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val busybox = if (chroot.useProotMode) "" else _state.value.root.busyboxPath
            val res = chroot.installFromCustomUrl(
                urlStr = url,
                busyboxPath = busybox,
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
            if (!ensureRuntimeReady()) {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            val busybox = if (chroot.useProotMode) "" else _state.value.root.busyboxPath
            val res = chroot.importLocalTarball(
                uri = uri,
                busyboxPath = busybox,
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
            val code = if (ensureRuntimeReady()) {
                val res = chroot.mount { appendConsole(it) }
                if (res.isSuccess) {
                    chroot.runCustomStartupScript()
                }
                res.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                chroot.bootstrapSshAndTools { line ->
                    appendConsole(line)
                    logs.info("Bootstrap", line)
                }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                chroot.startSshd { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                chroot.stopSshd { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                val res = chroot.deleteRootfs()
                appendConsole(res.combined.ifBlank { "Rootfs dihapus." })
                res.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                chroot.installPackageStack(stack) { line ->
                    appendConsole(line)
                    logs.info("APK", line)
                }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
                tunnel.installCloudflared { line ->
                    appendConsole(line)
                    logs.info("Tunnel", line)
                }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val destLabel = toolbox.getPreferredBackupDir().absolutePath
            beginConsole("Backup VPS ke $destLabel")
            setBusy(true, "Membuat arsip backup...")
            val code = if (ensureRuntimeReady()) {
                val res = toolbox.createBackupToSdcard(
                    containerId = chroot.activeContainerId,
                    maxKeep = prefs.backupRetention,
                    onLine = { appendConsole(it) },
                )
                if (res.isSuccess) {
                    prefs.lastBackupAtMs = System.currentTimeMillis()
                    syncPrefsToState()
                }
                res.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
                1
            }
            endConsole(code)
            setBusy(false, "")
        }
    }

    suspend fun runScheduledBackupIfDue() {
        if (_state.value.busy) return
        val now = System.currentTimeMillis()
        if (!com.pocketvps.app.core.VpsToolboxManager.isBackupDue(prefs.backupSchedule, prefs.lastBackupAtMs, now)) return
        logs.info("Backup", "Menjalankan auto-backup terjadwal (${prefs.backupSchedule})...")
        val res = toolbox.createBackupToSdcard(
            containerId = chroot.activeContainerId,
            maxKeep = prefs.backupRetention,
        )
        if (res.isSuccess) {
            prefs.lastBackupAtMs = now
            syncPrefsToState()
            logs.ok("Backup", "Auto-backup terjadwal selesai")
        } else {
            logs.warn("Backup", "Auto-backup gagal: ${res.combined.take(120)}")
        }
    }

    fun setBackupSchedule(schedule: String) {
        prefs.backupSchedule = schedule
        syncPrefsToState()
        logs.info("Backup", "Jadwal auto-backup: $schedule")
    }

    fun setBackupRetention(maxKeep: Int) {
        prefs.backupRetention = maxKeep.coerceIn(1, 20)
        syncPrefsToState()
    }

    fun setLogsInMemoryOnly(enabled: Boolean) {
        prefs.logsInMemoryOnly = enabled
        logs.setMemoryOnlyMode(enabled)
        syncPrefsToState()
        logs.info("Logs", if (enabled) "Mode log hanya di RAM aktif (hemat flash)" else "Mode log disk batch aktif")
    }

    fun createContainer(name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || _state.value.busy) return
        val baseId = com.pocketvps.app.core.ProotRuntime.sanitizeContainerId(cleanName)
        val eff = _state.value.activeRuntime
        val existing = ChrootManager.parseContainersJson(prefs.containersJson, eff)
        var finalId = baseId
        var idx = 2
        while (existing.any { it.id == finalId }) {
            finalId = "${baseId.take(20)}-$idx"
            idx++
        }
        val path = if (eff == "proot") {
            com.pocketvps.app.core.ProotRuntime.resolveProotRootfsDir(appContext.filesDir, finalId).absolutePath
        } else {
            ChrootManager.resolveRootRootfsDir(finalId)
        }
        val updated = existing + com.pocketvps.app.model.ContainerInfo(
            id = finalId,
            name = cleanName,
            runtime = eff,
            distro = "Belum terpasang",
            path = path,
            sizeMb = 0L,
        )
        prefs.containersJson = ChrootManager.serializeContainersJson(updated)
        prefs.activeContainerId = finalId
        chroot.activeContainerId = finalId
        chroot.proot.isStarted = false
        logs.ok("Container", "Container '$cleanName' ($finalId) dibuat & diaktifkan")
        refreshAllAsync()
    }

    fun selectContainer(id: String) {
        if (_state.value.busy) return
        val cleanId = com.pocketvps.app.core.ProotRuntime.sanitizeContainerId(id)
        if (cleanId == chroot.activeContainerId) return
        prefs.activeContainerId = cleanId
        chroot.activeContainerId = cleanId
        chroot.proot.isStarted = false
        logs.info("Container", "Beralih ke container '$cleanId'")
        refreshAllAsync()
    }

    fun renameContainer(id: String, newName: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        val cleanId = com.pocketvps.app.core.ProotRuntime.sanitizeContainerId(id)
        val updated = ChrootManager.parseContainersJson(prefs.containersJson, _state.value.activeRuntime).map { c ->
            if (c.id == cleanId) c.copy(name = cleanName) else c
        }
        prefs.containersJson = ChrootManager.serializeContainersJson(updated)
        refreshAllAsync()
    }

    fun resetContainer(id: String) {
        if (_state.value.busy) return
        val cleanId = com.pocketvps.app.core.ProotRuntime.sanitizeContainerId(id)
        scope.launch {
            beginConsole("Reset Container: $cleanId")
            setBusy(true, "Mereset container $cleanId...")
            val list = ChrootManager.parseContainersJson(prefs.containersJson, _state.value.activeRuntime)
            val rt = list.find { it.id == cleanId }?.runtime ?: _state.value.activeRuntime
            val res = chroot.deleteContainerStorage(cleanId, rt)
            appendConsole(res.combined.ifBlank { "OK: Container direset." })
            endConsole(res.exitCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun deleteContainer(id: String) {
        if (_state.value.busy) return
        val cleanId = com.pocketvps.app.core.ProotRuntime.sanitizeContainerId(id)
        if (cleanId == "default") {
            resetContainer("default")
            return
        }
        scope.launch {
            beginConsole("Hapus Container: $cleanId")
            setBusy(true, "Menghapus container $cleanId...")
            val list = ChrootManager.parseContainersJson(prefs.containersJson, _state.value.activeRuntime)
            val rt = list.find { it.id == cleanId }?.runtime ?: _state.value.activeRuntime
            val res = chroot.deleteContainerStorage(cleanId, rt)
            if (res.isSuccess) {
                val remaining = list.filterNot { it.id == cleanId }
                prefs.containersJson = ChrootManager.serializeContainersJson(remaining)
                if (chroot.activeContainerId == cleanId) {
                    prefs.activeContainerId = "default"
                    chroot.activeContainerId = "default"
                    chroot.proot.isStarted = false
                }
                appendConsole("OK: Container '$cleanId' dihapus.")
            } else {
                appendConsole("ERROR: ${res.combined}")
            }
            endConsole(res.exitCode)
            refreshAll()
            setBusy(false, "")
        }
    }

    fun refreshShizukuStatus() {
        val status = com.pocketvps.app.core.ShizukuHelper.checkStatus(appContext)
        _state.value = _state.value.copy(shizukuStatus = status)
    }

    fun applyShizukuPhantomFix() {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Fix Phantom Process Killer (Shizuku)")
            setBusy(true, "Menerapkan fix via Shizuku...")
            val res = com.pocketvps.app.core.ShizukuHelper.applyPhantomProcessFix { line ->
                appendConsole(line)
                logs.info("Shizuku", line)
            }
            endConsole(res.exitCode)
            refreshShizukuStatus()
            setBusy(false, "")
        }
    }

    fun setBatteryGuardStatus(active: Boolean, reason: String) {
        _state.value = _state.value.copy(
            batteryGuardActive = active,
            batteryGuardReason = reason,
        )
    }

    suspend fun pauseRunningAppsForGuard() {
        val apps = runCatching { deployer.listApps() }.getOrDefault(emptyList())
        apps.filter { it.running }.forEach { app ->
            logs.warn("BatteryGuard", "Menjeda ${app.name} demi hemat daya/suhu...")
            deployer.stopApp(app)
        }
        refreshAll()
    }

    fun pullOciImage(rawRef: String, createNewContainer: Boolean = true) {
        if (_state.value.busy) return
        val trimmed = rawRef.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            val parsed = com.pocketvps.app.core.OciImagePuller.parseImageRef(trimmed)
            beginConsole("Pull OCI Image: ${parsed.repository}:${parsed.tag}")
            setBusy(true, "Menarik image ${parsed.repository}:${parsed.tag}...")
            if (!ensureRuntimeReady()) {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
                endConsole(1)
                return@launch setBusy(false, "")
            }
            if (createNewContainer) {
                val eff = _state.value.activeRuntime
                val existing = ChrootManager.parseContainersJson(prefs.containersJson, eff)
                var finalId = parsed.slug
                var idx = 2
                while (existing.any { it.id == finalId }) {
                    finalId = "${parsed.slug.take(20)}-$idx"
                    idx++
                }
                val path = if (eff == "proot") {
                    com.pocketvps.app.core.ProotRuntime.resolveProotRootfsDir(appContext.filesDir, finalId).absolutePath
                } else {
                    ChrootManager.resolveRootRootfsDir(finalId)
                }
                val updated = existing + com.pocketvps.app.model.ContainerInfo(
                    id = finalId,
                    name = "${parsed.repository.substringAfterLast('/')}:${parsed.tag}",
                    runtime = eff,
                    distro = "OCI ${parsed.repository}:${parsed.tag}",
                    path = path,
                )
                prefs.containersJson = ChrootManager.serializeContainersJson(updated)
                prefs.activeContainerId = finalId
                chroot.activeContainerId = finalId
                chroot.proot.isStarted = false
                appendConsole("==> Container baru dibuat & diaktifkan: $finalId")
            }
            val busybox = if (chroot.useProotMode) "" else _state.value.root.busyboxPath
            val res = ociPuller.pullImageIntoActiveContainer(
                rawRef = trimmed,
                busyboxPath = busybox,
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

    fun checkForAppUpdate(onResult: (Result<com.pocketvps.app.model.AppUpdateInfo>) -> Unit = {}) {
        scope.launch {
            val res = com.pocketvps.app.core.AppUpdater.checkLatestRelease()
            res.getOrNull()?.let { info ->
                _state.value = _state.value.copy(updateInfo = info)
                logs.info("Updater", if (info.updateAvailable) "Update tersedia: ${info.latestTag}" else "Sudah versi terbaru (${info.latestTag.ifBlank { info.currentVersion }})")
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                onResult(res)
            }
        }
    }

    fun downloadUpdateApk(
        info: com.pocketvps.app.model.AppUpdateInfo,
        onReady: (Result<java.io.File>) -> Unit,
    ) {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Mengunduh ${info.apkName.ifBlank { info.latestTag }}...")
            val res = com.pocketvps.app.core.AppUpdater.downloadAndVerifyApk(
                context = appContext,
                info = info,
                onProgress = { p ->
                    _state.value = _state.value.copy(
                        downloadProgress = p,
                        busyMessage = "Mengunduh update (${(p * 100).toInt()}%)...",
                    )
                },
            )
            setBusy(false, "")
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                onReady(res)
            }
        }
    }

    fun restoreVpsAsync(uri: Uri) {
        if (_state.value.busy) return
        scope.launch {
            beginConsole("Restore Backup VPS")
            setBusy(true, "Mengekstrak backup...")
            val code = if (ensureRuntimeReady()) {
                toolbox.restoreBackupFromUri(uri) { appendConsole(it) }.exitCode
            } else {
                appendConsole("ERROR: ${runtimeUnavailableMessage()}")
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
            val code = if (ensureRuntimeReady()) {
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
            val code = if (ensureRuntimeReady()) {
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
            val code = if (ensureRuntimeReady()) {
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
            val code = if (ensureRuntimeReady()) {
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
        val text = LogStore.maskSecrets(rawLine.trimEnd())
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
            TerminalMode.ANDROID_ROOT -> chroot.execHost(command, timeoutSec = 120)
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

    private fun runtimeUnavailableMessage(): String {
        return if (chroot.useProotMode) {
            chroot.proot.describeAvailability()
        } else {
            "Akses root tidak tersedia. Pilih mode Non-Root (PRoot) di Home / Setelan jika HP belum di-root."
        }
    }

    private suspend fun ensureRuntimeReady(): Boolean {
        val prootOk = chroot.proot.isAvailable()
        return when (prefs.runtimeMode) {
            com.pocketvps.app.model.RuntimeMode.NON_ROOT_PROOT -> {
                chroot.useProotMode = true
                prootOk
            }
            com.pocketvps.app.model.RuntimeMode.ROOT_CHROOT -> {
                chroot.useProotMode = false
                ensureRoot() != null
            }
            com.pocketvps.app.model.RuntimeMode.AUTO -> {
                val rootOk = ensureRoot() != null
                if (rootOk) {
                    chroot.useProotMode = false
                    true
                } else if (prootOk) {
                    chroot.useProotMode = true
                    _state.value = _state.value.copy(activeRuntime = "proot", prootAvailable = true)
                    true
                } else {
                    false
                }
            }
        }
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
