package net.antibs.client.deploy

import net.antibs.client.engine.QwdttEngine
import net.antibs.client.engine.QwdttPing
import net.antibs.client.data.QwdttProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployCatalogTest {
    @Test fun officialPinsArePresent() {
        assertTrue(DeployCatalog.qwdttApk.url.contains("qwdtt-1.4.5-universal.apk"))
        assertEquals(64, DeployCatalog.qwdttApk.sha256.length)
        assertTrue(DeployCatalog.csqttApk.licenseNote.contains("PolyForm"))
        assertEquals("v4.2.1", DeployCatalog.FREETURN_VERSION)
        assertTrue(DeployCatalog.panelInstaller.unpinnedFollowUp.isNotBlank())
        assertEquals(DeployCatalog.qwdttApk, DeployCatalog.artifact(DeployKind.Qwdtt))
        assertTrue("WDTT_DEPLOY_OK" in DeployCatalog.successMarkers(DeployKind.Qwdtt))
    }

    @Test fun sha256AndLegacyGuard() {
        val bytes = "hello".toByteArray()
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", DeployDownload.sha256(bytes))
        assertFalse(DeployDownload.unsafeLegacyWgServer("normal wdtt0 /etc/wdtt binary".toByteArray()))
        assertTrue(DeployDownload.unsafeLegacyWgServer("writes /etc/wireguard and wg0 only".toByteArray()))
        assertFalse(DeployDownload.unsafeLegacyWgServer("mentions /etc/wireguard but also /etc/wdtt and wdtt0".toByteArray()))
    }

    @Test fun shellQuoteEscapesSingleQuotes() {
        assertEquals("'abc'", SshClient.shellQuote("abc"))
        assertEquals("""'a'"'"'b'""", SshClient.shellQuote("a'b"))
    }

    @Test fun qwdttCommandUsesAccountAuthAndCapsWorkers() {
        val hs = listOf("abcdefghijklmnop")
        val anon = QwdttEngine.commandArgs("bin", "peer:56000", hs, 9, 9000, "dev", "pw", "yandex", "audio", false, auth = "anonymous", teamsCache = "")
        // anonymous VK-calls path is no longer selectable: anything but "account" is VK Teams
        assertEquals("teams", anon[anon.indexOf("-vk-auth") + 1])
        val acc = QwdttEngine.commandArgs("bin", "peer:56000", hs, 4, 9000, "dev", "pw", "yandex", "audio", true, auth = "account", teamsCache = "")
        assertEquals("account", acc[acc.indexOf("-vk-auth") + 1])
        assertTrue("-turn-tcp" in acc)
        assertEquals(4, QwdttEngine.workersFor(16, 2, account = true))
        assertEquals(16, QwdttEngine.workersFor(16, 2, account = false))
        val p = QwdttProfile("n", "p:1", hashes = "h1", password = "pw")
        val ping = QwdttPing.args("b", p, listOf("h1"), "d", "yandex", "audio", false, "account")
        assertEquals("account", ping[ping.indexOf("-vk-auth") + 1])
        val line = QwdttPing.parseLine("VK_AUTH_REQUIRED|synthhashfixture1")
        assertTrue(line is QwdttPing.Line.AuthRequired)
        assertEquals("synthhashfixture1", (line as QwdttPing.Line.AuthRequired).hash)
    }
}
