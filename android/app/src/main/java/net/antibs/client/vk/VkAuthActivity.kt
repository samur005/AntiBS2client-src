package net.antibs.client.vk

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Sign in on VK's website first, then request the implicit OAuth token.
 * Opening authorize immediately lands on VK ID, which in a WebView often shows
 * «Unknown method passed [3]». Fallback routes match the confirmed Rawline approach
 * (mobile login → mobile home → desktop login + desktop UA) without copying that code.
 */
class VkAuthActivity : ComponentActivity() {
    private var done = false
    private var oauthStarted = false
    private var retrying = false
    private var attempt = 0
    private var handledErrorOnAttempt = -1
    private lateinit var startState: String
    private var webView: WebView? = null
    private val web: WebView get() = webView!!
    private val handler = Handler(Looper.getMainLooper())
    private val watch = object : Runnable {
        override fun run() {
            val w = webView ?: return
            if (done || isDestroyed) return
            inspect(w.url)
            web.evaluateJavascript("(function(){try{return document.body?document.body.innerText:'';}catch(e){return '';}})()") { text ->
                if (VkOAuth.isUnknownMethodError(unescapeJs(text))) retryAfterUnknownMethod()
            }
            handler.postDelayed(this, 900)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход в ВКонтакте"
        startState = java.util.UUID.randomUUID().toString()
        val created = try {
            WebView(this)
        } catch (_: Throwable) {
            net.antibs.client.ui.DeviceCompat.showWebViewMissingUi(this, "ВКонтакте")
            return
        }
        webView = created
        applySettings(attempt)
        val cm = try {
            CookieManager.getInstance()
        } catch (_: Throwable) {
            net.antibs.client.ui.DeviceCompat.showWebViewMissingUi(this, "ВКонтакте")
            return
        }
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString().orEmpty()
                if (url.startsWith("intent://") || url.startsWith("vk://")) return true
                inspect(url)
                return done
            }
            @Deprecated("deprecated")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (url.startsWith("intent://") || url.startsWith("vk://")) return true
                inspect(url)
                return done
            }
            override fun onPageFinished(view: WebView, url: String?) {
                inspect(url)
                view.evaluateJavascript("(function(){return location.href;})()") { href ->
                    inspect(unescapeJs(href))
                }
                view.evaluateJavascript("(function(){try{return document.body?document.body.innerText:'';}catch(e){return '';}})()") { text ->
                    if (VkOAuth.isUnknownMethodError(unescapeJs(text))) retryAfterUnknownMethod()
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                if (VkOAuth.isUnknownMethodError(message)) {
                    result?.cancel()
                    retryAfterUnknownMethod()
                    return true
                }
                return false
            }
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = view
                resultMsg.sendToTarget()
                return true
            }
        }
        setContentView(web)
        web.loadUrl(VkOAuth.loginStartUrl(attempt), VkOAuth.AUTH_HEADERS)
        handler.postDelayed(watch, 900)
    }

    override fun onDestroy() {
        handler.removeCallbacks(watch)
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    private fun applySettings(route: Int) {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.databaseEnabled = true
        web.settings.javaScriptCanOpenWindowsAutomatically = true
        web.settings.setSupportMultipleWindows(true)
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.loadWithOverviewMode = true
        web.settings.useWideViewPort = true
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        web.settings.userAgentString =
            if (VkOAuth.usesDesktopUserAgent(route)) VkOAuth.desktopUserAgent()
            else WebSettings.getDefaultUserAgent(this)
    }

    private fun inspect(url: String?) {
        if (done) return
        when (val r = VkOAuth.parseRedirect(url)) {
            VkOAuth.Redirect.NotRedirect -> {
                maybeStartOauth(url)
            }
            is VkOAuth.Redirect.Denied -> {
                done = true
                Toast.makeText(this, "Вход отменён", Toast.LENGTH_SHORT).show()
                setResult(RESULT_CANCELED)
                finish()
            }
            is VkOAuth.Redirect.Success -> {
                done = true
                val cookies = collectedCookies()
                val exp = VkOAuth.expiresAtMs(System.currentTimeMillis(), r.token.expiresInSec)
                VkAccountStore.get(this).saveLogin(r.token.accessToken, r.token.userId, exp, cookies)
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    private fun maybeStartOauth(url: String?) {
        if (done || oauthStarted) return
        if (!VkOAuth.sessionLoginComplete(url, collectedCookies())) return
        oauthStarted = true
        web.loadUrl(VkOAuth.authorizeUrl(startState), VkOAuth.AUTH_HEADERS)
    }

    private fun retryAfterUnknownMethod() {
        if (done || retrying || handledErrorOnAttempt == attempt) return
        handledErrorOnAttempt = attempt
        if (attempt >= VkOAuth.LOGIN_ROUTE_COUNT - 1) {
            done = true
            Toast.makeText(this, "Не удалось войти в VK. Попробуйте ещё раз.", Toast.LENGTH_LONG).show()
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        retrying = true
        attempt++
        oauthStarted = false
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        applySettings(attempt)
        Toast.makeText(this, "Пробуем другой вариант входа…", Toast.LENGTH_SHORT).show()
        web.loadUrl(VkOAuth.loginStartUrl(attempt), VkOAuth.AUTH_HEADERS)
        retrying = false
    }

    private fun collectedCookies(): String =
        VkOAuth.COOKIE_URLS.mapNotNull { CookieManager.getInstance().getCookie(it) }.joinToString("; ")

    private fun unescapeJs(raw: String?): String? {
        if (raw == null) return null
        var s = raw.trim()
        if (s.length >= 2 && s.first() == '"' && s.last() == '"') s = s.substring(1, s.length - 1)
        return s.replace("\\/", "/").replace("\\n", "\n").replace("\\u003d", "=").replace("\\\"", "\"")
    }
}
