package net.antibs.client.vk

import net.antibs.client.engine.QwdttEngine
import net.antibs.client.engine.QwdttOptions
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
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
class MaxTurnTest {
    @Test fun frameHeaderAndMsgpackRoundTrip() {
        val payload = linkedMapOf<String, Any?>("token" to "t".repeat(40), "interactive" to true, "chatsCount" to 0,
            "userAgent" to mapOf("deviceType" to "WEB", "big" to 300L, "neg" to -5L), "none" to null)
        val frame = MaxFrames.encode(0x0102, MaxTurn.OP_LOGIN, payload)
        assertEquals(10, frame[0].toInt())
        assertEquals(0, frame[1].toInt())
        assertEquals(0x01, frame[2].toInt()); assertEquals(0x02, frame[3].toInt())
        assertEquals(0, frame[4].toInt()); assertEquals(19, frame[5].toInt())
        assertEquals(0, frame[6].toInt())
        val len = ((frame[7].toInt() and 0xff) shl 16) or ((frame[8].toInt() and 0xff) shl 8) or (frame[9].toInt() and 0xff)
        assertEquals(frame.size - 10, len)
        val back = MaxFrames.decode(frame)
        assertEquals(0x0102, back.seq); assertEquals(19, back.opcode); assertEquals(0, back.cmd)
        assertEquals("t".repeat(40), back.payload["token"])
        assertEquals(true, back.payload["interactive"])
        assertEquals(0L, back.payload["chatsCount"])
        @Suppress("UNCHECKED_CAST") val ua = back.payload["userAgent"] as Map<String, Any?>
        assertEquals("WEB", ua["deviceType"]); assertEquals(300L, ua["big"]); assertEquals(-5L, ua["neg"])
        assertTrue(back.payload.containsKey("none"))
    }

    @Test fun errorFrameDecodesAndLz4LiteralBlock() {
        // cmd=3 error reply: {"error":"login.token"}
        val body = byteArrayOf(0x81.toByte(), 0xa5.toByte()) + "error".toByteArray() + byteArrayOf(0xab.toByte()) + "login.token".toByteArray()
        val f = byteArrayOf(10, 3, 0, 2, 0, 19, 0, 0, 0, body.size.toByte()) + body
        val d = MaxFrames.decode(f)
        assertEquals(3, d.cmd); assertEquals("login.token", d.payload["error"])
        assertTrue(MaxTurn.frameError("login.token") is MaxSessionExpired)
        assertFalse(MaxTurn.frameError("call.limit") is MaxSessionExpired)
        // LZ4 block: one literal run "abcd" + match offset 4 len 4 → "abcdabcd"
        val lz = byteArrayOf(0x40, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 'd'.code.toByte(), 4, 0)
        // token 0x40: 4 literals, match length nibble 0 → +4
        assertArrayEquals("abcdabcd".toByteArray(), MaxFrames.lz4Block(lz, 16, 1024))
    }

    @Test fun turnFromConversationParams() {
        val r = JSONObject("""{"turn_server":{"username":"u1","credential":"p1","urls":["turn:1.2.3.4:3478?transport=udp","stun:x"]}}""")
        val c = MaxTurn.turnFromParams(r)!!
        assertEquals("u1", c.user); assertEquals("p1", c.pass); assertEquals(listOf("turn:1.2.3.4:3478?transport=udp"), c.urls)
        val ice = JSONObject("""{"iceServers":[{"urls":"stun:a"},{"username":"u2","password":"p2","urls":"turn:5.6.7.8:443"}]}""")
        assertEquals("u2", MaxTurn.turnFromParams(ice)!!.user)
        assertNull(MaxTurn.turnFromParams(JSONObject("""{"turn_server":{"username":"","credential":"x","urls":["turn:a"]}}""")))
    }

    @Test fun callsErrors() {
        assertNull(MaxTurn.callsError("auth.anonymLogin", JSONObject("""{"session_key":"k"}""")))
        assertTrue(MaxTurn.callsError("vchat.getConversationParams", JSONObject("""{"error":{"error_code":300,"error_msg":"conversation.not.found"}}""")) is MaxTurn.CallGone)
        assertTrue(MaxTurn.callsError("vchat.getConversationParams", JSONObject("""{"error_code":"951"}""")) is MaxTurn.CallGone)
        assertTrue(MaxTurn.callsError("vchat.startConversation", JSONObject("""{"error_code":1114,"error_msg":"x"}""")) is IllegalStateException)
        assertEquals("12345678-1234-1234-1234-123456789012",
            MaxTurn.conversationIdFrom(JSONObject("""{"id":"12345678-1234-1234-1234-123456789012"}""")))
    }

    @Test fun sessionParseCapturesTokenAndDevice() {
        val s = MaxLoginParse.parseSession("""{"token":"${"a".repeat(40)}","device":"dev-1234","url":"https://web.max.ru/-6812345"}""")!!
        assertEquals("a".repeat(40), s.token); assertEquals("dev-1234", s.device)
        assertEquals("-6812345", MaxLoginParse.groupIdFromUrl(s.url))
        assertEquals("777", MaxLoginParse.groupIdFromUrl("https://web.max.ru/chats/777"))
        assertEquals("", MaxLoginParse.groupIdFromUrl("https://web.max.ru/settings"))
        assertNull(MaxLoginParse.parseSession("{}"))
        assertNull(MaxLoginParse.parseSession("""{"token":"short"}"""))
        assertNull(MaxLoginParse.parseSession("""{"token":"${"b".repeat(40)}","device":"has space"}""")!!.device)
        assertEquals("""{"a":1}""", MaxAuthActivity.unescapeJs("\"{\\\"a\\\":1}\""))
    }

    @Test fun maxAuthModeEngineCommand() {
        assertEquals(QwdttOptions.AUTH_MAX, QwdttOptions.normalizeAuth("MAX"))
        assertEquals("MAX", QwdttOptions.authLabel("max"))
        assertTrue(QwdttOptions.selfCall("max")); assertFalse(QwdttOptions.selfCall("account"))
        assertEquals(18, QwdttOptions.effectiveWorkers(9, 20, "max"))
        val cmd = QwdttEngine.commandArgs("/bin/q", "1.2.3.4:56000", emptyList(), 18, 9000, "dev", "pw",
            "doh-yandex", "video", false, "max", "/tmp/teams.json")
        assertEquals("max", cmd[cmd.indexOf("-vk-auth") + 1])
        assertEquals(QwdttOptions.MAX_PLACEHOLDER, cmd[cmd.indexOf("-vk") + 1])
        assertFalse(cmd.contains("-teams-cache"))
        assertEquals(18, QwdttEngine.workersFor(18, 1, account = false, teams = true))
    }

    @Test fun stdinLineNeverLeaksIntoLog() {
        val line = VkAccountTurn.encodeStdin("maxcall", VkTurnCreds("user-secret-value-1234567890", "pass-secret-value-1234567890", listOf("turn:1.2.3.4:3478")))
        val red = QwdttEngine.redactLog(line)
        assertFalse(red.contains("secret")); assertFalse(red.contains(line.substringAfterLast('|')))
    }
}
