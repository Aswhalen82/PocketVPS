package com.pocketvps.app

import com.pocketvps.app.core.RootShell
import org.junit.Assert.assertEquals
import org.junit.Test

class RootShellTest {

    @Test
    fun quotesSingleQuotesSafely() {
        assertEquals("'hello world'", RootShell.shellQuote("hello world"))
        assertEquals("'it'\\''s safe'", RootShell.shellQuote("it's safe"))
        assertEquals("'$(rm -rf /)'", RootShell.shellQuote("$(rm -rf /)"))
    }

    @Test
    fun normalizesChrootPathsAgainstTraversal() {
        assertEquals("/", RootShell.normalizeChrootPath("/"))
        assertEquals("/", RootShell.normalizeChrootPath("../../../../"))
        assertEquals("/etc/passwd", RootShell.normalizeChrootPath("/root/../../etc/passwd"))
        assertEquals("/var/www/html/index.html", RootShell.normalizeChrootPath("var/www/./html/index.html"))
        assertEquals("/root", RootShell.normalizeChrootPath("/root/"))
    }
}
