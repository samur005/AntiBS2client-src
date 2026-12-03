package net.antibs.client.vk

import net.antibs.client.engine.QwdttEngine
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

    /** Pins the app side to the core's parser (native/qwdtt-client/vk_account.go): keys u / p / urls. */
    @Test fun stdinLineUsesTheKeysTheCoreReads() {
        val creds = VkTurnCreds("synthuser", "synthpass", listOf("turn:203.0.113.5:19302", "turn:203.0.113.5:19302"))
        val line = VkAccountTurn.encodeStdin("synthhashfixture1", creds)
        val parts = line.split("|")
        assertEquals(3, parts.size)
        assertEquals("TURN_CREDS", parts[0])
        assertEquals("synthhashfixture1", parts[1])
        val json = JSONObject(String(java.util.Base64.getDecoder().decode(parts[2]), Charsets.UTF_8))
        assertEquals("synthuser", json.getString("u"))
        assertEquals("synthpass", json.getString("p"))
        assertEquals(2, json.getJSONArray("urls").length())
        assertFalse(json.has("user")); assertFalse(json.has("pass"))
        assertEquals("TURN_CREDS|synthhashfixture1|error:join", VkAccountTurn.encodeStdinError("synthhashfixture1"))
        assertFalse(VkAccountTurn.encodeStdinError("h", "a|b\nc").contains("\n"))
    }

    @Test fun logRedactionHidesCredsAndFullHash() {
        val line = VkAccountTurn.encodeStdin("Lgw0hKZsFullHashValue", VkTurnCreds("synthuser", "synthpass", listOf("turn:203.0.113.5:19302")))
        val shown = QwdttEngine.redactLog("2026/12/03 20:00:00 [STDIN] $line")
        assertFalse(shown.contains("FullHashValue")); assertFalse(shown.contains(line.substringAfterLast('|')))
        assertTrue(shown.contains("TURN_CREDS|Lgw0hKZs...|<redacted>"))
        assertEquals("TURN_CREDS|Lgw0hKZs...|error:join", QwdttEngine.redactLog("TURN_CREDS|Lgw0hKZsFullHashValue|error:join"))
        assertEquals("[STDIN] STOP", QwdttEngine.redactLog("[STDIN] STOP"))
    }

    @Test fun loginStartUrlFallsBackAfterUnknownMethod() {
        assertEquals("https://m.vk.ru/login", VkOAuth.loginStartUrl(0))
        assertEquals("https://m.vk.ru/", VkOAuth.loginStartUrl(1))
        assertEquals("https://vk.ru/login", VkOAuth.loginStartUrl(2))
        assertFalse(VkOAuth.usesDesktopUserAgent(0))
        assertFalse(VkOAuth.usesDesktopUserAgent(1))
        assertTrue(VkOAuth.usesDesktopUserAgent(2))
        assertTrue(VkOAuth.desktopUserAgent().contains("Windows NT 10.0"))
        assertTrue(VkOAuth.isUnknownMethodError("Ошибка\nUnknown method passed [3]"))
        assertTrue(VkOAuth.isUnknownMethodError("unknown method"))
        assertFalse(VkOAuth.isUnknownMethodError("Вход в vk.com"))
        assertEquals(3, VkOAuth.LOGIN_ROUTE_COUNT)
        assertFalse(VkOAuth.AUTH_HEADERS["Accept-Language"].isNullOrBlank())
        val url = VkOAuth.authorizeUrl("state-1")
        assertFalse("oauth authorize is not the first login page", url.contains("m.vk.ru/login"))
    }

    @Test fun sessionLoginCompleteRequiresSidAndNotLoginPage() {
        val sid = "remixsid=synthsidfixture1; remixlang=3"
        assertEquals("synthsidfixture1", VkOAuth.remixSidFromCookieHeader(sid))
        assertNull(VkOAuth.remixSidFromCookieHeader("remixlang=3"))
        assertNull(VkOAuth.remixSidFromCookieHeader("remixsid=short"))
        assertTrue(VkOAuth.isLoginPage("https://m.vk.ru/login"))
        assertTrue(VkOAuth.isLoginPage("https://id.vk.ru/auth?app=1"))
        assertTrue(VkOAuth.isLoginPage("https://oauth.vk.ru/authorize?client_id=6287487"))
        assertFalse(VkOAuth.isLoginPage("https://m.vk.ru/feed"))
        assertFalse(VkOAuth.sessionLoginComplete("https://m.vk.ru/login", sid))
        assertFalse(VkOAuth.sessionLoginComplete("https://m.vk.ru/feed", "remixlang=3"))
        assertFalse(VkOAuth.sessionLoginComplete("https://evil.example/", sid))
        assertTrue(VkOAuth.sessionLoginComplete("https://m.vk.ru/feed", sid))
        assertFalse(VkOAuth.sessionLoginComplete("https://oauth.vk.ru/blank.html#access_token=SYNTH", sid))
    }
}
