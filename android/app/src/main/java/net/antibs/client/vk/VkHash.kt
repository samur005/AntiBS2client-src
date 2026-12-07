package net.antibs.client.vk

import org.json.JSONObject

/** VK call-join hashes used by qWDTT / related TURN profiles. These are not server passwords. */
object VkHash {
    const val MIN_LEN = 16
    const val MAX_COUNT = 30
    const val START_METHOD = "calls.start"
    const val FINISH_METHOD = "calls.forceFinish"

    fun isValid(raw: String): Boolean {
        val h = raw.trim()
        if (h.length < MIN_LEN) return false
        if (h.any { it.isWhitespace() || it == '/' || it == '|' }) return false
        return h.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    fun parseList(raw: String): List<String> =
        raw.split(Regex("[,\\s]+")).map { it.trim() }.filter { isValid(it) }.distinct()

    fun fromJoinLink(link: String): String? {
        val t = link.trim()
        if (t.isEmpty()) return null
        val path = t.substringAfter("://", t)
        val marker = "/call/join/"
        val idx = path.indexOf(marker, ignoreCase = true)
        val candidate = if (idx >= 0) path.substring(idx + marker.length) else t
        val hash = candidate.substringBefore('?').substringBefore('#').substringBefore('/').trim()
        return hash.takeIf { isValid(it) }
    }

    data class Started(val hash: String, val callId: String)

    fun parseStartResponse(body: String): Started {
        val root = JSONObject(body)
        apiError(root)?.let { throw IllegalStateException(it) }
        val resp = root.optJSONObject("response") ?: throw IllegalStateException("calls.start: нет response")
        val link = resp.optString("join_link").ifBlank { resp.optString("joinLink") }
        val hash = fromJoinLink(link) ?: resp.optString("hash").takeIf { isValid(it) }
            ?: throw IllegalStateException("calls.start: нет join-хеша")
        val callId = listOf("call_id", "id", "callId").firstNotNullOfOrNull { k ->
            resp.optString(k).takeIf { it.isNotBlank() && it != "0" }
        }.orEmpty()
        return Started(hash, callId)
    }

    fun parseForceFinishResponse(body: String) {
        val root = JSONObject(body)
        apiError(root)?.let { throw IllegalStateException(it) }
    }

    fun apiError(root: JSONObject): String? {
        val err = root.optJSONObject("error") ?: return null
        val code = err.optInt("error_code", 0)
        val msg = err.optString("error_msg").ifBlank { err.optString("error_text") }.ifBlank { "ошибка VK API" }
        return "VK API $code: $msg"
    }

    /** Russian message for a calls.start failure; never contains the token. */
    fun friendlyStartError(raw: String?): String {
        val m = raw.orEmpty()
        val code = Regex("VK API (\\d+)").find(m)?.groupValues?.get(1)?.toIntOrNull()
        return when (code) {
            5 -> "Токен VK недействителен или истёк — войдите в аккаунт VK заново"
            7, 15, 27, 28 -> "У токена VK нет прав на создание звонка (calls.start) — войдите заново и разрешите доступ"
            6, 9, 29 -> "VK временно ограничил запросы — попробуйте позже"
            14 -> "VK требует капчу — попробуйте позже"
            17 -> "VK требует подтвердить вход — откройте vk.com и войдите заново"
            else -> if (m.contains("join", true)) "VK не вернул ссылку на звонок" else "Не удалось создать звонок VK"
        }
    }

    /** Append [hash] to a comma-separated field without duplicates. */
    fun appendToField(field: String, hash: String): String {
        val cur = field.split(Regex("[,;\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }
        return (if (hash in cur) cur else cur + hash).joinToString(",")
    }

    fun startUrl(accessToken: String, apiVersion: String = VkOAuth.API_VERSION): String =
        "https://api.vk.ru/method/$START_METHOD?v=$apiVersion&access_token=${android.net.Uri.encode(accessToken)}"

    fun forceFinishUrl(accessToken: String, callId: String, apiVersion: String = VkOAuth.API_VERSION): String =
        "https://api.vk.ru/method/$FINISH_METHOD?v=$apiVersion&access_token=${android.net.Uri.encode(accessToken)}&call_id=${android.net.Uri.encode(callId)}"
}
