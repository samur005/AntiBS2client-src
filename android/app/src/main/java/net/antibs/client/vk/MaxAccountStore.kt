package net.antibs.client.vk

import android.content.Context
import org.json.JSONObject

/**
 * MAX account captured by the in-app login ([MaxAuthActivity]): web.max.ru session token,
 * `__oneme_device_id` (the session is bound to it) and an optional group/chat id.
 * Stored AES-GCM encrypted in noBackupFilesDir, like the VK account; never exported or logged.
 */
data class MaxAccount(
    val bound: Boolean,
    val groupId: String = "",
    val hasDevice: Boolean = false,
    val expired: Boolean = false,
    val savedAtMs: Long = 0L,
) {
    /** Usable for qWDTT MAX mode (needs token + device id and a session MAX has not rejected). */
    val ready: Boolean get() = bound && hasDevice && !expired
}

class MaxAccountStore(context: Context) {
    private val files = SecretFileStore(context.applicationContext, FILE, KEY)

    fun snapshot(): MaxAccount {
        val o = files.readJson() ?: return MaxAccount(false)
        val token = o.optString("token")
        if (token.isBlank()) return MaxAccount(false)
        return MaxAccount(
            bound = true,
            groupId = o.optString("groupId"),
            hasDevice = o.optString("deviceId").isNotBlank(),
            expired = o.optBoolean("expired"),
            savedAtMs = o.optLong("savedAtMs"),
        )
    }

    fun token(): String? = files.readJson()?.optString("token")?.takeIf { it.isNotBlank() }

    fun deviceId(): String? = files.readJson()?.optString("deviceId")?.takeIf { it.isNotBlank() }

    fun raw(): JSONObject? = files.readJson()

    fun save(token: String, groupId: String, deviceId: String = "") {
        val prev = files.readJson() ?: JSONObject()
        // A new token or device invalidates the remembered conversation.
        if (prev.optString("token") != token || prev.optString("deviceId") != deviceId) prev.remove("conversationId")
        prev.put("token", token)
        if (groupId.isNotBlank() || !prev.has("groupId")) prev.put("groupId", groupId)
        if (deviceId.isNotBlank()) prev.put("deviceId", deviceId)
        prev.put("expired", false)
        prev.put("savedAtMs", System.currentTimeMillis())
        files.writeJson(prev)
    }

    /** MAX rotated the login token during a websocket LOGIN. */
    fun updateToken(token: String) {
        val prev = files.readJson() ?: return
        if (token.isBlank() || prev.optString("token") == token) return
        prev.put("token", token)
        files.writeJson(prev)
    }

    fun saveConversation(id: String) {
        val prev = files.readJson() ?: return
        if (prev.optString("conversationId") == id) return
        prev.put("conversationId", id)
        files.writeJson(prev)
    }

    /** MAX rejected the session (login.* error): keep the record so the UI can ask to sign in again. */
    fun markExpired() {
        val prev = files.readJson() ?: return
        prev.put("expired", true)
        files.writeJson(prev)
    }

    fun clear() = files.clear()

    companion object {
        private const val FILE = "max_relay_account.enc"
        private const val KEY = "fun.antibs.client.max.relay"
        @Volatile private var inst: MaxAccountStore? = null
        fun get(ctx: Context): MaxAccountStore = inst ?: synchronized(this) {
            inst ?: MaxAccountStore(ctx).also { inst = it }
        }
    }
}

/** Parse MAX web login artifacts collected from web.max.ru (token in localStorage, group from the URL). */
object MaxLoginParse {
    private val deviceRe = Regex("^\\S{4,128}$")

    fun tokenFromStorage(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t == "null") return null
        if (t.startsWith("{") || t.startsWith("[")) {
            return runCatching {
                val o = if (t.startsWith("[")) null else JSONObject(t)
                o?.optString("token")?.ifBlank { o.optString("access_token") }?.ifBlank { null }
            }.getOrNull() ?: extractLooseToken(t)
        }
        return t.takeIf { it.length >= 16 && it.none(Char::isWhitespace) }
    }

    private fun extractLooseToken(t: String): String? {
        val m = Regex("\"(?:token|access_token)\"\\s*:\\s*\"([^\"]+)\"").find(t)
        return m?.groupValues?.get(1)?.takeIf { it.length >= 16 }
    }

    fun validDevice(raw: String?): String? = raw?.trim()?.takeIf { deviceRe.matches(it) && it != "null" && it != "undefined" }

    /**
     * Result of [MaxAuthActivity.READ_SESSION_JS] (JSON). Returns null while not signed in.
     */
    data class Session(val token: String, val device: String?, val url: String)

    fun parseSession(json: String?): Session? {
        val o = runCatching { JSONObject(json.orEmpty()) }.getOrNull() ?: return null
        val token = tokenFromStorage(o.optString("token")) ?: return null
        if (token.length > 8192) return null
        return Session(token, validDevice(o.optString("device")), o.optString("url"))
    }

    fun groupIdFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val path = url.substringAfter("://").substringAfter('/', missingDelimiterValue = "")
        val parts = path.substringBefore('?').substringBefore('#').split('/').filter { it.isNotBlank() }
        // web.max.ru/<chatId> (current web client) or chat(s)/<id>, group/<id>
        val keys = setOf("chat", "chats", "group", "groups", "im")
        for (i in 0 until parts.size - 1) {
            if (parts[i].lowercase() in keys && parts[i + 1].matches(Regex("-?[0-9]{1,63}"))) return parts[i + 1]
        }
        if (parts.size == 1 && parts[0].matches(Regex("-?[0-9]{1,63}"))) return parts[0]
        return ""
    }
}
