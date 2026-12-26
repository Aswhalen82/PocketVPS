package com.pocketvps.app.data

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom

class VpsPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (prefs.getString(KEY_ADMIN_PASSWORD, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_ADMIN_PASSWORD, generateStrongPassword(14)).apply()
        }
        if (prefs.getString(KEY_SSH_ROOT_PASSWORD, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_SSH_ROOT_PASSWORD, generateStrongPassword(16)).apply()
        }
    }

    var webPort: Int
        get() = prefs.getInt(KEY_WEB_PORT, 8080).coerceIn(1024, 65535)
        set(value) = prefs.edit().putInt(KEY_WEB_PORT, value.coerceIn(1024, 65535)).apply()

    var sshPort: Int
        get() = prefs.getInt(KEY_SSH_PORT, 2222).coerceIn(1, 65535)
        set(value) = prefs.edit().putInt(KEY_SSH_PORT, value.coerceIn(1, 65535)).apply()

    var bindAllInterfaces: Boolean
        get() = prefs.getBoolean(KEY_BIND_ALL, true)
        set(value) = prefs.edit().putBoolean(KEY_BIND_ALL, value).apply()

    var adminPassword: String
        get() = prefs.getString(KEY_ADMIN_PASSWORD, "") ?: ""
        set(value) {
            if (value.isNotBlank()) {
                prefs.edit().putString(KEY_ADMIN_PASSWORD, value.trim()).apply()
            }
        }

    var sshRootPassword: String
        get() = prefs.getString(KEY_SSH_ROOT_PASSWORD, "") ?: ""
        set(value) {
            if (value.isNotBlank()) {
                prefs.edit().putString(KEY_SSH_ROOT_PASSWORD, value.trim()).apply()
            }
        }

    var sshAuthorizedKey: String
        get() = prefs.getString(KEY_SSH_AUTH_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SSH_AUTH_KEY, value.trim()).apply()

    var autoStartBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BOOT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_BOOT, value).apply()

    var autoMountOnStart: Boolean
        get() = prefs.getBoolean(KEY_AUTO_MOUNT, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_MOUNT, value).apply()

    var autoStartSshOnStart: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_SSH, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_SSH, value).apply()

    var bindSdcard: Boolean
        get() = prefs.getBoolean(KEY_BIND_SDCARD, false)
        set(value) = prefs.edit().putBoolean(KEY_BIND_SDCARD, value).apply()

    var wakeLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKELOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKELOCK, value).apply()

    var wifiLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_WIFILOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_WIFILOCK, value).apply()

    var thermalLimitC: Float
        get() = prefs.getFloat(KEY_THERMAL_LIMIT, 44f).coerceIn(35f, 60f)
        set(value) = prefs.edit().putFloat(KEY_THERMAL_LIMIT, value.coerceIn(35f, 60f)).apply()

    var cloudflareToken: String
        get() = prefs.getString(KEY_CF_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CF_TOKEN, value.trim()).apply()

    var tunnelTargetUrl: String
        get() = prefs.getString(KEY_TUNNEL_TARGET, "http://127.0.0.1:$webPort") ?: "http://127.0.0.1:$webPort"
        set(value) = prefs.edit().putString(KEY_TUNNEL_TARGET, value.trim().ifBlank { "http://127.0.0.1:$webPort" }).apply()

    var wasRunningBeforeShutdown: Boolean
        get() = prefs.getBoolean(KEY_WAS_RUNNING, false)
        set(value) = prefs.edit().putBoolean(KEY_WAS_RUNNING, value).apply()

    var customRootfsUrl: String
        get() = prefs.getString(KEY_CUSTOM_ROOTFS_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_ROOTFS_URL, value.trim()).apply()

    var sshPasswordAuthEnabled: Boolean
        get() = prefs.getBoolean(KEY_SSH_PASS_AUTH, true)
        set(value) = prefs.edit().putBoolean(KEY_SSH_PASS_AUTH, value).apply()

    var runtimeMode: com.pocketvps.app.model.RuntimeMode
        get() = com.pocketvps.app.model.RuntimeMode.fromId(prefs.getString(KEY_RUNTIME_MODE, "auto"))
        set(value) = prefs.edit().putString(KEY_RUNTIME_MODE, value.id).apply()

    var prootNoSeccomp: Boolean
        get() = prefs.getBoolean(KEY_PROOT_NO_SECCOMP, false)
        set(value) = prefs.edit().putBoolean(KEY_PROOT_NO_SECCOMP, value).apply()

    var activeContainerId: String
        get() = prefs.getString(KEY_ACTIVE_CONTAINER_ID, "default").orEmpty().ifBlank { "default" }
        set(value) = prefs.edit().putString(KEY_ACTIVE_CONTAINER_ID, value.trim().ifBlank { "default" }).apply()

    var containersJson: String
        get() = prefs.getString(KEY_CONTAINERS_JSON, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CONTAINERS_JSON, value).apply()

    var backupSchedule: String
        get() = prefs.getString(KEY_BACKUP_SCHEDULE, "off").orEmpty().ifBlank { "off" }
        set(value) = prefs.edit().putString(KEY_BACKUP_SCHEDULE, value).apply()

    var backupRetention: Int
        get() = prefs.getInt(KEY_BACKUP_RETENTION, 3).coerceIn(1, 20)
        set(value) = prefs.edit().putInt(KEY_BACKUP_RETENTION, value.coerceIn(1, 20)).apply()

    var lastBackupAtMs: Long
        get() = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_BACKUP_AT, value).apply()

    var logsInMemoryOnly: Boolean
        get() = prefs.getBoolean(KEY_LOGS_MEMORY_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_LOGS_MEMORY_ONLY, value).apply()

    var apiToken: String
        get() = prefs.getString(KEY_API_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_API_TOKEN, value.trim()).apply()

    var viewerPassword: String
        get() = prefs.getString(KEY_VIEWER_PASSWORD, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_VIEWER_PASSWORD, value.trim()).apply()

    var batteryGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_GUARD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_BATTERY_GUARD_ENABLED, value).apply()

    var batteryGuardMinPct: Int
        get() = prefs.getInt(KEY_BATTERY_GUARD_MIN_PCT, 15).coerceIn(5, 50)
        set(value) = prefs.edit().putInt(KEY_BATTERY_GUARD_MIN_PCT, value.coerceIn(5, 50)).apply()

    var batteryGuardMaxTempC: Float
        get() = prefs.getFloat(KEY_BATTERY_GUARD_MAX_TEMP, 45f).coerceIn(38f, 60f)
        set(value) = prefs.edit().putFloat(KEY_BATTERY_GUARD_MAX_TEMP, value.coerceIn(38f, 60f)).apply()

    var batteryGuardAction: String
        get() = prefs.getString(KEY_BATTERY_GUARD_ACTION, "alert").orEmpty().ifBlank { "alert" }
        set(value) = prefs.edit().putString(KEY_BATTERY_GUARD_ACTION, value).apply()

    var terminalTheme: String
        get() = prefs.getString(KEY_TERMINAL_THEME, "obsidian").orEmpty().ifBlank { "obsidian" }
        set(value) = prefs.edit().putString(KEY_TERMINAL_THEME, value).apply()

    companion object {
        private const val PREFS_NAME = "pocketvps_prefs"
        private const val KEY_WEB_PORT = "web_port"
        private const val KEY_SSH_PORT = "ssh_port"
        private const val KEY_BIND_ALL = "bind_all"
        private const val KEY_ADMIN_PASSWORD = "admin_password"
        private const val KEY_SSH_ROOT_PASSWORD = "ssh_root_password"
        private const val KEY_SSH_AUTH_KEY = "ssh_auth_key"
        private const val KEY_SSH_PASS_AUTH = "ssh_pass_auth"
        private const val KEY_RUNTIME_MODE = "runtime_mode"
        private const val KEY_PROOT_NO_SECCOMP = "proot_no_seccomp"
        private const val KEY_ACTIVE_CONTAINER_ID = "active_container_id"
        private const val KEY_CONTAINERS_JSON = "containers_json"
        private const val KEY_BACKUP_SCHEDULE = "backup_schedule"
        private const val KEY_BACKUP_RETENTION = "backup_retention"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LOGS_MEMORY_ONLY = "logs_in_memory_only"
        private const val KEY_API_TOKEN = "api_token"
        private const val KEY_VIEWER_PASSWORD = "viewer_password"
        private const val KEY_BATTERY_GUARD_ENABLED = "battery_guard_enabled"
        private const val KEY_BATTERY_GUARD_MIN_PCT = "battery_guard_min_pct"
        private const val KEY_BATTERY_GUARD_MAX_TEMP = "battery_guard_max_temp"
        private const val KEY_BATTERY_GUARD_ACTION = "battery_guard_action"
        private const val KEY_TERMINAL_THEME = "terminal_theme"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_AUTO_MOUNT = "auto_mount"
        private const val KEY_AUTO_START_SSH = "auto_start_ssh"
        private const val KEY_BIND_SDCARD = "bind_sdcard"
        private const val KEY_WAKELOCK = "wakelock"
        private const val KEY_WIFILOCK = "wifilock"
        private const val KEY_THERMAL_LIMIT = "thermal_limit"
        private const val KEY_CF_TOKEN = "cf_token"
        private const val KEY_TUNNEL_TARGET = "tunnel_target"
        private const val KEY_WAS_RUNNING = "was_running"
        private const val KEY_CUSTOM_ROOTFS_URL = "custom_rootfs_url"

        private const val PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        private val random = SecureRandom()

        fun generateStrongPassword(length: Int = 14): String {
            return buildString(length) {
                repeat(length) {
                    append(PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)])
                }
            }
        }

        fun generateApiToken(): String {
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            return "pvps_" + bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
