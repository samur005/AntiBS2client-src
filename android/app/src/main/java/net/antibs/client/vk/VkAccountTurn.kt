package net.antibs.client.vk

import android.content.Context
import android.util.Base64
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class VkTurnCreds(val user: String, val pass: String, val urls: List<String>)

/**
 * Account-mode TURN for qWDTT: VK messages.getCallToken, then OK anonymLogin and
 * vchat.joinConversationByLink. The OK application_key is the public VK Calls SDK key.
 */
object VkAccountTurn {
    const val OK_APP_KEY = "CGMMEJLGDIHBABABA"
    const val DEFAULT_OK = "https://calls.okcdn.ru/fb.do"
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    private val longToken = Regex("[A-Za-z0-9_\\-]{24,}")

    fun okEndpoint(apiBaseUrl: String?): String {
        val raw = apiBaseUrl.orEmpty().trim()
        val host = runCatching { java.net.URI(raw).host?.lowercase() }.getOrNull().orEmpty()
        val allowed = host == "calls.okcdn.ru" || host == "api.ok.ru"
        val base = if (raw.startsWith("https://") && allowed) raw.trimEnd('/') else "https://calls.okcdn.ru"
        return if (base.endsWith("/fb.do")) base else "$base/fb.do"
    }

    fun stripHash(raw: String): String = VkHash.fromJoinLink(raw) ?: raw.trim()

    fun scrub(text: String): String = longToken.replace(text, "<…>")

    /**
     * Line for the qWDTT core's stdin (native/qwdtt-client/vk_account.go, handleTurnCredsStdinLine):
     * `TURN_CREDS|<hash>|<base64(JSON {"u","p","urls"})>`. The core reads the short keys `u`/`p`;
     * "user"/"pass" used to be sent here and arrived as "empty fields".
     */
    fun encodeStdin(hash: String, creds: VkTurnCreds): String {
        val json = JSONObject()
            .put("u", creds.user)
            .put("p", creds.pass)
            .put("urls", JSONArray(creds.urls))
            .toString()
        val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "TURN_CREDS|$hash|$b64"
    }

    /** Tells the core that this hash cannot get credentials, so its group fails at once. */
    fun encodeStdinError(hash: String, reason: String = "join"): String =
        "TURN_CREDS|$hash|error:" + reason.replace(Regex("[|\\r\\n]"), " ").take(60)

    fun parseTurn(ts: JSONObject?): VkTurnCreds? {
        ts ?: return null
        val user = ts.optString("username").ifBlank { ts.optString("user") }
        val pass = ts.optString("credential").ifBlank { ts.optString("password") }
        val urls = buildList {
            ts.optJSONArray("urls")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
            ts.optString("url").takeIf { it.isNotBlank() }?.let(::add)
        }
        if (user.isBlank() || pass.isBlank() || urls.isEmpty()) return null
        return VkTurnCreds(user, pass, urls)
    }

    fun join(context: Context, hash: String, accessToken: String = VkAccountStore.get(context).token().orEmpty()): VkTurnCreds {
        require(accessToken.isNotBlank()) { "Нет токена VK: привяжите аккаунт" }
        val clean = stripHash(hash)
        require(VkHash.isValid(clean)) { "Некорректный хеш звонка" }
        val ua = android.webkit.WebSettings.getDefaultUserAgent(context.applicationContext)
        val callTokenResp = post(
            "https://api.vk.ru/method/messages.getCallToken?v=${VkOAuth.API_VERSION}",
            FormBody.Builder().add("access_token", accessToken).build(),
            ua,
        )
        vkOrOkError(callTokenResp)?.let { error("getCallToken: $it") }
        val callResp = callTokenResp.optJSONObject("response") ?: error("getCallToken: нет response")
        val callToken = callResp.optString("token").ifBlank { error("getCallToken: нет token") }
        val endpoint = okEndpoint(callResp.optString("api_base_url"))
        val sessionData = JSONObject()
            .put("version", 3)
            .put("device_id", stableDeviceId(context, clean))
            .put("client_version", 1.1)
            .put("client_type", "SDK_JS")
            .put("auth_token", callToken)
            .toString()
        val login = post(
            endpoint,
            FormBody.Builder()
                .add("session_data", sessionData)
                .add("method", "auth.anonymLogin")
                .add("format", "JSON")
                .add("application_key", OK_APP_KEY)
                .build(),
            ua,
        )
        vkOrOkError(login)?.let { error("anonymLogin: ${scrub(it)}") }
        val sessionKey = login.optString("session_key").ifBlank { error("anonymLogin: нет session_key") }
        val joined = post(
            endpoint,
            FormBody.Builder()
                .add("joinLink", clean)
                .add("isVideo", "false")
                .add("protocolVersion", "5")
                .add("capabilities", "2F7F")
                .add("method", "vchat.joinConversationByLink")
                .add("format", "JSON")
                .add("application_key", OK_APP_KEY)
                .add("session_key", sessionKey)
                .build(),
            ua,
        )
        vkOrOkError(joined)?.let { error("join: ${scrub(it)}") }
        return parseTurn(joined.optJSONObject("turn_server")) ?: error("join: нет turn_server")
    }

    fun generateHash(accessToken: String): VkStoredHash {
        val body = get("https://api.vk.ru/method/${VkHash.START_METHOD}?v=${VkOAuth.API_VERSION}&access_token=${android.net.Uri.encode(accessToken)}")
        val started = VkHash.parseStartResponse(body)
        return VkStoredHash(started.hash, started.callId)
    }

    fun forceFinish(accessToken: String, callId: String) {
        if (callId.isBlank()) return
        val body = get(VkHash.forceFinishUrl(accessToken, callId))
        VkHash.parseForceFinishResponse(body)
    }

    private fun stableDeviceId(context: Context, hash: String): String {
        val androidId = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID,
        ) ?: "unknown"
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val hex = md.digest("$androidId:$hash".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return hex
    }

    private fun vkOrOkError(json: JSONObject): String? {
        VkHash.apiError(json)?.let { return it }
        val code = json.opt("error_code") ?: json.opt("error")
        if (code != null && code != JSONObject.NULL && code.toString() != "0") {
            val msg = json.optString("error_msg").ifBlank { json.optString("error_msg_key") }.ifBlank { json.optString("error_msg") }
            return "OK $code: ${msg.ifBlank { "ошибка" }}"
        }
        return null
    }

    private fun post(url: String, body: FormBody, ua: String): JSONObject {
        val req = Request.Builder().url(url).post(body)
            .header("User-Agent", ua)
            .header("Origin", "https://vk.ru")
            .header("Referer", "https://vk.ru/")
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return JSONObject(text.ifBlank { "{}" })
        }
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).get().header("User-Agent", "AntiBS2client").build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return text
        }
    }
}
