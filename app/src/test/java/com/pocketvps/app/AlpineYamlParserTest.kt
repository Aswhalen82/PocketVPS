package com.pocketvps.app

import com.pocketvps.app.core.ChrootManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AlpineYamlParserTest {

    @Test
    fun parsesAlpineMiniRootfsEntry() {
        val sample = """
            ---
            -
              title: "Raspberry Pi"
              branch: v3.25
              arch: aarch64
              version: 3.25.1
              flavor: alpine-rpi
              file: alpine-rpi-3.25.1-aarch64.tar.gz
              size: 88518422
              sha256: deadbeef
            -
              title: "Mini root filesystem"
              branch: v3.25
              arch: aarch64
              version: 3.25.1
              flavor: alpine-minirootfs
              file: alpine-minirootfs-3.25.1-aarch64.tar.gz
              size: 4048131
              sha256: ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964
            -
              title: "Netboot"
              flavor: alpine-netboot
              file: alpine-netboot-3.25.1-aarch64.tar.gz
        """.trimIndent()

        val info = ChrootManager.parseAlpineMiniRootfsYaml(sample, "aarch64")
        assertNotNull(info)
        assertEquals("3.25.1", info!!.version)
        assertEquals("alpine-minirootfs-3.25.1-aarch64.tar.gz", info.fileName)
        assertEquals(4048131L, info.sizeBytes)
        assertEquals("ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964", info.sha256)
        assertEquals(
            "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.25.1-aarch64.tar.gz",
            info.downloadUrl,
        )
    }

    @Test
    fun mapsAndroidAbisToAlpineArches() {
        assertEquals("aarch64", ChrootManager.mapAbiToAlpineArch("arm64-v8a"))
        assertEquals("armv7", ChrootManager.mapAbiToAlpineArch("armeabi-v7a"))
        assertEquals("x86_64", ChrootManager.mapAbiToAlpineArch("x86_64"))
        assertEquals("x86", ChrootManager.mapAbiToAlpineArch("x86"))
    }
}
