package com.pocketvps.app

import com.pocketvps.app.core.AnsiParser
import com.pocketvps.app.core.VpsToolboxManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V12FeaturesTest {

    @Test
    fun stripsAnsiEscapeCodesAndWindowTitles() {
        val raw = "\u001B]0;root@pocketvps\u0007\u001B[1;32mroot@vps\u001B[0m:\u001B[34m~\u001B[0m# ls\u001B[K"
        assertEquals("root@vps:~# ls", AnsiParser.stripAnsi(raw))
    }

    @Test
    fun parsesAnsiSgrIntoAnnotatedStringWithoutRawEscapes() {
        val raw = "\u001B[1;32mOK\u001B[0m: \u001B[31mERR\u001B[0m"
        val annotated = AnsiParser.toAnnotatedString(raw)
        assertEquals("OK: ERR", annotated.text)
        assertTrue(annotated.spanStyles.isNotEmpty())
    }

    @Test
    fun parsesCrontabEntriesAndRebootRules() {
        val raw = """
            # komentar
            */5 * * * * curl -s http://127.0.0.1:8081/ping
            @reboot /etc/pocketvps/services.sh
            0 3 * * * rm -rf /tmp/pocketvps_*
            baris_tidak_valid
        """.trimIndent()
        val jobs = VpsToolboxManager.parseCrontab(raw)
        assertEquals(3, jobs.size)
        assertEquals("*/5 * * * *", jobs[0].schedule)
        assertEquals("curl -s http://127.0.0.1:8081/ping", jobs[0].command)
        assertEquals("@reboot", jobs[1].schedule)
        assertEquals("/etc/pocketvps/services.sh", jobs[1].command)
        assertEquals("0 3 * * *", jobs[2].schedule)
    }

    @Test
    fun parsesListeningPortsFromSsAndProcNetTcpHex() {
        val ssOut = """
            tcp   LISTEN 0      128    0.0.0.0:2222   0.0.0.0:*   users:(("sshd",pid=412,fd=3))
            tcp   LISTEN 0      50     0.0.0.0:8080   0.0.0.0:*   users:(("app_process",pid=100,fd=5))
            tcphex 0 0 0 0100007F:1F91 -
        """.trimIndent()
        val ports = VpsToolboxManager.parseListeningPorts(ssOut)
        assertEquals(3, ports.size)
        assertEquals("2222", ports[0].port)
        assertEquals("sshd", ports[0].process)
        assertEquals("8080", ports[1].port)
        assertEquals("8081", ports[2].port)
        assertEquals("127.0.0.1:8081", ports[2].address)
    }

    @Test
    fun parsesPsAuxAndCompactPsFormats() {
        val psAux = """
            root   412  0.1  0.4  1234  567 ?  Ss  12:00  0:00 /usr/sbin/sshd
            root   889  1.2  3.5  9876 4321 ?  Sl  12:01  0:05 node index.js
        """.trimIndent()
        val list1 = VpsToolboxManager.parseProcessList(psAux)
        assertEquals(2, list1.size)
        assertEquals(412, list1[0].pid)
        assertEquals("0.4%", list1[0].mem)
        assertEquals("/usr/sbin/sshd", list1[0].command)
        assertEquals("node index.js", list1[1].command)

        val compact = "901 root 0.5 2.1 nginx: master process"
        val list2 = VpsToolboxManager.parseProcessList(compact)
        assertEquals(1, list2.size)
        assertEquals(901, list2[0].pid)
        assertEquals("2.1%", list2[0].mem)
        assertEquals("nginx: master process", list2[0].command)
    }
}
