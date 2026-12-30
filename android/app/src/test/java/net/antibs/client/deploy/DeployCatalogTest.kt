package net.antibs.client.deploy

import net.antibs.client.engine.QwdttEngine
import net.antibs.client.engine.QwdttPing
import net.antibs.client.data.QwdttProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployCatalogTest {
    @Test fun officialPinsArePresent() {
        assertEquals(listOf(DeployKind.WdttPanel), DeployKind.entries.toList())
        assertTrue(DeployCatalog.panelInstaller.unpinnedFollowUp.isNotBlank())
        assertEquals(64, DeployCatalog.panelInstaller.sha256.length)
        assertEquals(DeployCatalog.panelInstaller, DeployCatalog.artifact(DeployKind.WdttPanel))
    }

    @Test fun removedDeployItemsInSavedStateAreIgnored() {
        assertEquals(DeployKind.WdttPanel, DeployKind.parse("WdttPanel"))
        assertEquals(null, DeployKind.parse("Qwdtt"))
        assertEquals(null, DeployKind.parse("WdttPlus"))
        assertEquals(null, DeployKind.parse(null))
    }

    @Test fun sha256() {
        val bytes = "hello".toByteArray()
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", DeployDownload.sha256(bytes))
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
