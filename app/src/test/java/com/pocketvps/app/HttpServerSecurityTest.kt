package com.pocketvps.app

import com.pocketvps.app.core.TunnelManager
import com.pocketvps.app.server.AdminHttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpServerSecurityTest {

    @Test
    fun constantTimeEqualsWorks() {
        assertTrue(AdminHttpServer.constantTimeEquals("Sup3rS3cret!", "Sup3rS3cret!"))
        assertFalse(AdminHttpServer.constantTimeEquals("Sup3rS3cret!", "Sup3rS3cret?"))
        assertFalse(AdminHttpServer.constantTimeEquals("", "a"))
    }

    @Test
    fun parsesQueryParametersWithDecoding() {
        val map = AdminHttpServer.parseQuery("path=%2Fvar%2Fwww%2Fhtml&mode=chroot")
        assertEquals("/var/www/html", map["path"])
        assertEquals("chroot", map["mode"])
    }

    @Test
    fun parsesCloudflaredQuickTunnelUrl() {
        val line = "2026-12-25T03:00:00Z INF |  https://quiet-river-42.trycloudflare.com  |"
        assertEquals("https://quiet-river-42.trycloudflare.com", TunnelManager.parseTryCloudflareUrl(line))
        assertEquals(null, TunnelManager.parseTryCloudflareUrl("starting tunnel..."))
    }
}
