package net.antibs.client.engine

import net.antibs.client.data.QwdttProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QwdttOptionsTest {
    @Test fun defaultsAreTeamsVideoYandexDoh() {
        val st = AppState()
        assertEquals("teams", st.qwdttAuth)
        assertEquals("video", st.qwdttObfs)
        assertEquals("doh-yandex", st.qwdttDns)
        assertEquals(9, st.qwdttWorkers)
        assertEquals("doh-yandex", QwdttOptions.goDnsArg(st.qwdttDns, st.qwdttDnsCustom))
    }

    @Test fun authNormalization() {
        assertEquals("teams", QwdttOptions.normalizeAuth(null))
        assertEquals("teams", QwdttOptions.normalizeAuth("anonymous"))
        assertEquals("account", QwdttOptions.normalizeAuth(" Account "))
        assertEquals("VK Teams", QwdttOptions.authLabel("teams"))
        assertEquals("VK аккаунт", QwdttOptions.authLabel("account"))
    }

    @Test fun dnsPresetsMapToGoDnsArg() {
        assertEquals("doh-yandex", QwdttOptions.goDnsArg("doh-yandex"))
        assertEquals("yandex", QwdttOptions.goDnsArg("yandex"))
        assertEquals("doh:https://dns.adguard-dns.com/dns-query", QwdttOptions.goDnsArg("doh-adguard"))
        assertEquals("custom:9.9.9.9,149.112.112.112", QwdttOptions.goDnsArg("quad9"))
        assertEquals("custom:1.2.3.4", QwdttOptions.goDnsArg("custom", "1.2.3.4"))
        assertEquals("doh:https://example.org/dns-query", QwdttOptions.goDnsArg("doh-custom", "https://example.org/dns-query"))
        assertEquals("yandex", QwdttOptions.goDnsArg("custom", ""))
        assertEquals("doh-yandex", QwdttOptions.goDnsArg("doh-custom", ""))
        assertEquals("doh-yandex", QwdttOptions.goDnsArg(""))
    }

    @Test fun callModeNormalization() {
        assertEquals("audio", QwdttOptions.normalizeCall("audio"))
        assertEquals("video", QwdttOptions.normalizeCall("video"))
        assertEquals("video", QwdttOptions.normalizeCall("unified"))
        assertEquals("Голос", QwdttOptions.callLabel("audio"))
        assertEquals("Видео", QwdttOptions.callLabel(""))
    }

    @Test fun streamsRespectLinkAndTeamsStep() {
        // link/profile workers other than the historical 9 win
        assertEquals(27, QwdttOptions.effectiveWorkers(27, 9, "teams"))
        // default 9 → global setting
        assertEquals(36, QwdttOptions.effectiveWorkers(9, 36, "teams"))
        // teams: multiple of 9, 9..54
        assertEquals(18, QwdttOptions.effectiveWorkers(9, 20, "teams"))
        assertEquals(54, QwdttOptions.effectiveWorkers(9, 100, "teams"))
        assertEquals(9, QwdttOptions.effectiveWorkers(9, 3, "teams"))
        assertEquals(20, QwdttOptions.effectiveWorkers(9, 20, "account"))
    }

    @Test fun engineCommandForTeamsUsesPlaceholderAndCache() {
        val a = QwdttEngine.commandArgs("bin", "peer:56000", listOf("vkteams"), 18, 9000, "dev", "pw", "doh-yandex", "video", false, "teams", "/data/teams_creds.json")
        fun v(k: String) = a[a.indexOf(k) + 1]
        assertEquals("teams", v("-vk-auth"))
        assertEquals("vkteams", v("-vk"))
        assertEquals("/data/teams_creds.json", v("-teams-cache"))
        assertEquals("doh-yandex", v("-go-dns"))
        assertEquals("video", v("-obfs"))
        assertEquals("18", v("-n"))
        val acc = QwdttEngine.commandArgs("bin", "peer:56000", listOf("h1"), 4, 9000, "dev", "pw", "yandex", "audio", false, "account", "/data/teams_creds.json")
        assertEquals("account", acc[acc.indexOf("-vk-auth") + 1])
        assertFalse("-teams-cache" in acc)
    }

    @Test fun teamsWorkersNotCappedByPlaceholderHashCount() {
        assertEquals(54, QwdttEngine.workersFor(54, 1, account = false, teams = true))
        assertEquals(27, QwdttEngine.workersFor(54, 1, account = false, teams = false))
    }

    @Test fun pingArgsCarryTeamsAndCallMode() {
        val p = QwdttProfile("n", "p:1", hashes = "", password = "pw")
        val a = QwdttPing.args("b", p, emptyList(), "d", "doh-yandex", "video", false, "teams", "/c/teams_creds.json")
        assertEquals("teams", a[a.indexOf("-vk-auth") + 1])
        assertEquals("vkteams", a[a.indexOf("-vk") + 1])
        assertEquals("/c/teams_creds.json", a[a.indexOf("-teams-cache") + 1])
        assertEquals("video", a[a.indexOf("-obfs") + 1])
        assertTrue("-ping-only" in a)
    }
}
