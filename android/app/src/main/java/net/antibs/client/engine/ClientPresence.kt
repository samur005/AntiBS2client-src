package net.antibs.client.engine

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import net.antibs.client.shop.Panel
import net.antibs.client.shop.PanelClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Opt-in status only. No notification, HWID, server selection, account id, or traffic data in heartbeats. */
internal class ClientPresence private constructor(ctx: Context) {
    private val app = ctx.applicationContext
    private val prefs = app.getSharedPreferences("client_presence", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changes = Mutex()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    private val installKey = MutableStateFlow(readKey("client"))
    private val _consent = MutableStateFlow(installKey.value != null)
    val consent = _consent.asStateFlow()
    private val _paired = MutableStateFlow(readKey("admin") != null)
    val paired = _paired.asStateFlow()

    private var lastOnlineKey: String? = null

    init {
        scope.launch {
            combine(installKey, VpnState.status.map { it.state == ConnState.CONNECTED }.distinctUntilChanged()) { key, vpn ->
                key to vpn
            }.collectLatest { (key, connected) ->
                if (key == null) return@collectLatest
                if (!connected) {
                    if (lastOnlineKey == key) {
                        runSignal(key, false)
                        lastOnlineKey = null
                    }
                    return@collectLatest
                }
                while (currentCoroutineContext().isActive && installKey.value == key) {
                    lastOnlineKey = key
                    runSignal(key, true)
                    delay(60_000)
                }
            }
        }
    }

    suspend fun allow() = changes.withLock {
        if (installKey.value != null) return@withLock
        val panel = PanelClient(app)
        check(panel.loggedIn) { "Войди в «Магазин», чтобы подключить отправку статуса." }
        val response = panel.call("/client-presence/register", "POST")
        val key = responseToken(response)
        try {
            writeKey("client", key)
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { runCatching { request("/register", "DELETE", key) } }
            throw e
        }
        installKey.value = key
        _consent.value = true
    }

    suspend fun revoke() = changes.withLock {
        val key = installKey.value
        installKey.value = null
        _consent.value = false
        prefs.edit().remove("client").apply()
        if (key != null) withContext(Dispatchers.IO) {
            runCatching { request("/register", "DELETE", key) }
        }
        Unit
    }

    suspend fun pair(code: String) {
        val secret = code.trim()
        require(tokenPattern.matches(secret)) { "Неверный код привязки." }
        val data = buildJsonObject { put("code", secret) }.toString()
        val key = withContext(Dispatchers.IO) { responseToken(request("/admin/pair", "POST", body = data)) }
        writeKey("admin", key)
        _paired.value = true
    }

    data class Counts(val online: Int, val offline: Int)

    suspend fun stats(pin: String): Counts {
        val key = readKey("admin") ?: error("Телефон не привязан.")
        val payload = buildJsonObject { put("pin", pin) }.toString()
        val data = withContext(Dispatchers.IO) {
            Json.parseToJsonElement(request("/admin/stats", "POST", key, payload)).jsonObject
        }
        return Counts(data.getValue("online").jsonPrimitive.int, data.getValue("offline").jsonPrimitive.int)
    }

    private fun runSignal(key: String, connected: Boolean) {
        val data = buildJsonObject { put("connected", connected) }.toString()
        runCatching { request("/signal", "POST", key, data) }
    }

    private fun request(path: String, method: String, key: String? = null, body: String? = null): String {
        val req = Request.Builder().url(Panel.DEFAULT_API.trimEnd('/') + "/client-presence" + path)
            .method(method, body?.toRequestBody(json))
        if (key != null) req.header("Authorization", "Bearer $key")
        return http.newCall(req.build()).execute().use {
            if (!it.isSuccessful) error(when (it.code) {
                401, 403 -> "Пароль или привязка устройства не подтверждены."
                429 -> "Слишком много попыток. Попробуй позже."
                else -> "Сервис статистики недоступен."
            })
            it.body?.string().orEmpty()
        }
    }

    private fun responseToken(value: String): String =
        Json.parseToJsonElement(value).jsonObject.getValue("token").jsonPrimitive.content.also {
            check(tokenPattern.matches(it)) { "Сервер не подтвердил привязку." }
        }

    private fun readKey(name: String): String? =
        runCatching {
            prefs.getString(name, null)?.takeIf { it.startsWith("ks1:") }
                ?.let(SecretBox::open)?.takeIf { tokenPattern.matches(it) }
        }.getOrNull()

    private fun writeKey(name: String, value: String) {
        val encrypted = SecretBox.seal(value)
        check(encrypted?.startsWith("ks1:") == true) { "Защищённое хранилище Android недоступно." }
        check(prefs.edit().putString(name, encrypted).commit()) { "Не удалось сохранить привязку." }
    }

    companion object {
        private val tokenPattern = Regex("[A-Za-z0-9_-]{43}")
        @Volatile private var instance: ClientPresence? = null
        fun get(context: Context): ClientPresence =
            instance ?: synchronized(this) { instance ?: ClientPresence(context).also { instance = it } }
    }
}
