package net.antibs.client.vk

import org.json.JSONObject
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
class VkRelayLogicTest {

    @Test fun authorizeUrlUsesPublicClientAndImplicitFlow() {
        val url = VkOAuth.authorizeUrl("state-1")
        assertTrue(url.startsWith(VkOAuth.AUTHORIZE))
        assertTrue(url.contains("client_id=${VkOAuth.CLIENT_ID}"))
        assertTrue(url.contains("response_type=token"))
        assertTrue(url.contains("scope=messages"))
        assertTrue(url.contains("state=state-1"))
        assertFalse(url.contains("client_secret", ignoreCase = true))
    }

    @Test fun parseRedirectReadsFragmentWithoutLoggingSecrets() {
        val ok = VkOAuth.parseRedirect(
            "https://oauth.vk.ru/blank.html#access_token=SYNTH_TOKEN_FIXTURE&expires_in=86400&user_id=42&state=s",
        )
        assertTrue(ok is VkOAuth.Redirect.Success)
        ok as VkOAuth.Redirect.Success
        assertEquals("SYNTH_TOKEN_FIXTURE", ok.token.accessToken)
        assertEquals("42", ok.token.userId)
        assertEquals(86400L, ok.token.expiresInSec)
        assertEquals(1_000L + 86400_000L, VkOAuth.expiresAtMs(1_000L, 86400L))
        assertEquals(0L, VkOAuth.expiresAtMs(1_000L, 0L))

        val denied = VkOAuth.parseRedirect("https://oauth.vk.ru/blank.html#error=access_denied&error_description=user")
        assertTrue(denied is VkOAuth.Redirect.Denied)
        assertEquals(VkOAuth.Redirect.NotRedirect, VkOAuth.parseRedirect("https://vk.ru/login"))
    }

    @Test fun hashValidationAndJoinLink() {
        assertFalse(VkHash.isValid("short"))
        assertFalse(VkHash.isValid("has spaceandincrediblylong"))
        assertFalse(VkHash.isValid("slash/insidevaluexx"))
        assertTrue(VkHash.isValid("abcdefghijklmnop"))
        assertEquals("abcdefghijklmnop", VkHash.fromJoinLink("https://vk.com/call/join/abcdefghijklmnop?x=1"))
        assertEquals("abcdefghijklmnop", VkHash.fromJoinLink("https://m.vk.ru/call/join/abcdefghijklmnop"))
        assertEquals(listOf("abcdefghijklmnop", "qrstuvwxyz012345"), VkHash.parseList("abcdefghijklmnop, qrstuvwxyz012345"))
    }

    @Test fun parseCallsStartFixture() {
        val body = """{"response":{"join_link":"https://vk.com/call/join/synthhashfixture1","call_id":777}}"""
        val s = VkHash.parseStartResponse(body)
        assertEquals("synthhashfixture1", s.hash)
        assertEquals("777", s.callId)
        try {
            VkHash.parseStartResponse("""{"error":{"error_code":5,"error_msg":"need auth"}}""")
            throw AssertionError("expected failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("5"))
        }
    }

    @Test fun maxStorageAndGroupParse() {
        assertEquals("tokentokentoken1", MaxLoginParse.tokenFromStorage("tokentokentoken1"))
        assertEquals("abcTokenValueHere", MaxLoginParse.tokenFromStorage("""{"token":"abcTokenValueHere"}"""))
        assertNull(MaxLoginParse.tokenFromStorage(""))
        assertEquals("12345", MaxLoginParse.groupIdFromUrl("https://web.max.ru/chats/12345"))
        assertEquals("", MaxLoginParse.groupIdFromUrl("https://web.max.ru/"))
    }

    @Test fun okEndpointAllowsOnlyKnownHosts() {
        assertEquals("https://calls.okcdn.ru/fb.do", VkAccountTurn.okEndpoint("https://calls.okcdn.ru/"))
        assertEquals("https://api.ok.ru/fb.do", VkAccountTurn.okEndpoint("https://api.ok.ru"))
        assertEquals("https://calls.okcdn.ru/fb.do", VkAccountTurn.okEndpoint("https://evil.example/"))
        assertEquals("https://calls.okcdn.ru/fb.do", VkAccountTurn.okEndpoint("http://calls.okcdn.ru/"))
    }

    @Test fun parseTurnAndStdinLineDoNotRequireLiveAccount() {
        val ts = JSONObject("""{"username":"u1","credential":"p1","urls":["turn:example.test:3478"]}""")
        val creds = VkAccountTurn.parseTurn(ts)!!
        assertEquals("u1", creds.user)
        assertEquals(listOf("turn:example.test:3478"), creds.urls)
        val line = VkAccountTurn.encodeStdin("synthhashfixture1", creds)
        assertTrue(line.startsWith("TURN_CREDS|synthhashfixture1|"))
        assertFalse(VkAccountTurn.scrub("token uumk4Qa9xxxxYYYYZZZZabcd").contains("uumk4Qa9xxxxYYYYZZZZabcd"))
    }
}
