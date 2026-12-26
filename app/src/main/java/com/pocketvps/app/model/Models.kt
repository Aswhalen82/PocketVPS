package com.pocketvps.app.model

enum class LogLevel(val tag: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    OK("OK"),
}

data class LogEntry(
    val timestamp: Long,
    val source: String,
    val level: LogLevel,
    val message: String,
)

enum class ConsoleKind {
    STEP,
    OUT,
    OK,
    WARN,
    ERR,
}

data class ConsoleLine(
    val id: Long,
    val text: String,
    val kind: ConsoleKind = ConsoleKind.OUT,
    val timestamp: Long = System.currentTimeMillis(),
)

data class InstallConsoleState(
    val title: String = "Console Installer",
    val running: Boolean = false,
    val exitCode: Int? = null,
    val lines: List<ConsoleLine> = emptyList(),
)

data class RootStatus(
    val checked: Boolean = false,
    val available: Boolean = false,
    val suPath: String = "",
    val mountMasterSupported: Boolean = false,
    val manager: String = "Unknown",
    val busyboxPath: String = "",
    val details: String = "",
)

data class RootfsInfo(
    val installed: Boolean = false,
    val mounted: Boolean = false,
    val distro: String = "Belum terpasang",
    val pkgManager: String = "apk",
    val arch: String = "",
    val path: String = "/data/local/pocketvps/rootfs",
    val sizeMb: Long = 0L,
    val sshInstalled: Boolean = false,
    val sshRunning: Boolean = false,
    val sshPid: Int? = null,
    val nginxRunning: Boolean = false,
    val cloudflaredInstalled: Boolean = false,
    val pm2Installed: Boolean = false,
    val installedStacks: Map<String, String> = emptyMap(),
)

data class SystemMetrics(
    val cpuPercent: Float = 0f,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    val cpuFreqMhz: Int = 0,
    val loadAvg1m: Float = 0f,
    val loadAvg5m: Float = 0f,
    val ramUsedMb: Long = 0L,
    val ramAvailMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val swapUsedMb: Long = 0L,
    val swapTotalMb: Long = 0L,
    val storageUsedGb: Float = 0f,
    val storageFreeGb: Float = 0f,
    val storageTotalGb: Float = 0f,
    val batteryPercent: Int = 0,
    val batteryTempC: Float = 0f,
    val batteryVoltageMv: Int = 0,
    val batteryCurrentMa: Int = 0,
    val batteryPowerW: Float = 0f,
    val batteryHealth: String = "Normal",
    val isCharging: Boolean = false,
    val deviceModel: String = "",
    val androidVersion: String = "",
    val kernelVersion: String = "",
    val uptimeSeconds: Long = 0L,
    val localIps: List<String> = emptyList(),
    val primaryIp: String = "127.0.0.1",
    val networkType: String = "Offline",
    val rxSpeedKbps: Float = 0f,
    val txSpeedKbps: Float = 0f,
    val rxTotalMb: Float = 0f,
    val txTotalMb: Float = 0f,
    val cpuHistory: List<Float> = emptyList(),
    val ramHistory: List<Float> = emptyList(),
    val thermalWarning: Boolean = false,
)

enum class TunnelMode(val id: String, val label: String) {
    QUICK("quick", "Quick Tunnel (Gratis, tanpa domain)"),
    NAMED("named", "Named Tunnel (Token Cloudflare)"),
}

data class TunnelState(
    val running: Boolean = false,
    val mode: TunnelMode = TunnelMode.QUICK,
    val publicUrl: String = "",
    val targetUrl: String = "http://127.0.0.1:8080",
    val statusText: String = "Nonaktif",
    val tailscaleInstalled: Boolean = false,
    val tailscaleIp: String = "",
    val ngrokInstalled: Boolean = false,
)

enum class AppType(val id: String, val label: String) {
    STATIC("static", "Web Statis"),
    NODE("node", "Node.js / Bot WA"),
    PYTHON("python", "Python / Bot"),
    PHP("php", "PHP / Web"),
}

data class DeployedApp(
    val slug: String,
    val name: String,
    val type: AppType,
    val sourceKind: String, // "git", "file", "template"
    val repoUrl: String = "",
    val branch: String = "main",
    val port: Int = 0,
    val installCommand: String = "",
    val startCommand: String = "",
    val path: String = "",
    val running: Boolean = false,
    val pid: Int? = null,
    val managedByPm2: Boolean = false,
    val autoRestart: Boolean = false,
    val startOrder: Int = 10,
    val manuallyStopped: Boolean = false,
    val restartCount: Int = 0,
    val lastRestartAtMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

data class ContainerInfo(
    val id: String,
    val name: String,
    val runtime: String = "root", // "root" | "proot"
    val distro: String = "Belum terpasang",
    val path: String = "",
    val sizeMb: Long = 0L,
    val active: Boolean = false,
)

data class ShizukuStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean = false,
    val message: String = "Belum diperiksa",
)

enum class RuntimeMode(val id: String, val label: String, val shortLabel: String) {
    AUTO("auto", "Otomatis (Deteksi)", "Auto"),
    ROOT_CHROOT("root", "Root (Chroot)", "Root"),
    NON_ROOT_PROOT("proot", "Non-Root (PRoot)", "PRoot"),
    ;

    companion object {
        fun fromId(id: String?): RuntimeMode = entries.find { it.id == id } ?: AUTO
    }
}

enum class RamFit {
    OK,
    TIGHT,
    LOW,
}

data class AppUpdateInfo(
    val currentVersion: String = "",
    val latestTag: String = "",
    val releaseUrl: String = "",
    val apkDownloadUrl: String = "",
    val sha256Url: String = "",
    val apkName: String = "",
    val notes: String = "",
    val updateAvailable: Boolean = false,
)

data class VpsState(
    val serviceRunning: Boolean = false,
    val webServerRunning: Boolean = false,
    val webPort: Int = 8080,
    val sshPort: Int = 2222,
    val runtimeMode: RuntimeMode = RuntimeMode.AUTO,
    val activeRuntime: String = "root", // "root" | "proot"
    val prootAvailable: Boolean = false,
    val prootDetails: String = "",
    val activeContainerId: String = "default",
    val activeContainerName: String = "Default",
    val containers: List<ContainerInfo> = emptyList(),
    val bindAllInterfaces: Boolean = true,
    val autoStartBoot: Boolean = true,
    val autoMountOnStart: Boolean = true,
    val autoStartSshOnStart: Boolean = true,
    val bindSdcard: Boolean = false,
    val wakeLockEnabled: Boolean = true,
    val wifiLockEnabled: Boolean = true,
    val thermalLimitC: Float = 44f,
    val logsInMemoryOnly: Boolean = false,
    val backupSchedule: String = "off",
    val backupRetention: Int = 3,
    val lastBackupAtMs: Long = 0L,
    val batteryGuardEnabled: Boolean = true,
    val batteryGuardMinPct: Int = 15,
    val batteryGuardMaxTempC: Float = 45f,
    val batteryGuardAction: String = "alert",
    val batteryGuardActive: Boolean = false,
    val batteryGuardReason: String = "",
    val updateInfo: AppUpdateInfo = AppUpdateInfo(),
    val shizukuStatus: ShizukuStatus = ShizukuStatus(),
    val busy: Boolean = false,
    val busyMessage: String = "",
    val downloadProgress: Float = 0f,
    val root: RootStatus = RootStatus(),
    val rootfs: RootfsInfo = RootfsInfo(),
    val metrics: SystemMetrics = SystemMetrics(),
    val tunnel: TunnelState = TunnelState(),
    val installConsole: InstallConsoleState = InstallConsoleState(),
    val deployedApps: List<DeployedApp> = emptyList(),
)

enum class TerminalMode(val id: String, val label: String) {
    CHROOT("chroot", "Linux Shell"),
    ANDROID_ROOT("android", "Host Shell"),
}

data class TerminalEntry(
    val id: Long,
    val mode: TerminalMode,
    val command: String,
    val output: String,
    val exitCode: Int,
    val timestamp: Long = System.currentTimeMillis(),
)

data class AlpineReleaseInfo(
    val version: String,
    val arch: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class DistroPreset(
    val id: String,
    val name: String,
    val badge: String,
    val description: String,
    val approxSize: String,
    val pkgManager: String,
    val recommended: Boolean = false,
    val ramEstimateMb: Int = 64,
)

data class PackageStack(
    val id: String,
    val title: String,
    val description: String,
    val apkPackages: List<String>,
    val aptPackages: List<String> = apkPackages,
    val pacmanPackages: List<String> = apkPackages,
    val verifyCommand: String = "",
    val postInstallCommand: String = "",
    val ramEstimateMb: Int = 64,
)

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
) {
    val isSuccess: Boolean get() = exitCode == 0 && !timedOut
    val combined: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trimEnd())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(stderr.trimEnd())
            }
        }
}
