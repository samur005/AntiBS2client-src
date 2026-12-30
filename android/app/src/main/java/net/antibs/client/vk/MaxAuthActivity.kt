package net.antibs.client.vk

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import net.antibs.client.engine.ThemeMode
import net.antibs.client.ui.AntiBSTheme

/**
 * In-app MAX sign-in (same UX as [VkAuthActivity]): web.max.ru in a WebView; the user signs in with the
 * phone + SMS code there. We read the session token (`__oneme_auth`) and `__oneme_device_id` from the page's
 * localStorage, and the group/chat id from the URL if one is open, and store them encrypted in [MaxAccountStore].
 * Nothing is sent anywhere else. The session read follows MRTT's MaxOwnerDialog (GPL-3.0).
 */
class MaxAuthActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var finished = false
    private var state by mutableStateOf(MaxLoginState())

    private val poll = object : Runnable {
        override fun run() {
            val wv = web ?: return
            if (finished || isDestroyed) return
            wv.evaluateJavascript(READ_SESSION_JS) { raw -> onSession(unescapeJs(raw)) }
            handler.postDelayed(this, 900)
        }
    }

    private fun onSession(json: String) {
        if (finished) return
        val s = MaxLoginParse.parseSession(json) ?: return
        val group = MaxLoginParse.groupIdFromUrl(s.url)
        val device = s.device
        if (device == null) {
            state = state.copy(signedIn = true, status = "Вход выполнен, ждём идентификатор устройства MAX…")
            return
        }
        val changed = !state.saved || (group.isNotBlank() && group != state.groupId)
        if (changed) {
            MaxAccountStore.get(this).save(s.token, group, device)
            val msg = if (group.isNotBlank()) "Готово: аккаунт и группа $group сохранены" else "Вход выполнен, токен и устройство сохранены. Можно нажать «Готово» или открыть свою группу/чат в MAX."
            state = state.copy(signedIn = true, saved = true, groupId = group.ifBlank { state.groupId }, status = msg)
            statusTvRef?.text = msg
            doneBtnRef?.isEnabled = true
            if (group.isNotBlank()) done()
        }
    }

    private fun done() {
        if (finished) return
        finished = true
        setResult(if (state.saved) RESULT_OK else RESULT_CANCELED)
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход в MAX"

        // Traditional layout (like VkAuthActivity) — Compose AndroidView was not rendering the WebView.
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.parseColor("#1A1D2E"))
        }
        val header = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 48, 48, 24)
            setBackgroundColor(android.graphics.Color.parseColor("#2A2E42"))
        }
        val titleTv = android.widget.TextView(this).apply {
            text = "Вход в MAX для qWDTT"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val statusTv = android.widget.TextView(this).apply {
            text = state.status
            textSize = 13f
            setTextColor(android.graphics.Color.parseColor("#B0B8C8"))
            setPadding(0, 12, 0, 0)
        }
        val hintTv = android.widget.TextView(this).apply {
            text = "1. Войдите по номеру и SMS-коду.  2. (необязательно) откройте свою группу или чат.  3. «Готово»."
            textSize = 12f
            setTextColor(android.graphics.Color.parseColor("#B0B8C8"))
            setPadding(0, 8, 0, 0)
        }
        val noteTv = android.widget.TextView(this).apply {
            text = "Токен и __oneme_device_id хранятся зашифрованными только на устройстве."
            textSize = 12f
            setTextColor(android.graphics.Color.parseColor("#B0B8C8"))
            setPadding(0, 4, 0, 0)
        }
        val btnRow = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }
        val cancelBtn = android.widget.Button(this).apply {
            text = "Отмена"
            setOnClickListener { finished = true; setResult(RESULT_CANCELED); finish() }
        }
        val doneBtn = android.widget.Button(this).apply {
            text = "Готово"
            isEnabled = false
            setOnClickListener { done() }
        }
        btnRow.addView(cancelBtn, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(doneBtn, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        header.addView(titleTv)
        header.addView(statusTv)
        header.addView(hintTv)
        header.addView(noteTv)
        header.addView(btnRow)
        root.addView(header, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))

        val wv = try {
            WebView(this)
        } catch (_: Throwable) {
            net.antibs.client.ui.DeviceCompat.showWebViewMissingUi(this, "MAX")
            return
        }.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            runCatching {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            }
            setBackgroundColor(android.graphics.Color.WHITE)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                    return request.url.scheme != "https"
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    state = state.copy(loading = false)
                    statusTv.text = state.status
                    handler.removeCallbacks(poll)
                    handler.postDelayed(poll, 400)
                }
                override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) {
                        statusTv.text = "Ошибка загрузки: ${error.description}"
                    }
                }
            }
            webChromeClient = android.webkit.WebChromeClient()
            loadUrl(MAX_WEB)
        }
        web = wv
        root.addView(wv, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        // Update done button when session is saved
        val origPoll = poll
        // We'll update doneBtn enabled state in onSession via a side effect — see companion for the hook.
        doneBtnRef = doneBtn
        statusTvRef = statusTv
    }

    private var doneBtnRef: android.widget.Button? = null
    private var statusTvRef: android.widget.TextView? = null

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        const val MAX_WEB = "https://web.max.ru/"

        fun unescapeJs(raw: String?): String {
            val t = raw?.trim().orEmpty()
            if (t.length < 2 || !t.startsWith("\"")) return t
            return runCatching { org.json.JSONArray("[$t]").getString(0) }.getOrDefault(t)
        }

        /** Reads token + device id from web.max.ru localStorage (as MRTT MaxOwnerDialog does). */
        val READ_SESSION_JS = """
            (() => {
                if (location.origin !== 'https://web.max.ru') return JSON.stringify({});
                const parse = v => { try { return JSON.parse(v); } catch (e) { return v; } };
                const auth = parse(localStorage.getItem('__oneme_auth'));
                const token = typeof auth === 'string' ? auth : auth && auth.token;
                if (typeof token !== 'string') return JSON.stringify({});
                const keys = ['__oneme_device_id', '__oneme_deviceId', 'oneme_device_id', 'deviceId', 'device_id', 'deviceID'];
                const fields = v => v && typeof v === 'object' ? [v.deviceId, v.device_id, v.deviceID, v.device && v.device.id] : [];
                const c = [...fields(auth)];
                for (const k of keys) { const v = parse(localStorage.getItem(k)); c.push(v, ...fields(v)); }
                for (const k of Object.keys(localStorage)) if (k.startsWith('__oneme_')) c.push(...fields(parse(localStorage.getItem(k))));
                const device = c.find(v => typeof v === 'string' && /^\S{4,128}${'$'}/.test(v));
                return JSON.stringify({token, device: device || '', url: location.href});
            })()
        """.trimIndent()
    }
}

data class MaxLoginState(
    val loading: Boolean = true,
    val signedIn: Boolean = false,
    val saved: Boolean = false,
    val groupId: String = "",
    val status: String = "Войдите в свой аккаунт MAX: номер телефона и код из SMS.",
)

@Composable
fun MaxLoginScreen(state: MaxLoginState, onDone: () -> Unit, onCancel: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Вход в MAX для qWDTT", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(state.status, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text("1. Войдите по номеру и SMS-коду.  2. (необязательно) откройте свою группу или чат.  3. «Готово».",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Токен и __oneme_device_id хранятся зашифрованными только на устройстве.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    TextButton(onClick = onCancel) { Text("Отмена") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDone, enabled = state.saved) { Text("Готово") }
                }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}
