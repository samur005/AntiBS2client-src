package net.antibs.client.engine

import net.antibs.client.data.EngineKind
import net.antibs.client.data.SubscriptionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Shape of a Remnawave X subscription whose qwdtt:// lines carry no `hashes` (panel had none).
 * All values are synthetic.
 */
class QwdttSubscriptionNoHashTest {
    private val lines = listOf(
        "vless://00000000-0000-0000-0000-000000000000@v.example.com:443?encryption=none&security=tls&sni=v.example.com&type=tcp#VL",
        "qwdtt://config?name=%F0%9F%87%A9%F0%9F%87%AA+Node+DE+%C2%B7+qWDTT&peer=de.example.com%3A56000&workers=16&port=9000&pass=SYNTH_PASS_1",
        "qwdtt://config?name=NL+qWDTT&peer=nl.example.com%3A56000&workers=16&port=9000&pass=SYNTH_PASS_1",
    )

    @Test fun linksWithoutHashesImportAsQwdtt() {
        val body = Base64.getEncoder().encodeToString(lines.joinToString("\n").toByteArray())
        val sub = SubscriptionParser.parse(body, "s1", "upload=0; download=1; total=9; expire=1900000000", null)!!
        val q = sub.servers.filter { it.engine == EngineKind.QWDTT }.map { it.qwdtt!! }
        assertEquals(2, q.size)
        assertEquals("de.example.com:56000", q[0].peer)
        assertEquals("", q[0].hashes)
        assertEquals(16, q[0].workers)
        assertEquals(9000, q[0].port)
        assertEquals("SYNTH_PASS_1", q[0].password)
        assertTrue(q[0].name.contains("Node DE"))   // '+' decoded as space
    }

    @Test fun hashFallbackOrderIsLinkThenSettingsThenAccount() {
        val p = SubscriptionParser.parse(lines[1], "s", null as String?, null)!!.servers.first().qwdtt!!
        assertTrue(QwdttEngine.hashesOf(p, "", "").isEmpty())
        assertEquals(listOf("acc1", "acc2"), QwdttEngine.hashesOf(p, "", "acc1,acc2"))
        assertEquals(listOf("set1"), QwdttEngine.hashesOf(p, "set1", "acc1"))
        assertEquals(listOf("lnk1"), QwdttEngine.hashesOf(p.copy(hashes = "lnk1"), "set1", "acc1"))
        assertEquals(listOf("acc1"), QwdttPing.hashes(p, "", "acc1"))
    }

    @Test fun accountModeCapsWorkersAndPassesFlags() {
        assertEquals(4, QwdttEngine.workersFor(16, 1, account = true))
        assertEquals(9 * 3, QwdttEngine.workersFor(100, 1, account = false))
        val a = QwdttEngine.commandArgs("b", "de.example.com:56000", listOf("h1"), 4, 9000, "dev", "pw", "yandex", "audio", false, auth = "account", teamsCache = "")
        assertEquals("account", a[a.indexOf("-vk-auth") + 1])
        assertEquals("h1", a[a.indexOf("-vk") + 1])
    }
}
