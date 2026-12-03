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
}
