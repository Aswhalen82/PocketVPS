package com.pocketvps.app

import com.pocketvps.app.core.AppDeployManager
import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.model.AppType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MultiDistroAndDeployTest {

    @Test
    fun parsesLatestUbuntu2404Arm64FromSha256Sums() {
        val sums = """
            7b2dced6dd56ad5e4a813fa25c8de307b655fdabc6ea9213175a92c48dabb048 *ubuntu-base-24.04.3-base-arm64.tar.gz
            a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2 *ubuntu-base-24.04.5-base-arm64.tar.gz
            e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86 *ubuntu-base-24.04.5-base-amd64.tar.gz
        """.trimIndent()
        val info = ChrootManager.parseUbuntuBaseSha256Sums(sums, "arm64")
        assertNotNull(info)
        assertEquals("24.04.5", info!!.version)
        assertEquals("ubuntu-base-24.04.5-base-arm64.tar.gz", info.fileName)
        assertEquals("a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2", info.sha256)
    }

    @Test
    fun parsesLatestLxcTimestampAndSha256() {
        val html = """
            <a href="20261222_05:45/">20261222_05:45/</a>
            <a href="20261224_05:45/">20261224_05:45/</a>
        """.trimIndent()
        assertEquals("20261224_05:45", ChrootManager.parseLatestLxcTimestamp(html))
        val sums = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef  rootfs.tar.xz"
        assertEquals(
            "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
            ChrootManager.parseGenericSha256Sums(sums, "rootfs.tar.xz"),
        )
    }

    @Test
    fun slugifiesAndParsesDeployedAppsJson() {
        assertEquals("bot-wa-ku", AppDeployManager.slugify("Bot WA Ku!!"))
        assertEquals("my-site-123", AppDeployManager.slugify("  My/Site 123  "))
        val json = """
            [
              {
                "slug": "bot-wa",
                "name": "Bot WA",
                "type": "node",
                "sourceKind": "git",
                "repoUrl": "https://github.com/u/r.git",
                "branch": "main",
                "port": 0,
                "path": "/var/www/apps/bot-wa"
              }
            ]
        """.trimIndent()
        val apps = AppDeployManager.parseAppsJson(json)
        assertEquals(1, apps.size)
        assertEquals("bot-wa", apps[0].slug)
        assertEquals(AppType.NODE, apps[0].type)
        assertEquals("git", apps[0].sourceKind)
    }
}
