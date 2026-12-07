package net.antibs.client.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QwdttHashCheckTest {
    private val h = "d8NoGp4EabcdefghijKLMN"

    @Test fun parsesCoreLinesInRussian() {
        val ok = QwdttHashCheck.parseLine("2026/12/08 00:40:01.123 HASH_CHECK|1|$h|ok|TURN urls=2")!!
        assertEquals(QwdttHashCheck.Status.OK, ok.status); assertEquals("рабочий", ok.label); assertEquals("TURN выдан, адресов: 2", ok.reason)
        val dead = QwdttHashCheck.parseLine("HASH_CHECK|2|$h|dead|Звонок не найден или закрыт")!!
        assertEquals("звонок завершён/не найден", dead.label)
        val auth = QwdttHashCheck.parseLine("HASH_CHECK|3|$h|error|VK account TURN creds unavailable for link d8NoGp4E...: join")!!
        assertEquals(QwdttHashCheck.Status.AUTH, auth.status); assertEquals("ошибка авторизации", auth.label)
        assertEquals(QwdttHashCheck.Status.CAPTCHA, QwdttHashCheck.parseLine("HASH_CHECK|4|$h|captcha|VK просит капчу")!!.status)
        assertEquals(QwdttHashCheck.Status.NETWORK, QwdttHashCheck.parseLine("HASH_CHECK|5|$h|network|Сетевая ошибка")!!.status)
        assertNull(QwdttHashCheck.parseLine("HASH_CHECK_START|1|$h"))
        assertNull(QwdttHashCheck.parseLine("[STREAM 1] something"))
    }

    @Test fun reasonsAreScrubbedAndHashShortened() {
        val r = QwdttHashCheck.parseLine("HASH_CHECK|1|$h|error|boom token=abcdefghijklmnopqrstuvwxyz0123456789 end")!!
        assertFalse(r.reason.contains("abcdefghijklmnopqrstuvwxyz0123456789"))
        assertEquals("d8NoGp4E…KLMN", r.short)
    }

    @Test fun collectsFieldAndSubscriptionWithoutDuplicates() {
        val list = QwdttHashCheck.collect("$h, https://vk.com/call/join/ZIq_vjYPabcdefghij ;$h", listOf("ZIq_vjYPabcdefghij", "Other_hash_1234567"))
        assertEquals(listOf(h, "ZIq_vjYPabcdefghij", "Other_hash_1234567"), list)
    }

    @Test fun argsFollowAuthMode() {
        val teams = QwdttHashCheck.args("/b", listOf(h), "teams", "doh-yandex", "dev")
        assertTrue(teams.contains("-check-hashes"))
        assertEquals("anonymous", teams[teams.indexOf("-vk-auth") + 1])
        assertEquals(h, teams[teams.indexOf("-vk") + 1])
        val acc = QwdttHashCheck.args("/b", listOf(h), "account", "doh-yandex", "dev")
        assertEquals("account", acc[acc.indexOf("-vk-auth") + 1])
    }

    @Test fun generateHashHelpers() {
        val v = net.antibs.client.vk.VkHash
        assertEquals("a1234567890123456,b1234567890123456", v.appendToField("a1234567890123456", "b1234567890123456"))
        assertEquals("a1234567890123456", v.appendToField(" a1234567890123456 ,", "a1234567890123456"))
        assertEquals("b1234567890123456", v.appendToField("", "b1234567890123456"))
        assertTrue(v.friendlyStartError("VK API 5: User authorization failed").contains("войдите"))
        assertTrue(v.friendlyStartError("VK API 15: Access denied").contains("прав"))
        assertEquals("Не удалось создать звонок VK", v.friendlyStartError("HTTP 500"))
        val parsed = v.parseStartResponse("""{"response":{"join_link":"https://vk.com/call/join/ZIq_vjYPabcdefghij","call_id":"77"}}""")
        assertEquals("ZIq_vjYPabcdefghij", parsed.hash); assertEquals("77", parsed.callId)
    }
}
