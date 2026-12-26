package com.pocketvps.app

import com.pocketvps.app.core.ProotRuntime
import com.pocketvps.app.model.RuntimeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ProotRuntimeTest {

    @Test
    fun resolvesEffectiveRuntimeForAllModes() {
        assertEquals("root", ProotRuntime.resolveEffectiveRuntime(RuntimeMode.AUTO, rootAvailable = true, prootAvailable = true))
        assertEquals("proot", ProotRuntime.resolveEffectiveRuntime(RuntimeMode.AUTO, rootAvailable = false, prootAvailable = true))
        assertEquals("root", ProotRuntime.resolveEffectiveRuntime(RuntimeMode.AUTO, rootAvailable = false, prootAvailable = false))
        assertEquals("proot", ProotRuntime.resolveEffectiveRuntime(RuntimeMode.NON_ROOT_PROOT, rootAvailable = true, prootAvailable = true))
        assertEquals("root", ProotRuntime.resolveEffectiveRuntime(RuntimeMode.ROOT_CHROOT, rootAvailable = false, prootAvailable = true))
    }

    @Test
    fun clampsPrivilegedSshPortInProotModeOnly() {
        assertEquals(2222, ProotRuntime.effectiveSshPortForMode(22, isProot = true))
        assertEquals(2222, ProotRuntime.effectiveSshPortForMode(80, isProot = true))
        assertEquals(8022, ProotRuntime.effectiveSshPortForMode(8022, isProot = true))
        assertEquals(22, ProotRuntime.effectiveSshPortForMode(22, isProot = false))
    }

    @Test
    fun rejectsTarSlipTraversalPaths() {
        val root = File(System.getProperty("java.io.tmpdir"), "pvps_test_root")
        root.mkdirs()
        try {
            val canon = root.canonicalPath
            assertNotNull(ProotRuntime.safeResolveChild(root, canon, "etc/os-release"))
            assertNotNull(ProotRuntime.safeResolveChild(root, canon, "bin/busybox"))
            assertNull(ProotRuntime.safeResolveChild(root, canon, "../escape"))
            assertNull(ProotRuntime.safeResolveChild(root, canon, "etc/../../escape"))
            assertNull(ProotRuntime.safeResolveChild(root, canon, ""))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun parsesRuntimeModeIdsSafely() {
        assertEquals(RuntimeMode.AUTO, RuntimeMode.fromId("auto"))
        assertEquals(RuntimeMode.ROOT_CHROOT, RuntimeMode.fromId("root"))
        assertEquals(RuntimeMode.NON_ROOT_PROOT, RuntimeMode.fromId("proot"))
        assertEquals(RuntimeMode.AUTO, RuntimeMode.fromId("unknown"))
        assertEquals(RuntimeMode.AUTO, RuntimeMode.fromId(null))
    }
}
