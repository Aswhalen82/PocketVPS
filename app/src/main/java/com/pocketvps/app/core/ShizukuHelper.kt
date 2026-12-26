package com.pocketvps.app.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.pocketvps.app.model.ShellResult
import com.pocketvps.app.model.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

/**
 * Integrates with Shizuku to apply the Android 12+ Phantom Process Killer fix
 * in 1 tap, plus provides copyable ADB Wireless Debugging commands as fallback.
 */
object ShizukuHelper {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val REQUEST_CODE_SHIZUKU = 4201

    val PHANTOM_FIX_COMMANDS = listOf(
        "device_config set_sync_disabled_for_tests persistent",
        "device_config put activity_manager max_phantom_processes 2147483647",
        "settings put global settings_enable_monitor_phantom_procs false",
    )

    val ADB_COMMAND_TEXT: String = PHANTOM_FIX_COMMANDS.joinToString("\n") { "adb shell \"$it\"" }

    fun isPhantomKillerRelevant(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun checkStatus(context: Context): ShizukuStatus {
        val installed = runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)

        if (!installed) {
            return ShizukuStatus(
                installed = false,
                running = false,
                permissionGranted = false,
                message = "Shizuku belum terpasang (bisa pakai ADB manual di bawah)",
            )
        }

        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!running) {
            return ShizukuStatus(
                installed = true,
                running = false,
                permissionGranted = false,
                message = "Shizuku terpasang tapi belum berjalan (aktifkan via Wireless Debugging)",
            )
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        return ShizukuStatus(
            installed = true,
            running = true,
            permissionGranted = granted,
            message = if (granted) {
                "Shizuku aktif & diizinkan — siap 1-Tap Fix!"
            } else {
                "Shizuku aktif — tekan Izinkan Shizuku dulu"
            },
        )
    }

    fun requestPermission(): Boolean {
        return runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    suspend fun applyPhantomProcessFix(onLine: (String) -> Unit = {}): ShellResult =
        withContext(Dispatchers.IO) {
            val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            if (!running) {
                val msg = "Shizuku belum aktif. Nyalakan Shizuku dulu atau jalankan perintah ADB manual."
                onLine("ERROR: $msg")
                return@withContext ShellResult(-1, "", msg)
            }
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (!granted) {
                val msg = "Izin Shizuku belum diberikan. Tekan 'Izinkan Shizuku' lalu coba lagi."
                onLine("ERROR: $msg")
                return@withContext ShellResult(-1, "", msg)
            }

            val combinedOut = StringBuilder()
            for (cmd in PHANTOM_FIX_COMMANDS) {
                onLine("==> Menjalankan: $cmd")
                val res = execViaShizuku(cmd)
                if (res.combined.isNotBlank()) {
                    combinedOut.append(res.combined).append('\n')
                    res.combined.lineSequence().forEach { onLine(it) }
                }
                if (!res.isSuccess) {
                    onLine("ERROR: Gagal (exit ${res.exitCode}) pada: $cmd")
                    return@withContext res
                }
            }
            onLine("OK: Batas Phantom Process Killer berhasil dimatikan! Restart PRoot bila perlu.")
            ShellResult(0, combinedOut.toString().ifBlank { "OK" }, "")
        }

    private fun execViaShizuku(shellCommand: String): ShellResult {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            val process = method.invoke(
                null,
                arrayOf("/system/bin/sh", "-c", shellCommand),
                null,
                null,
            ) as Process
            val out = process.inputStream.bufferedReader().use { it.readText() }
            val err = process.errorStream.bufferedReader().use { it.readText() }
            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellResult(-1, out, "Timeout menjalankan perintah Shizuku", timedOut = true)
            }
            ShellResult(process.exitValue(), out.trim(), err.trim())
        } catch (e: Throwable) {
            ShellResult(-1, "", e.message ?: "Gagal memanggil Shizuku.newProcess")
        }
    }
}
