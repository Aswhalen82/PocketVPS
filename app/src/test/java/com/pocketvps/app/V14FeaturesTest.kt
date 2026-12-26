package com.pocketvps.app

import com.pocketvps.app.core.AppDeployManager
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.core.ProcessSupervisor
import com.pocketvps.app.core.ProotRuntime
import com.pocketvps.app.core.ShizukuHelper
import com.pocketvps.app.core.VpsToolboxManager
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.model.AppType
import com.pocketvps.app.model.ContainerInfo
import com.pocketvps.app.model.DeployedApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class V14FeaturesTest {

    @Test
    fun maskSecrets_redactsTokensPasswordsJwtAndPrivateKeys() {
        val raw = buildString {
            append("Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdef123456\n")
            append("gh_token=ghp_1234567890abcdefghijklmnop\n")
            append("password=SuperSecretPass123\n")
            append("CF_TOKEN: my-cf-token-value\n")
            append("-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA\n-----END RSA PRIVATE KEY-----\n")
            append("normal line ok")
        }
        val masked = LogStore.maskSecrets(raw)
        assertFalse(masked.contains("SuperSecretPass123"))
        assertFalse(masked.contains("ghp_1234567890abcdefghijklmnop"))
        assertFalse(masked.contains("my-cf-token-value"))
        assertFalse(masked.contains("MIIEowIBAAKCAQEA"))
        assertFalse(masked.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
        assertTrue(masked.contains("[REDACTED_PRIVATE_KEY]"))
        assertTrue(masked.contains("[REDACTED]"))
        assertTrue(masked.contains("normal line ok"))
    }

    @Test
    fun logStore_memoryOnlySkipsDiskWrite() {
        val tmpDir = Files.createTempDirectory("pvps-log-test").toFile()
        try {
            val logFile = File(tmpDir, "pocketvps.log")
            val store = LogStore(logFile = logFile, memoryOnly = true)
            store.info("Test", "token=abc123456")
            store.flushToDisk()
            assertFalse("Memory-only mode must not create disk log file", logFile.exists())
            assertTrue(store.logs.value.first().message.contains("[REDACTED]"))

            store.setMemoryOnlyMode(false)
            store.ok("Test", "hello disk")
            store.flushToDisk()
            assertTrue(logFile.exists())
            assertTrue(logFile.readText().contains("hello disk"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun containerPaths_keepDefaultLegacyAndIsolateCustom() {
        val base = File("/tmp/pvps-files")
        assertEquals("default", ProotRuntime.sanitizeContainerId("   "))
        assertEquals("bot-wa-2", ProotRuntime.sanitizeContainerId("Bot WA #2!"))

        assertEquals(File(base, "proot-rootfs"), ProotRuntime.resolveProotRootfsDir(base, "default"))
        assertEquals(File(base, "proot-l2s"), ProotRuntime.resolveProotL2sDir(base, "default"))
        assertEquals(File(base, "proot-containers/ubuntu"), ProotRuntime.resolveProotRootfsDir(base, "ubuntu"))
        assertEquals(File(base, "proot-containers/ubuntu-l2s"), ProotRuntime.resolveProotL2sDir(base, "ubuntu"))

        assertEquals(ChrootManager.ROOTFS_DIR, ChrootManager.resolveRootRootfsDir("default"))
        assertEquals("${ChrootManager.BASE_DIR}/containers/dev", ChrootManager.resolveRootRootfsDir("Dev"))
    }

    @Test
    fun containerRegistry_roundTripsAndEnsuresDefault() {
        val serialized = ChrootManager.serializeContainersJson(
            listOf(
                ContainerInfo(id = "bot-wa", name = "Bot WA", runtime = "proot", distro = "Alpine", sizeMb = 120),
            ),
        )
        val parsed = ChrootManager.parseContainersJson(serialized, "proot")
        assertEquals(2, parsed.size)
        assertTrue(parsed.any { it.id == "default" })
        assertTrue(parsed.any { it.id == "bot-wa" && it.name == "Bot WA" && it.sizeMb == 120L })
    }

    @Test
    fun supervisor_computesExponentialBackoffAndOrdersApps() {
        assertEquals(5_000L, ProcessSupervisor.computeBackoffMs(1))
        assertEquals(10_000L, ProcessSupervisor.computeBackoffMs(2))
        assertEquals(20_000L, ProcessSupervisor.computeBackoffMs(3))
        assertEquals(40_000L, ProcessSupervisor.computeBackoffMs(4))
        assertEquals(60_000L, ProcessSupervisor.computeBackoffMs(5))
        assertEquals(60_000L, ProcessSupervisor.computeBackoffMs(20))

        val a = DeployedApp("db", "DB", AppType.NODE, "git", autoRestart = true, startOrder = 1, createdAt = 2)
        val b = DeployedApp("bot", "Bot", AppType.NODE, "git", autoRestart = true, startOrder = 5, createdAt = 1)
        val c = DeployedApp("web", "Web", AppType.STATIC, "file", autoRestart = true, startOrder = 2, manuallyStopped = true, createdAt = 1)
        val d = DeployedApp("off", "Off", AppType.PYTHON, "git", autoRestart = false, startOrder = 1, createdAt = 1)

        val ordered = ProcessSupervisor.orderAppsForStart(listOf(b, c, a, d))
        assertEquals(listOf("off", "db", "web", "bot"), ordered.map { it.slug })

        val toRestart = ProcessSupervisor.selectAppsToRestart(
            apps = ordered,
            manualStops = emptySet(),
            trackers = mapOf("db" to ProcessSupervisor.RestartTracker(attempts = 1, nextEligibleMs = 10_000L)),
            nowMs = 5_000L,
        )
        assertEquals(listOf("bot"), toRestart.map { it.slug })

        val json = """
            [{"slug":"bot","name":"Bot","type":"node","autoRestart":true,"startOrder":3,"manuallyStopped":true}]
        """.trimIndent()
        val parsed = AppDeployManager.parseAppsJson(json)
        assertEquals(1, parsed.size)
        assertTrue(parsed[0].autoRestart)
        assertEquals(3, parsed[0].startOrder)
        assertTrue(parsed[0].manuallyStopped)
    }

    @Test
    fun backupScheduleAndRetention_behaveCorrectly() {
        val now = 100L * VpsToolboxManager.DAY_MS
        assertFalse(VpsToolboxManager.isBackupDue("off", 0L, now))
        assertTrue(VpsToolboxManager.isBackupDue("daily", 0L, now))
        assertFalse(VpsToolboxManager.isBackupDue("daily", now - (12L * 3600L * 1000L), now))
        assertTrue(VpsToolboxManager.isBackupDue("daily", now - VpsToolboxManager.DAY_MS, now))
        assertFalse(VpsToolboxManager.isBackupDue("weekly", now - (3L * VpsToolboxManager.DAY_MS), now))
        assertTrue(VpsToolboxManager.isBackupDue("weekly", now - VpsToolboxManager.WEEK_MS, now))

        val tmp = Files.createTempDirectory("pvps-backup-test").toFile()
        try {
            val files = (1..5).map { i ->
                File(tmp, "pocketvps-backup-2026120$i-000000.tar.gz").apply {
                    writeText("data-$i")
                    setLastModified(i * 10_000L)
                }
            }
            val prune = VpsToolboxManager.selectBackupsToPrune(files, maxKeep = 2)
            assertEquals(3, prune.size)
            assertTrue(prune.none { it.name.contains("20261205") || it.name.contains("20261204") })
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun shizukuCommands_disablePhantomProcessKiller() {
        assertEquals(3, ShizukuHelper.PHANTOM_FIX_COMMANDS.size)
        assertTrue(ShizukuHelper.ADB_COMMAND_TEXT.contains("max_phantom_processes 2147483647"))
        assertTrue(ShizukuHelper.ADB_COMMAND_TEXT.contains("settings_enable_monitor_phantom_procs false"))
    }
}
