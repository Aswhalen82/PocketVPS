package com.pocketvps.app.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import com.pocketvps.app.model.SystemMetrics
import java.io.File
import kotlin.math.abs

class SystemMonitor(private val context: Context) {

    private var lastCpuTotal: Long = 0L
    private var lastCpuIdle: Long = 0L
    private var lastTrafficTimeMs: Long = 0L
    private var lastRxBytes: Long = TrafficStats.UNSUPPORTED.toLong()
    private var lastTxBytes: Long = TrafficStats.UNSUPPORTED.toLong()
    private val cpuHistory = ArrayDeque<Float>(HISTORY_SIZE)
    private val ramHistory = ArrayDeque<Float>(HISTORY_SIZE)
    private var cachedKernel: String = readKernelVersion()

    fun sample(thermalLimitC: Float): SystemMetrics {
        val (load1, load5) = readLoadAverage()
        val cpu = readCpuPercent(load1)
        val cpuFreqMhz = readCpuFreqMhz()
        val (ramUsedMb, ramAvailMb, ramTotalMb) = readMemoryMb()
        val (swapUsedMb, swapTotalMb) = readSwapMb()
        val ramPercent = if (ramTotalMb > 0) (ramUsedMb.toFloat() / ramTotalMb.toFloat()) * 100f else 0f
        val (storageUsedGb, storageFreeGb, storageTotalGb) = readStorageGb()
        val battery = readBatteryDetails()
        val net = readNetworkSpeeds()
        val ips = NetworkUtils.getLocalIpv4Addresses()

        if (cpuHistory.size >= HISTORY_SIZE) cpuHistory.removeFirst()
        cpuHistory.addLast(cpu)
        if (ramHistory.size >= HISTORY_SIZE) ramHistory.removeFirst()
        ramHistory.addLast(ramPercent.coerceIn(0f, 100f))

        return SystemMetrics(
            cpuPercent = cpu,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            cpuFreqMhz = cpuFreqMhz,
            loadAvg1m = load1,
            loadAvg5m = load5,
            ramUsedMb = ramUsedMb,
            ramAvailMb = ramAvailMb,
            ramTotalMb = ramTotalMb,
            swapUsedMb = swapUsedMb,
            swapTotalMb = swapTotalMb,
            storageUsedGb = storageUsedGb,
            storageFreeGb = storageFreeGb,
            storageTotalGb = storageTotalGb,
            batteryPercent = battery.percent,
            batteryTempC = battery.tempC,
            batteryVoltageMv = battery.voltageMv,
            batteryCurrentMa = battery.currentMa,
            batteryPowerW = battery.powerW,
            batteryHealth = battery.health,
            isCharging = battery.isCharging,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            kernelVersion = cachedKernel,
            uptimeSeconds = SystemClock.elapsedRealtime() / 1000L,
            localIps = ips,
            primaryIp = ips.firstOrNull() ?: "127.0.0.1",
            networkType = NetworkUtils.getNetworkType(context),
            rxSpeedKbps = net.rxSpeedKbps,
            txSpeedKbps = net.txSpeedKbps,
            rxTotalMb = net.rxTotalMb,
            txTotalMb = net.txTotalMb,
            cpuHistory = cpuHistory.toList(),
            ramHistory = ramHistory.toList(),
            thermalWarning = battery.tempC >= thermalLimitC,
        )
    }

    private fun readCpuPercent(load1Fallback: Float): Float {
        return try {
            val line = File("/proc/stat").bufferedReader().use { it.readLine() } ?: return 0f
            if (!line.startsWith("cpu ")) return loadFallbackPercent(load1Fallback)
            val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return loadFallbackPercent(load1Fallback)
            val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
            val total = parts.sum()

            val diffTotal = total - lastCpuTotal
            val diffIdle = idle - lastCpuIdle
            lastCpuTotal = total
            lastCpuIdle = idle

            if (diffTotal <= 0L) return loadFallbackPercent(load1Fallback)
            (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f).coerceIn(0f, 100f)
        } catch (_: Exception) {
            loadFallbackPercent(load1Fallback)
        }
    }

    private fun loadFallbackPercent(load1: Float): Float {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return ((load1 / cores) * 100f).coerceIn(0f, 100f)
    }

    private fun readLoadAverage(): Pair<Float, Float> {
        return try {
            val parts = File("/proc/loadavg").readText().trim().split(Regex("\\s+"))
            val l1 = parts.getOrNull(0)?.toFloatOrNull() ?: 0f
            val l5 = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
            l1 to l5
        } catch (_: Exception) {
            0f to 0f
        }
    }

    private fun readCpuFreqMhz(): Int {
        val candidates = listOf(
            "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq",
            "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq",
        )
        for (path in candidates) {
            try {
                val khz = File(path).readText().trim().toLongOrNull() ?: continue
                if (khz > 0) return (khz / 1000L).toInt()
            } catch (_: Exception) {
            }
        }
        return 0
    }

    private fun readMemoryMb(): Triple<Long, Long, Long> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val totalMb = info.totalMem / (1024L * 1024L)
            val availMb = info.availMem / (1024L * 1024L)
            val usedMb = (totalMb - availMb).coerceAtLeast(0L)
            Triple(usedMb, availMb, totalMb)
        } catch (_: Exception) {
            Triple(0L, 0L, 0L)
        }
    }

    private fun readSwapMb(): Pair<Long, Long> {
        return try {
            parseSwapFromMeminfo(File("/proc/meminfo").readText())
        } catch (_: Exception) {
            0L to 0L
        }
    }

    private fun readStorageGb(): Triple<Float, Float, Float> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes.toFloat() / (1024f * 1024f * 1024f)
            val free = stat.availableBytes.toFloat() / (1024f * 1024f * 1024f)
            Triple((total - free).coerceAtLeast(0f), free.coerceAtLeast(0f), total)
        } catch (_: Exception) {
            Triple(0f, 0f, 0f)
        }
    }

    private data class BatteryDetails(
        val percent: Int = 0,
        val tempC: Float = 0f,
        val voltageMv: Int = 0,
        val currentMa: Int = 0,
        val powerW: Float = 0f,
        val health: String = "Normal",
        val isCharging: Boolean = false,
    )

    private fun readBatteryDetails(): BatteryDetails {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return BatteryDetails()
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = if (level >= 0) (level * 100) / scale else 0
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0).coerceAtLeast(0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val health = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Baik"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Panas"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Drop"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Overvolt"
            BatteryManager.BATTERY_HEALTH_COLD -> "Dingin"
            else -> "Normal"
        }
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurrent = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        // Devices report microamps (uA) or milliamps (mA) inconsistently
        val currentMa = when {
            rawCurrent == Int.MIN_VALUE -> 0
            abs(rawCurrent) > 20_000 -> rawCurrent / 1000
            else -> rawCurrent
        }
        val powerW = if (voltageMv > 0 && currentMa != 0) {
            (voltageMv / 1000f) * (abs(currentMa) / 1000f)
        } else 0f

        return BatteryDetails(
            percent = percent,
            tempC = tempTenths / 10f,
            voltageMv = voltageMv,
            currentMa = currentMa,
            powerW = powerW,
            health = health,
            isCharging = charging,
        )
    }

    private data class NetDetails(
        val rxSpeedKbps: Float = 0f,
        val txSpeedKbps: Float = 0f,
        val rxTotalMb: Float = 0f,
        val txTotalMb: Float = 0f,
    )

    private fun readNetworkSpeeds(): NetDetails {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = SystemClock.elapsedRealtime()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) {
            return NetDetails()
        }
        var rxKbps = 0f
        var txKbps = 0f
        if (lastTrafficTimeMs > 0L && now > lastTrafficTimeMs && lastRxBytes >= 0L && lastTxBytes >= 0L) {
            val dtSec = (now - lastTrafficTimeMs) / 1000f
            if (dtSec > 0.1f) {
                rxKbps = ((rx - lastRxBytes).coerceAtLeast(0L) / 1024f) / dtSec
                txKbps = ((tx - lastTxBytes).coerceAtLeast(0L) / 1024f) / dtSec
            }
        }
        lastTrafficTimeMs = now
        lastRxBytes = rx
        lastTxBytes = tx
        return NetDetails(
            rxSpeedKbps = rxKbps,
            txSpeedKbps = txKbps,
            rxTotalMb = rx / (1024f * 1024f),
            txTotalMb = tx / (1024f * 1024f),
        )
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

        fun parseSwapFromMeminfo(meminfo: String): Pair<Long, Long> {
            val totalKb = Regex("(?m)^SwapTotal:\\s*(\\d+)\\s*kB").find(meminfo)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            val freeKb = Regex("(?m)^SwapFree:\\s*(\\d+)\\s*kB").find(meminfo)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            val usedMb = ((totalKb - freeKb).coerceAtLeast(0L)) / 1024L
            val totalMb = totalKb / 1024L
            return usedMb to totalMb
        }
    }
}
