package com.pocketvps.app.core

/**
 * Pure Battery Guard state machine with hysteresis so low battery or overheating
 * triggers alerts, pauses supervisor auto-restarts, or gracefully stops the server.
 */
object BatteryGuard {
    const val ACTION_ALERT = "alert"
    const val ACTION_PAUSE_APPS = "pause_apps"
    const val ACTION_STOP_SERVER = "stop_server"

    private const val BATTERY_HYSTERESIS_PCT = 5
    private const val TEMP_HYSTERESIS_C = 3f

    data class Decision(
        val active: Boolean,
        val action: String, // "none" | "alert" | "pause_apps" | "stop_server" | "recover"
        val reason: String,
    )

    fun evaluate(
        batteryPercent: Int,
        isCharging: Boolean,
        batteryTempC: Float,
        enabled: Boolean,
        minBatteryPct: Int,
        maxTempC: Float,
        configuredAction: String,
        currentlyActive: Boolean,
    ): Decision {
        if (!enabled) {
            return if (currentlyActive) {
                Decision(active = false, action = "recover", reason = "Battery Guard dinonaktifkan")
            } else {
                Decision(active = false, action = "none", reason = "")
            }
        }

        val lowBattery = !isCharging && batteryPercent in 1..minBatteryPct
        val hotBattery = batteryTempC >= maxTempC

        if (lowBattery || hotBattery) {
            val reason = buildString {
                if (lowBattery) append("Baterai rendah ($batteryPercent% ≤ $minBatteryPct%)")
                if (lowBattery && hotBattery) append(" • ")
                if (hotBattery) append("Suhu kritis (${String.format("%.1f", batteryTempC)}°C ≥ ${maxTempC.toInt()}°C)")
            }
            val safeAction = when (configuredAction) {
                ACTION_PAUSE_APPS -> ACTION_PAUSE_APPS
                ACTION_STOP_SERVER -> ACTION_STOP_SERVER
                else -> ACTION_ALERT
            }
            return Decision(active = true, action = safeAction, reason = reason)
        }

        if (currentlyActive) {
            val batRecovered = isCharging || batteryPercent >= (minBatteryPct + BATTERY_HYSTERESIS_PCT)
            val tempRecovered = batteryTempC <= (maxTempC - TEMP_HYSTERESIS_C)
            if (batRecovered && tempRecovered) {
                return Decision(active = false, action = "recover", reason = "Baterai & suhu kembali aman")
            }
            return Decision(active = true, action = "none", reason = "Menunggu pemulihan baterai/suhu (hysteresis)")
        }

        return Decision(active = false, action = "none", reason = "")
    }
}
