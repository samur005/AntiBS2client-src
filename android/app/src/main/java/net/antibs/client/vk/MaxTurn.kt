// SPDX-License-Identifier: GPL-3.0-only
// MAX → OK Calls TURN flow adapted from MRTT PersonalMax.kt (https://github.com/ttrroyy/MRTT, GPL-3.0,
// release 1.8, commit 273ae67): websocket INIT(6) → LOGIN(19) → call token(158), then
// auth.anonymLogin → vchat.startConversation → vchat.getConversationParams on calls.okcdn.ru.
// Rewritten as blocking code for the qWDTT engine thread; storage goes to [MaxAccountStore].
package net.antibs.client.vk

import android.content.Context
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** MAX rejected the stored session (token expired / signed out elsewhere): sign in again. */
class MaxSessionExpired(message: String) : IllegalStateException(message)

object MaxTurn {
    const val CALLS_URL = "https://calls.okcdn.ru/fb.do"
    const val WS_URL = "wss://api.oneme.ru/websocket"
    /** Public OK Calls application key used by web.max.ru. */
    const val APP_KEY = "CNHIJPLGDIHBABABA"
    const val OP_INIT = 6
    const val OP_LOGIN = 19
    const val OP_CALL_TOKEN = 158
    private const val DESKTOP_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"
    /** Web-client profile sent in INIT, as web.max.ru does; the session is bound to deviceId only. */
    val WEB_AGENT: Map<String, Any?> = mapOf(
        "deviceType" to "WEB", "pushDeviceType" to "WEBPUSH", "locale" to "ru",
        "deviceLocale" to "ru", "osVersion" to "Windows", "deviceName" to "Chrome", "headerUserAgent" to DESKTOP_AGENT,
        "isPwa" to false, "appVersion" to "26.12.1", "screen" to "1080x1920 1.0x", "timezone" to "Europe/Moscow",
    )
    private val lock = Any()
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()

    /** TURN credentials for qWDTT from the signed-in MAX account. Blocking; never logs secrets. */
    fun credentials(ctx: Context): VkTurnCreds = synchronized(lock) {
        val store = MaxAccountStore.get(ctx)
        val acc = store.raw() ?: error("Войдите в MAX: Ядра и протоколы → qWDTT → Аккаунт MAX")
        val token = acc.optString("token").ifBlank { error("Войдите в MAX") }
        val device = acc.optString("deviceId").ifBlank { throw MaxSessionExpired("Нет __oneme_device_id — войдите в MAX заново") }
        val callToken = try {
            authorize(token, device) { store.updateToken(it) }
        } catch (e: MaxSessionExpired) {
            store.markExpired(); throw e
        }
        val sessionData = JSONObject().put("auth_token", callToken).put("client_type", "SDK_JS")
            .put("client_version", "1.1").put("device_id", device).put("version", 3)
        val key = retry { calls("auth.anonymLogin", "session_data" to sessionData.toString()) }.optString("session_key")
            .ifBlank { error("MAX: нет session_key") }
        val group = acc.optString("groupId")
        var conversation = acc.optString("conversationId")
        fun createCall(): String {
            val id = UUID.randomUUID().toString()
            val payload = JSONObject().put("is_video", false)
            if (group.isNotBlank()) payload.put("chat_id", group)
            // MAX often answers startConversation with an error (1114) but still serves TURN for our id.
            val started = runCatching {
                calls("vchat.startConversation", "session_key" to key, "conversationId" to id,
                    "isVideo" to "false", "protocolVersion" to "5", "payload" to payload.toString())
            }.getOrNull() ?: return id
            return conversationIdFrom(started) ?: id
        }
        if (conversation.isBlank()) conversation = createCall()
        val params = try {
            calls("vchat.getConversationParams", "session_key" to key, "conversationId" to conversation)
        } catch (_: CallGone) {
            conversation = createCall()
            calls("vchat.getConversationParams", "session_key" to key, "conversationId" to conversation)
        }
        val creds = turnFromParams(params) ?: error("MAX не выдал TURN")
        store.saveConversation(conversation)
        creds
    }

    fun conversationIdFrom(started: JSONObject): String? =
        started.optString("id").takeIf { it.length == 36 } ?: started.optString("conversationId").takeIf { it.length == 36 }

    /** First usable TURN entry of getConversationParams (turn_server / turn_servers / iceServers). */
    fun turnFromParams(response: JSONObject): VkTurnCreds? {
        val candidates = buildList {
            response.optJSONObject("turn_server")?.let(::add)
            for (field in listOf("turn_servers", "iceServers")) {
                val array = response.optJSONArray(field) ?: continue
                for (i in 0 until array.length()) array.optJSONObject(i)?.let(::add)
            }
        }
        return candidates.firstNotNullOfOrNull { turn ->
            val user = turn.optString("username")
            val password = turn.optString("credential").ifBlank { turn.optString("password") }
            val urls = when (val value = turn.opt("urls")) {
                is JSONArray -> (0 until value.length()).map { value.optString(it) }
                is String -> listOf(value)
                else -> listOf(turn.optString("url"))
            }.filter { it.startsWith("turn:") || it.startsWith("turns:") }.take(8)
            VkTurnCreds(user, password, urls).takeIf { user.isNotBlank() && password.isNotBlank() && urls.isNotEmpty() }
        }
    }

    /** Error frame (cmd 3) name → exception. login.* means the stored session is no longer accepted. */
    fun frameError(name: String): Exception =
        if (name.isBlank() || name.startsWith("login.") || name.contains("token", true) || name.contains("session", true))
            MaxSessionExpired("MAX отклонил сессию (${name.ifBlank { "нет причины" }}). Войдите в MAX заново.")
        else IllegalStateException("MAX отказал: $name")

    /** Calls error: null when OK; [CallGone] for an ended conversation. */
    fun callsError(method: String, json: JSONObject): Exception? {
        val nested = json.optJSONObject("error")
        val code = nested?.optString("error_code") ?: json.optString("error_code")
        val message = nested?.optString("error_msg") ?: json.optString("error_msg")
        if (method == "vchat.getConversationParams" && (code == "951" || code == "300" && "not.found" in message)) return CallGone()
        val flatOk = listOf("error", "error_code", "error_msg").all { json.optString(it) in listOf("", "null", "false", "0") }
        if (nested != null || !flatOk) return IllegalStateException("MAX отклонил $method (${code.ifBlank { "?" }})")
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun authorize(token: String, device: String, onTokenRotated: (String) -> Unit): String {
        val messages = LinkedBlockingQueue<Any>(64)
        val socket = http.newWebSocket(
            Request.Builder().url(WS_URL).header("Origin", "https://web.max.ru").header("User-Agent", DESKTOP_AGENT).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (bytes.size > 4 shl 20 || !messages.offer(bytes.toByteArray())) webSocket.cancel()
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    messages.offer(IllegalStateException("MAX недоступен"))
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    messages.offer(IllegalStateException("MAX закрыл соединение"))
                }
            },
        )
        try {
            var seq = 0
            val deadline = System.currentTimeMillis() + 15_000
            fun exchange(op: Int, payload: Map<String, Any?>): Map<String, Any?> {
                val id = ++seq
                check(socket.send(MaxFrames.encode(id, op, payload).toByteString())) { "MAX разорвал соединение" }
                repeat(64) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) error("MAX не ответил вовремя")
                    val item = messages.poll(left, TimeUnit.MILLISECONDS) ?: error("MAX не ответил вовремя")
                    if (item is Exception) throw item
                    val answer = MaxFrames.decode(item as ByteArray)
                    if (answer.seq == id && answer.opcode == op) {
                        if (answer.cmd == 3) throw frameError(answer.payload["error"]?.toString().orEmpty())
                        if (answer.cmd == 1) return answer.payload
                    }
                }
                error("MAX не ответил на запрос")
            }
            exchange(OP_INIT, mapOf("userAgent" to WEB_AGENT, "deviceId" to device, "clientSessionId" to System.currentTimeMillis()))
            val reply = exchange(OP_LOGIN, mapOf("token" to token, "interactive" to true, "chatsCount" to 0,
                "chatsSync" to 0, "contactsSync" to 0, "presenceSync" to 0, "draftsSync" to 0))
            val updated = ((reply["tokenAttrs"] as? Map<String, Any?>)?.get("LOGIN") as? Map<String, Any?>)?.get("token") as? String
                ?: reply["token"] as? String
            if (!updated.isNullOrBlank() && updated != token) onTokenRotated(updated)
            val callToken = exchange(OP_CALL_TOKEN, emptyMap())["token"] as? String
            check(!callToken.isNullOrBlank() && callToken != token) { "MAX не выдал токен звонка" }
            return callToken
        } finally {
            socket.cancel()
        }
    }

    private fun calls(method: String, vararg fields: Pair<String, String>): JSONObject {
        val body = FormBody.Builder().add("method", method).add("format", "JSON").add("application_key", APP_KEY)
        fields.forEach { (k, v) -> body.add(k, v) }
        val request = Request.Builder().url(CALLS_URL).header("Origin", "https://web.max.ru").header("User-Agent", DESKTOP_AGENT)
            .post(body.build()).build()
        return http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Сервис звонков MAX недоступен (HTTP ${response.code})" }
            val text = response.body?.string().orEmpty()
            check(text.length <= 1_048_576) { "Слишком большой ответ MAX" }
            val json = JSONObject(text.ifBlank { "{}" })
            callsError(method, json)?.let { throw it }
            json
        }
    }

    private fun <T> retry(block: () -> T): T {
        repeat(2) { attempt -> runCatching(block).onSuccess { return it }; Thread.sleep(250L * (attempt + 1)) }
        return block()
    }

    class CallGone : Exception("MAX: звонок завершён")
}
