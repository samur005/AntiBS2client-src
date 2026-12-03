package net.antibs.client.vk

import android.net.Uri
import java.util.UUID

/**
 * Implicit OAuth for VK (no client_secret). The public [CLIENT_ID] is the one used by the
 * official SpaceNeuroX / qWDTT Android client. Access tokens are parsed from the redirect fragment only.
 */
object VkOAuth {
    const val CLIENT_ID = "6287487"
    const val API_VERSION = "5.199"
    const val REDIRECT = "https://oauth.vk.ru/blank.html"
    const val AUTHORIZE = "https://oauth.vk.ru/authorize"
    const val SCOPE = "messages"

    fun authorizeUrl(state: String = UUID.randomUUID().toString()): String {
        val b = Uri.parse(AUTHORIZE).buildUpon()
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("display", "mobile")
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_type", "token")
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("v", API_VERSION)
            .appendQueryParameter("state", state)
        return b.build().toString()
    }

    fun isRedirect(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = url.substringBefore('#').substringBefore('?')
        return u.equals(REDIRECT, ignoreCase = true) ||
            u.equals("https://oauth.vk.com/blank.html", ignoreCase = true)
    }

    data class Token(
        val accessToken: String,
        val userId: String,
        val expiresInSec: Long,
        val state: String = "",
    )

    sealed class Redirect {
        data class Success(val token: Token) : Redirect()
        data class Denied(val error: String, val description: String = "") : Redirect()
        data object NotRedirect : Redirect()
    }

    fun parseRedirect(url: String?): Redirect {
        if (!isRedirect(url) && url?.contains("#access_token=") != true && url?.contains("#error=") != true) {
            return Redirect.NotRedirect
        }
        val frag = url!!.substringAfter('#', missingDelimiterValue = "")
        if (frag.isEmpty()) return if (isRedirect(url)) Redirect.Denied("empty_fragment") else Redirect.NotRedirect
        val q = parseFragment(frag)
        val err = q["error"]
        if (!err.isNullOrBlank()) return Redirect.Denied(err, q["error_description"].orEmpty())
        val token = q["access_token"].orEmpty()
        val user = q["user_id"].orEmpty()
        if (token.isBlank() || user.isBlank()) return Redirect.Denied("missing_token")
        val exp = q["expires_in"]?.toLongOrNull() ?: 0L
        return Redirect.Success(Token(token, user, exp, q["state"].orEmpty()))
    }

    internal fun parseFragment(frag: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (part in frag.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = Uri.decode(part.substring(0, eq))
            val v = Uri.decode(part.substring(eq + 1))
            out[k] = v
        }
        return out
    }

    fun expiresAtMs(nowMs: Long, expiresInSec: Long): Long =
        if (expiresInSec <= 0L) 0L else nowMs + expiresInSec * 1000L

    /** Cookie hosts that must be read after a WebView session login (VK splits them across domains). */
    val COOKIE_URLS = listOf(
        "https://vk.ru", "https://vk.com",
        "https://m.vk.ru", "https://m.vk.com",
        "https://login.vk.ru", "https://login.vk.com",
        "https://oauth.vk.ru", "https://oauth.vk.com",
        "https://id.vk.ru", "https://id.vk.com",
    )

    val AUTH_HEADERS = mapOf("Accept-Language" to "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")

    const val LOGIN_ROUTE_COUNT = 3

    /**
     * VK ID often shows «Unknown method passed [3]» when OAuth authorize is opened first in a WebView.
     * Confirmed workaround: sign in on the mobile site first, then request the implicit token.
     * Route 0: m.vk.ru/login, 1: m.vk.ru/, 2: vk.ru/login with a desktop Chrome UA.
     */
    fun loginStartUrl(attempt: Int): String = when (attempt.coerceAtLeast(0)) {
        0 -> "https://m.vk.ru/login"
        1 -> "https://m.vk.ru/"
        else -> "https://vk.ru/login"
    }

    fun usesDesktopUserAgent(attempt: Int): Boolean = attempt >= 2

    fun desktopUserAgent(): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun isUnknownMethodError(text: String?): Boolean =
        text?.contains("unknown method", ignoreCase = true) == true

    fun remixSidFromCookieHeader(cookieHeader: String?): String? =
        cookieHeader.orEmpty().split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("remixsid=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.takeIf { it.length >= 8 }

    fun isTrustedVkUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (u.scheme != "https") return false
        val host = u.host.orEmpty().lowercase()
        return host == "vk.com" || host.endsWith(".vk.com") || host == "vk.ru" || host.endsWith(".vk.ru")
    }

    /** Still on a sign-in or OAuth consent page — do not treat this as a finished session. */
    fun isLoginPage(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = runCatching { Uri.parse(url.substringBefore('#')) }.getOrNull() ?: return false
        val host = u.host.orEmpty().lowercase()
        val path = u.path.orEmpty().lowercase()
        if (path == "/login" || path == "/login.php" || path == "/auth" || path == "/authorize") return true
        if (u.getQueryParameter("act").equals("login", ignoreCase = true)) return true
        val low = url.lowercase()
        if ((host == "id.vk.com" || host == "id.vk.ru") &&
            (low.contains("authorize") || low.contains("login") || low.contains("auth"))
        ) return true
        return false
    }

    fun sessionLoginComplete(pageUrl: String?, cookieHeader: String?): Boolean {
        if (remixSidFromCookieHeader(cookieHeader) == null) return false
        if (!isTrustedVkUrl(pageUrl)) return false
        if (isRedirect(pageUrl) || isLoginPage(pageUrl)) return false
        return true
    }
}
