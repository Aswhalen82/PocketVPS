package com.pocketvps.app.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import com.pocketvps.app.model.SystemMetrics
import java.io.File

class SystemMonitor(private val context: Context) {

    private var lastCpuTotal: Long = 0L
    private var lastCpuIdle: Long = 0L
    private val cpuHistory = ArrayDeque<Float>(HISTORY_SIZE)
    private val ramHistory = ArrayDeque<Float>(HISTORY_SIZE)
    private var cachedKernel: String = readKernelVersion()

    fun sample(thermalLimitC: Float): SystemMetrics {
        val cpu = readCpuPercent()
        val (ramUsedMb, ramTotalMb) = readMemoryMb()
        val ramPercent = if (ramTotalMb > 0) (ramUsedMb.toFloat() / ramTotalMb.toFloat()) * 100f else 0f
        val (storageUsedGb, storageTotalGb) = readStorageGb()
        val (batteryPct, batteryTempC, isCharging) = readBattery()
        val ips = NetworkUtils.getLocalIpv4Addresses()

        if (cpuHistory.size >= HISTORY_SIZE) cpuHistory.removeFirst()
        cpuHistory.addLast(cpu)
        if (ramHistory.size >= HISTORY_SIZE) ramHistory.removeFirst()
        ramHistory.addLast(ramPercent.coerceIn(0f, 100f))

        return SystemMetrics(
            cpuPercent = cpu,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            storageUsedGb = storageUsedGb,
            storageTotalGb = storageTotalGb,
            batteryPercent = batteryPct,
            batteryTempC = batteryTempC,
            isCharging = isCharging,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            kernelVersion = cachedKernel,
            uptimeSeconds = SystemClock.elapsedRealtime() / 1000L,
            localIps = ips,
            primaryIp = ips.firstOrNull() ?: "127.0.0.1",
            networkType = NetworkUtils.getNetworkType(context),
            cpuHistory = cpuHistory.toList(),
            ramHistory = ramHistory.toList(),
            thermalWarning = batteryTempC >= thermalLimitC,
        )
    }

    private fun readCpuPercent(): Float {
        return try {
            val line = File("/proc/stat").bufferedReader().use { it.readLine() } ?: return 0f
            if (!line.startsWith("cpu ")) return 0f
            val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return 0f
            val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
            val total = parts.sum()

            val diffTotal = total - lastCpuTotal
            val diffIdle = idle - lastCpuIdle
            lastCpuTotal = total
            lastCpuIdle = idle

            if (diffTotal <= 0L) return 0f
            (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            // Android 8+ SELinux restricts /proc/stat for untrusted apps; use loadavg fallback
            readLoadAvgFallback()
        }
    }

    private fun readLoadAvgFallback(): Float {
        return try {
            val text = File("/proc/loadavg").readText().trim()
            val load1 = text.split(' ').firstOrNull()?.toFloatOrNull() ?: return 0f
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            ((load1 / cores) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            0f
        }
    }

    private fun readMemoryMb(): Pair<Long, Long> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val totalMb = info.totalMem / (1024L * 1024L)
            val usedMb = (info.totalMem - info.availMem) / (1024L * 1024L)
            usedMb to totalMb
        } catch (_: Exception) {
            0L to 0L
        }
    }

    private fun readStorageGb(): Pair<Float, Float> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes.toFloat() / (1024f * 1024f * 1024f)
            val free = stat.availableBytes.toFloat() / (1024f * 1024f * 1024f)
            (total - free).coerceAtLeast(0f) to total
        } catch (_: Exception) {
            0f to 0f
        }
    }

    private fun readBattery(): Triple<Int, Float, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return Triple(0, 0f, false)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = if (level >= 0) (level * 100) / scale else 0
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return Triple(percent, tempTenths / 10f, charging)
    }

    private fun readKernelVersion(): String {
        return try {
            val raw = File("/proc/version").readText().trim()
            val match = Regex("Linux version (\\S+)").find(raw)
            match?.groupValues?.getOrNull(1) ?: raw.take(24)
        } catch (_: Exception) {
            System.getProperty("os.version") ?: "Unknown"
        }
    }

    companion object {
        private const val HISTORY_SIZE = 24
    }
}
