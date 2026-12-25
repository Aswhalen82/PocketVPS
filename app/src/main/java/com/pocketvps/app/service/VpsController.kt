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
    val tunnel = TunnelManager(chroot, prefs, logs)
    val httpServer = AdminHttpServer(appContext, prefs, logs, this)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entryIdGen = AtomicLong(1L)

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
        if (rootStatus.available) {
            tunnel.refreshExtraAgents()
        }
        _state.value = _state.value.copy(
            root = rootStatus,
            rootfs = rootfsInfo,
            metrics = metrics,
            webServerRunning = httpServer.isRunning,
            webPort = prefs.webPort,
            sshPort = prefs.sshPort,
        )
    }

    fun recheckRoot() {
        scope.launch {
            setBusy(true, "Memeriksa akses root...")
            val root = RootShell.detectRoot()
            _state.value = _state.value.copy(root = root)
            if (root.available) {
                logs.ok("Root", "Root terdeteksi (${root.manager}) di ${root.suPath}")
            } else {
                logs.warn("Root", root.details)
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installAlpineLatest() {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Menyiapkan Alpine Linux...")
            val root = ensureRoot() ?: return@launch setBusy(false, "")
            val res = chroot.installAlpineLatest(root.busyboxPath) { p, msg ->
                _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
            }
            if (res.isSuccess) {
                setBusy(true, "Menjalankan bootstrap OpenSSH & tools dasar...")
                chroot.bootstrapSshAndTools { line -> logs.info("Bootstrap", line) }
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installCustomRootfsUrl(url: String) {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Mengunduh rootfs custom...")
            val root = ensureRoot() ?: return@launch setBusy(false, "")
            chroot.installFromCustomUrl(url, root.busyboxPath) { p, msg ->
                _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun importLocalRootfs(uri: Uri) {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Mengimpor rootfs lokal...")
            val root = ensureRoot() ?: return@launch setBusy(false, "")
            chroot.importLocalTarball(uri, root.busyboxPath) { p, msg ->
                _state.value = _state.value.copy(downloadProgress = p, busyMessage = msg)
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun mountChroot() {
        scope.launch {
            setBusy(true, "Mounting Linux chroot...")
            if (ensureRoot() != null) {
                val res = chroot.mount()
                if (res.isSuccess) {
                    chroot.runCustomStartupScript()
                }
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun unmountChroot() {
        scope.launch {
            setBusy(true, "Unmounting Linux chroot...")
            tunnel.stopTunnel()
            chroot.unmount()
            refreshAll()
            setBusy(false, "")
        }
    }

    fun bootstrapSsh() {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Memasang OpenSSH, SFTP & tools...")
            if (ensureRoot() != null) {
                chroot.bootstrapSshAndTools { line -> logs.info("Bootstrap", line) }
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun startSsh() {
        scope.launch {
            setBusy(true, "Menyalakan OpenSSH server...")
            if (ensureRoot() != null) {
                chroot.startSshd()
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun stopSsh() {
        scope.launch {
            setBusy(true, "Menghentikan OpenSSH server...")
            if (ensureRoot() != null) {
                chroot.stopSshd()
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun deleteRootfs() {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Menghapus rootfs Linux...")
            tunnel.stopTunnel()
            if (ensureRoot() != null) {
                chroot.deleteRootfs()
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installStackAsync(stack: PackageStack) {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Memasang ${stack.title}...")
            if (ensureRoot() != null) {
                chroot.installPackageStack(stack) { line -> logs.info("APK", line) }
            }
            refreshAll()
            setBusy(false, "")
        }
    }

    fun installCloudflaredAsync() {
        if (_state.value.busy) return
        scope.launch {
            setBusy(true, "Memasang cloudflared...")
            if (ensureRoot() != null) {
                tunnel.installCloudflared { line -> logs.info("Tunnel", line) }
            }
            refreshAll()
            setBusy(false, "")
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
        @Volatile
        private var instance: VpsController? = null

        fun get(context: Context): VpsController {
            return instance ?: synchronized(this) {
                instance ?: VpsController(context.applicationContext).also { instance = it }
            }
        }
    }
}
