package net.antibs.client.vk

import android.content.Context
import org.json.JSONObject

data class MaxAccount(val bound: Boolean, val groupId: String = "")

class MaxAccountStore(context: Context) {
    private val files = SecretFileStore(context.applicationContext, FILE, KEY)

    fun snapshot(): MaxAccount {
        val o = files.readJson() ?: return MaxAccount(false)
        val token = o.optString("token")
        if (token.isBlank()) return MaxAccount(false)
        return MaxAccount(true, o.optString("groupId"))
    }

    fun token(): String? = files.readJson()?.optString("token")?.takeIf { it.isNotBlank() }

    fun save(token: String, groupId: String) {
        files.writeJson(JSONObject().put("token", token).put("groupId", groupId))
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
    fun tokenFromStorage(raw: String?): String? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t == "null") return null
        if (t.startsWith("{") || t.startsWith("[")) {
            return runCatching {
                val o = if (t.startsWith("[")) null else JSONObject(t)
                o?.optString("token")?.ifBlank { o.optString("access_token") }?.ifBlank { null }
            }.getOrNull() ?: extractLooseToken(t)
        }
        return t.takeIf { it.length >= 16 }
    }

    private fun extractLooseToken(t: String): String? {
        val m = Regex("\"(?:token|access_token)\"\\s*:\\s*\"([^\"]+)\"").find(t)
        return m?.groupValues?.get(1)?.takeIf { it.length >= 16 }
    }

    fun groupIdFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val path = url.substringAfter("://").substringAfter('/', missingDelimiterValue = "")
        val parts = path.substringBefore('?').substringBefore('#').split('/').filter { it.isNotBlank() }
        // Typical paths: chats/<id>, chat/<id>, group/<id>
        val keys = setOf("chat", "chats", "group", "groups", "im")
        for (i in 0 until parts.size - 1) {
            if (parts[i].lowercase() in keys) return parts[i + 1]
        }
        return ""
    }
}
