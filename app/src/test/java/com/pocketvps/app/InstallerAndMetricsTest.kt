package com.pocketvps.app

import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.core.SystemMonitor
import com.pocketvps.app.model.ConsoleKind
import com.pocketvps.app.service.VpsController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallerAndMetricsTest {

    @Test
    fun buildsAlpineRepositoriesWithMainAndCommunity() {
        val repos = ChrootManager.buildAlpineRepositories("3.25.1", useHttpMirror = true)
        assertTrue(repos.contains("http://dl-cdn.alpinelinux.org/alpine/v3.25/main"))
        assertTrue(repos.contains("http://dl-cdn.alpinelinux.org/alpine/v3.25/community"))
    }

    @Test
    fun apkPrepSnippetEnablesCommunityAndClearsLock() {
        val snippet = ChrootManager.buildApkPrepShellSnippet()
        assertTrue(snippet.contains("/community"))
        assertTrue(snippet.contains("/lib/apk/db/lock"))
        assertTrue(snippet.contains("apk update --no-progress"))
    }

    @Test
    fun parsesSwapFromMeminfo() {
        val sample = """
            MemTotal:        7912340 kB
            SwapTotal:       4194304 kB
            SwapFree:        3145728 kB
        """.trimIndent()
        val (used, total) = SystemMonitor.parseSwapFromMeminfo(sample)
        assertEquals(1024L, used)
        assertEquals(4096L, total)
    }

    @Test
    fun classifiesInstallerConsoleLines() {
        assertEquals(ConsoleKind.STEP, VpsController.classifyConsoleLine("==> [1/4] Memulai"))
        assertEquals(ConsoleKind.OK, VpsController.classifyConsoleLine("OK: Stack Node.js berhasil dipasang!"))
        assertEquals(ConsoleKind.WARN, VpsController.classifyConsoleLine("WARN: apk update gagal, mencoba fallback"))
        assertEquals(ConsoleKind.ERR, VpsController.classifyConsoleLine("ERROR: unable to select packages: npm"))
        assertEquals(ConsoleKind.OUT, VpsController.classifyConsoleLine("(1/12) Installing nodejs (26.15.1-r0)"))
    }

    @Test
    fun chrootExecCommandUsesBinShDirectly() {
        val cmd = ChrootManager.buildChrootExecCommand("node -v", "/data/local/pocketvps/rootfs")
        assertTrue(cmd.contains("chroot \"\$ROOTFS\" /bin/sh -c"))
        assertTrue(cmd.contains("unset LD_PRELOAD LD_LIBRARY_PATH"))
        assertTrue(!cmd.contains("/bin/env"))
    }
}
