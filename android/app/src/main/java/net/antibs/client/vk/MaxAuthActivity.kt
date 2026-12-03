package net.antibs.client.vk

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity

class MaxAuthActivity : ComponentActivity() {
    private var done = false
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wv: WebView
    private val poll = object : Runnable {
        override fun run() {
            if (done) return
            wv.evaluateJavascript(
                "(function(){try{return localStorage.getItem('__oneme_auth')||localStorage.getItem('__oneme_auth.token')||'';}catch(e){return '';}})()",
            ) { raw ->
                if (done) return@evaluateJavascript
                val unquoted = raw?.trim()?.trim('"')?.replace("\\\"", "\"")?.replace("\\\\", "\\")
                val token = MaxLoginParse.tokenFromStorage(unquoted)
                if (token != null) {
                    val group = MaxLoginParse.groupIdFromUrl(wv.url)
                    MaxAccountStore.get(this@MaxAuthActivity).save(token, group)
                    done = true
                    setResult(RESULT_OK)
                    finish()
                } else {
                    handler.postDelayed(this, 800)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход в MAX"
        wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                handler.removeCallbacks(poll)
                handler.postDelayed(poll, 400)
            }
        }
        setContentView(wv)
        wv.loadUrl("https://web.max.ru/")
        Toast.makeText(this, "Войдите в аккаунт MAX в открывшейся странице", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        super.onDestroy()
    }
}
