package com.pocketvps.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.pocketvps.app.MainActivity
import com.pocketvps.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VpsForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastThermalAlertMs: Long = 0L

    private lateinit var controller: VpsController

    override fun onCreate() {
        super.onCreate()
        controller = VpsController.get(this)
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startAll()
                return START_STICKY
            }
        }
    }

    private fun startAll() {
        val notif = buildNotification("Memulai server...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        acquireLocks()
        controller.prefs.wasRunningBeforeShutdown = true

        val webStarted = controller.httpServer.start(
            port = controller.prefs.webPort,
            bindAll = controller.prefs.bindAllInterfaces,
        )
        controller.updateServiceRunning(serviceRunning = true, webRunning = webStarted)
        controller.logs.ok("Service", "PocketVPS Foreground Service aktif 24/7")

        scope.launch {
            controller.refreshAll()
            val s = controller.state.value
            val runtimeReady = if (s.activeRuntime == "proot") s.prootAvailable else s.root.available
            if (runtimeReady && controller.prefs.autoMountOnStart) {
                val info = controller.chroot.inspectStatus(s.root.busyboxPath)
                if (info.installed) {
                    val m = controller.chroot.mount()
                    if (m.isSuccess) {
                        controller.chroot.runCustomStartupScript()
                        if (controller.prefs.autoStartSshOnStart && info.sshInstalled) {
                            controller.chroot.startSshd()
                        }
                        controller.supervisor.startOrderedOnBoot()
                    }
                }
            }
            controller.refreshAll()
            updateNotification()
        }

        monitorJob?.cancel()
        monitorJob = scope.launch {
            var tick = 0
            while (isActive) {
                controller.sampleMetricsOnly()
                val guardTriggered = checkBatteryGuardAndThermal()
                if (guardTriggered == "stop_server") {
                    stopAll()
                    stopSelf()
                    break
                }
                if (tick % 6 == 0) {
                    controller.refreshAll()
                    val s = controller.state.value
                    val runtimeReady = if (s.activeRuntime == "proot") s.prootAvailable else s.root.available
                    if (runtimeReady && s.rootfs.installed && !s.busy) {
                        if (!s.batteryGuardActive) {
                            controller.supervisor.tick()
                        }
                        if (com.pocketvps.app.core.VpsToolboxManager.isBackupDue(
                                controller.prefs.backupSchedule,
                                controller.prefs.lastBackupAtMs,
                                System.currentTimeMillis(),
                            )
                        ) {
                            controller.runScheduledBackupIfDue()
                        }
                    }
                }
                updateNotification()
                tick++
                delay(2_000L)
            }
        }
    }

    private fun stopAll() {
        monitorJob?.cancel()
        controller.prefs.wasRunningBeforeShutdown = false
        controller.tunnel.stopTunnel()
        controller.httpServer.stop()
        releaseLocks()
        controller.updateServiceRunning(serviceRunning = false, webRunning = false)
        controller.logs.info("Service", "PocketVPS service dihentikan")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun acquireLocks() {
        if (controller.prefs.wakeLockEnabled && wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketVPS::ServerWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (controller.prefs.wifiLockEnabled && wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "PocketVPS::ServerWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private suspend fun checkBatteryGuardAndThermal(): String {
        val s = controller.state.value
        val m = s.metrics
        val decision = com.pocketvps.app.core.BatteryGuard.evaluate(
            batteryPercent = m.batteryPercent,
            isCharging = m.isCharging,
            batteryTempC = m.batteryTempC,
            enabled = controller.prefs.batteryGuardEnabled,
            minBatteryPct = controller.prefs.batteryGuardMinPct,
            maxTempC = controller.prefs.batteryGuardMaxTempC,
            configuredAction = controller.prefs.batteryGuardAction,
            currentlyActive = s.batteryGuardActive,
        )
        if (decision.action == "recover") {
            controller.setBatteryGuardStatus(false, "")
            controller.logs.ok("BatteryGuard", decision.reason)
            return "none"
        }
        if (decision.active) {
            controller.setBatteryGuardStatus(true, decision.reason)
            if (System.currentTimeMillis() - lastThermalAlertMs > 300_000L) {
                lastThermalAlertMs = System.currentTimeMillis()
                controller.logs.warn("BatteryGuard", decision.reason)
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val alert = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_server)
                    .setContentTitle("Battery Guard Aktif")
                    .setContentText(decision.reason)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .build()
                nm.notify(ALERT_NOTIF_ID, alert)
            }
            if (decision.action == com.pocketvps.app.core.BatteryGuard.ACTION_PAUSE_APPS && !s.batteryGuardActive) {
                controller.pauseRunningAppsForGuard()
            }
            return decision.action
        }
        if (m.thermalWarning && System.currentTimeMillis() - lastThermalAlertMs > 300_000L) {
            lastThermalAlertMs = System.currentTimeMillis()
            controller.logs.warn("Thermal", "Suhu baterai tinggi: ${m.batteryTempC}°C (batas ${controller.prefs.thermalLimitC}°C)")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val alert = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_server)
                .setContentTitle("Peringatan Suhu Tinggi (${m.batteryTempC}°C)")
                .setContentText("Suhu perangkat melewati batas ${controller.prefs.thermalLimitC.toInt()}°C. Periksa ventilasi & charger.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            nm.notify(ALERT_NOTIF_ID, alert)
        }
        return "none"
    }

    private fun updateNotification() {
        val s = controller.state.value
        val ip = s.metrics.primaryIp
        val sshPart = if (s.rootfs.sshRunning) "SSH:${s.sshPort} ON" else "SSH OFF"
        val tunnelPart = if (s.tunnel.publicUrl.isNotBlank()) " • Tunnel OK" else ""
        val summary = "http://$ip:${s.webPort} • $sshPart • ${s.metrics.batteryPercent}% ${s.metrics.batteryTempC}°C$tunnelPart"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(summary))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VpsForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle("PocketVPS Aktif")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop Server", stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopAll()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.pocketvps.app.action.START"
        const val ACTION_STOP = "com.pocketvps.app.action.STOP"
        const val CHANNEL_ID = "pocketvps_server_channel"
        const val ALERT_CHANNEL_ID = "pocketvps_alert_channel"
        private const val NOTIF_ID = 1001
        private const val ALERT_NOTIF_ID = 1002

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.notif_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = context.getString(R.string.notif_channel_desc)
                    },
                )
                nm.createNotificationChannel(
                    NotificationChannel(
                        ALERT_CHANNEL_ID,
                        context.getString(R.string.notif_alert_channel_name),
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply {
                        description = context.getString(R.string.notif_alert_channel_desc)
                    },
                )
            }
        }
    }
}
