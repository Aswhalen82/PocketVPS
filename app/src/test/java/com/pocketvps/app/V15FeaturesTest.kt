package com.pocketvps.app

import com.pocketvps.app.core.AnsiParser
import com.pocketvps.app.core.AppUpdater
import com.pocketvps.app.core.BatteryGuard
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.core.OciImagePuller
import com.pocketvps.app.core.TerminalThemes
import com.pocketvps.app.data.LogStore
import com.pocketvps.app.data.VpsPrefs
import com.pocketvps.app.model.RamFit
import com.pocketvps.app.server.AdminHttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V15FeaturesTest {

    @Test
    fun ramEstimates_evaluateFitProperly() {
        assertEquals(RamFit.LOW, ChrootManager.evaluateRamFit(256, 180))
        assertEquals(RamFit.TIGHT, ChrootManager.evaluateRamFit(200, 250))
        assertEquals(RamFit.OK, ChrootManager.evaluateRamFit(128, 512))
        assertEquals(RamFit.OK, ChrootManager.evaluateRamFit(128, 0)) // unknown avail RAM

        assertTrue(ChrootManager.DISTRO_PRESETS.all { it.ramEstimateMb > 0 })
        assertTrue(ChrootManager.PACKAGE_STACKS.all { it.ramEstimateMb > 0 })
    }

    @Test
    fun batteryGuard_triggersAndRecoversWithHysteresis() {
        // Normal
        val normal = BatteryGuard.evaluate(60, false, 35f, true, 15, 45f, BatteryGuard.ACTION_PAUSE_APPS, false)
        assertFalse(normal.active)
        assertEquals("none", normal.action)

        // Low battery discharging triggers pause_apps
        val low = BatteryGuard.evaluate(12, false, 34f, true, 15, 45f, BatteryGuard.ACTION_PAUSE_APPS, false)
        assertTrue(low.active)
        assertEquals(BatteryGuard.ACTION_PAUSE_APPS, low.action)

        // Still inside hysteresis band (18% < 20% = 15 + 5) stays active
        val hold = BatteryGuard.evaluate(18, false, 34f, true, 15, 45f, BatteryGuard.ACTION_PAUSE_APPS, true)
        assertTrue(hold.active)
        assertEquals("none", hold.action)

        // Plugged in & cool recovers
        val rec = BatteryGuard.evaluate(16, true, 34f, true, 15, 45f, BatteryGuard.ACTION_PAUSE_APPS, true)
        assertFalse(rec.active)
        assertEquals("recover", rec.action)

        // Overheat triggers stop_server even when charging
        val hot = BatteryGuard.evaluate(80, true, 46f, true, 15, 45f, BatteryGuard.ACTION_STOP_SERVER, false)
        assertTrue(hot.active)
        assertEquals(BatteryGuard.ACTION_STOP_SERVER, hot.action)
    }

    @Test
    fun appUpdater_parsesReleasesAndComparesSemver() {
        assertTrue(AppUpdater.isNewerVersion("1.4.0", "v1.5.0"))
        assertTrue(AppUpdater.isNewerVersion("1.4.9", "v1.10.0"))
        assertFalse(AppUpdater.isNewerVersion("1.5.0", "v1.5.0"))
        assertFalse(AppUpdater.isNewerVersion("1.6.0", "v1.5.0"))

        val json = """
            {
              "tag_name": "v1.6.0",
              "html_url": "https://github.com/Aswhalen82/PocketVPS/releases/tag/v1.6.0",
              "body": "Rilis uji",
              "assets": [
                {"name": "PocketVPS-v1.6.0-release.apk", "browser_download_url": "https://example.com/app.apk"},
                {"name": "PocketVPS-v1.6.0-release.apk.sha256", "browser_download_url": "https://example.com/app.sha256"}
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseReleaseJson(json, "1.5.0")
        assertTrue(info.updateAvailable)
        assertEquals("PocketVPS-v1.6.0-release.apk", info.apkName)
        assertEquals("https://example.com/app.apk", info.apkDownloadUrl)
        assertEquals("https://example.com/app.sha256", info.sha256Url)

        val sha = AppUpdater.parseExpectedSha256("ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789  app.apk")
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", sha)
    }

    @Test
    fun apiTokenAndViewerRbac_enforceReadOnlyAndMaskTokens() {
        val tok = VpsPrefs.generateApiToken()
        assertTrue(tok.startsWith("pvps_"))
        assertTrue(tok.length >= 37)
        assertFalse(LogStore.maskSecrets("token header $tok").contains(tok))

        assertTrue(AdminHttpServer.isViewerAllowed("GET", "/api/status"))
        assertTrue(AdminHttpServer.isViewerAllowed("GET", "/api/logs"))
        assertTrue(AdminHttpServer.isViewerAllowed("GET", "/api/files"))
        assertTrue(AdminHttpServer.isViewerAllowed("POST", "/api/logout"))

        assertFalse(AdminHttpServer.isViewerAllowed("POST", "/api/terminal"))
        assertFalse(AdminHttpServer.isViewerAllowed("POST", "/api/service"))
        assertFalse(AdminHttpServer.isViewerAllowed("DELETE", "/api/files"))
        assertFalse(AdminHttpServer.isViewerAllowed("GET", "/api/files/download"))
    }

    @Test
    fun ociImagePuller_parsesRefsManifestsAndLayers() {
        val r1 = OciImagePuller.parseImageRef("alpine:3.20")
        assertEquals("registry-1.docker.io", r1.registry)
        assertEquals("library/alpine", r1.repository)
        assertEquals("3.20", r1.tag)

        val r2 = OciImagePuller.parseImageRef("ghcr.io/myorg/mybot:v2")
        assertEquals("ghcr.io", r2.registry)
        assertEquals("myorg/mybot", r2.repository)
        assertEquals("v2", r2.tag)

        val r3 = OciImagePuller.parseImageRef("nginx")
        assertEquals("library/nginx", r3.repository)
        assertEquals("latest", r3.tag)

        assertEquals("arm64", OciImagePuller.mapAbiToOciArch("arm64-v8a"))
        assertEquals("amd64", OciImagePuller.mapAbiToOciArch("x86_64"))

        val indexJson = """
            {
              "manifests": [
                {"digest": "sha256:aaa", "platform": {"os": "linux", "architecture": "amd64"}},
                {"digest": "sha256:bbb", "platform": {"os": "linux", "architecture": "arm64"}}
              ]
            }
        """.trimIndent()
        assertEquals("sha256:bbb", OciImagePuller.selectManifestDigest(indexJson, "arm64"))
        assertNull(OciImagePuller.selectManifestDigest(indexJson, "s390x"))

        val singleJson = """
            {"layers": [{"digest": "sha256:111"}, {"digest": "sha256:222"}]}
        """.trimIndent()
        assertEquals(listOf("sha256:111", "sha256:222"), OciImagePuller.parseLayerDigests(singleJson))
    }

    @Test
    fun terminalSearchAndThemes_workCorrectly() {
        assertEquals("dracula", TerminalThemes.byId("dracula").id)
        assertEquals("obsidian", TerminalThemes.byId("unknown").id)
        assertEquals(4, TerminalThemes.ALL.size)

        val raw = "\u001B[32mOK\u001B[0m server ready; ok done; Ok!"
        assertEquals(3, AnsiParser.countMatches(raw, "ok"))
        assertEquals(0, AnsiParser.countMatches(raw, "   "))

        val annotated = AnsiParser.toAnnotatedString(raw, searchQuery = "ok")
        assertNotNull(annotated)
        assertTrue(annotated.spanStyles.any { it.item.background.alpha > 0f })
    }
}
