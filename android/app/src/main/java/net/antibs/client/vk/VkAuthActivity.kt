package net.antibs.client.vk

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity

class VkAuthActivity : ComponentActivity() {
    private var done = false
    private lateinit var startState: String

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход в ВКонтакте"
        startState = java.util.UUID.randomUUID().toString()
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.javaScriptCanOpenWindowsAutomatically = false
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                maybeFinish(request.url?.toString())
                return done
            }
            @Deprecated("deprecated")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                maybeFinish(url)
                return done
            }
            override fun onPageFinished(view: WebView, url: String?) {
                maybeFinish(url)
                // Fragment is often only visible via JS location after the page loads.
                view.evaluateJavascript("(function(){return location.href;})()") { href ->
                    maybeFinish(href?.trim('"')?.replace("\\/", "/")?.replace("\\u003d", "="))
                }
            }
        }
        setContentView(wv)
        wv.loadUrl(VkOAuth.authorizeUrl(startState))
    }

    private fun maybeFinish(url: String?) {
        if (done) return
        when (val r = VkOAuth.parseRedirect(url)) {
            VkOAuth.Redirect.NotRedirect -> return
            is VkOAuth.Redirect.Denied -> {
                done = true
                Toast.makeText(this, "Вход отменён", Toast.LENGTH_SHORT).show()
                setResult(RESULT_CANCELED)
                finish()
            }
            is VkOAuth.Redirect.Success -> {
                done = true
                val cookies = CookieManager.getInstance().getCookie("https://vk.ru").orEmpty()
                val exp = VkOAuth.expiresAtMs(System.currentTimeMillis(), r.token.expiresInSec)
                VkAccountStore.get(this).saveLogin(r.token.accessToken, r.token.userId, exp, cookies)
                setResult(RESULT_OK)
                finish()
            }
        }
    }
}
