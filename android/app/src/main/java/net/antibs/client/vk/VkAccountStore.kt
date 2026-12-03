package net.antibs.client.vk

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class VkStoredHash(val hash: String, val callId: String = "")

data class VkAccount(
    val userId: String,
    val expiresAtMs: Long,
    val hashCount: Int,
) {
    val bound: Boolean get() = userId.isNotBlank()
    fun expired(nowMs: Long): Boolean = expiresAtMs > 0L && nowMs >= expiresAtMs
}

class VkAccountStore(context: Context) {
    private val app = context.applicationContext
    private val files = SecretFileStore(app, FILE, KEY)

    fun snapshot(nowMs: Long = System.currentTimeMillis()): VkAccount? {
        val o = files.readJson() ?: return null
        val user = o.optString("userId")
        if (user.isBlank() || o.optString("token").isBlank()) return null
        return VkAccount(user, o.optLong("expiresAtMs"), o.optJSONArray("hashes")?.length() ?: 0)
    }

    fun token(): String? = files.readJson()?.optString("token")?.takeIf { it.isNotBlank() }

    fun cookies(): String = files.readJson()?.optString("cookies").orEmpty()

    fun hashes(): List<VkStoredHash> {
        val arr = files.readJson()?.optJSONArray("hashes") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val it = arr.optJSONObject(i) ?: return@mapNotNull null
            val h = it.optString("hash")
            if (!VkHash.isValid(h)) null else VkStoredHash(h, it.optString("callId"))
        }
    }

    fun hashListRaw(): String = hashes().joinToString(",") { it.hash }

    fun saveLogin(token: String, userId: String, expiresAtMs: Long, cookies: String) {
        val prev = files.readJson() ?: JSONObject()
        prev.put("token", token)
        prev.put("userId", userId)
        prev.put("expiresAtMs", expiresAtMs)
        prev.put("cookies", cookies)
        if (!prev.has("hashes")) prev.put("hashes", JSONArray())
        files.writeJson(prev)
    }

    fun replaceHashes(list: List<VkStoredHash>) {
        val prev = files.readJson() ?: return
        val arr = JSONArray()
        list.take(VkHash.MAX_COUNT).forEach { h ->
            arr.put(JSONObject().put("hash", h.hash).put("callId", h.callId))
        }
        prev.put("hashes", arr)
        files.writeJson(prev)
    }

    fun addHash(hash: VkStoredHash) {
        val cur = hashes()
        if (cur.any { it.hash == hash.hash }) return
        if (cur.size >= VkHash.MAX_COUNT) throw IllegalStateException("Не больше ${VkHash.MAX_COUNT} хешей")
        replaceHashes(cur + hash)
    }

    fun removeHash(hash: String) = replaceHashes(hashes().filterNot { it.hash == hash })

    fun clear() = files.clear()

    companion object {
        private const val FILE = "vk_relay_account.enc"
        private const val KEY = "fun.antibs.client.vk.relay"
        @Volatile private var inst: VkAccountStore? = null
        fun get(ctx: Context): VkAccountStore = inst ?: synchronized(this) {
            inst ?: VkAccountStore(ctx).also { inst = it }
        }
    }
}
