package net.antibs.client.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 2.3.37: Graceful Russian fallbacks for Android TV, car head units, and 32-bit ARM devices where
 * system components (VPN consent dialog, WebView) or specific native protocols may be unavailable.
 */
object DeviceCompat {
    fun vpnConsentUnavailableMessage(detail: String? = null): String {
        val base = "На этой прошивке отсутствует системное окно разрешения VPN (com.android.vpndialogs) — это часто встречается на Android TV и магнитолах. Включите режим «Прокси» в Настройках → Настройки туннеля → Режим работы, либо выдайте разрешение VPN через ADB."
        return if (detail.isNullOrBlank()) base else "$base ($detail)"
    }

    fun webViewUnavailableMessage(serviceName: String): String =
        "На этом устройстве отсутствует или отключён системный WebView, необходимый для входа в $serviceName. Установите «Android System WebView» (или браузер с WebView), либо используйте анонимный режим VK Teams."

    fun unsupportedProtocolOnAbiMessage(protocolName: String, abi: String = primaryAbi()): String =
        "$protocolName недоступен на этой архитектуре процессора ($abi)."

    fun primaryAbi(): String =
        Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() } ?: "armeabi-v7a"

    fun isNaiveUnsupportedError(error: String?): Boolean {
        val e = error?.lowercase() ?: return false
        return e.contains("naive") && (
            e.contains("not included") ||
                e.contains("unknown outbound") ||
                e.contains("unsupported") ||
                e.contains("build tag")
            )
    }

    /** Fallback UI for WebView-based login activities when Android System WebView is missing or broken. */
    fun showWebViewMissingUi(activity: Activity, serviceName: String) {
        val dp = activity.resources.displayMetrics.density
        val pad = (24 * dp).toInt()
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Color.parseColor("#12151C"))
            isFillViewport = true
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        val title = TextView(activity).apply {
            text = "WebView недоступен"
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val msg = TextView(activity).apply {
            text = webViewUnavailableMessage(serviceName)
            setTextColor(Color.parseColor("#C8D0DC"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, (14 * dp).toInt(), 0, (24 * dp).toInt())
        }
        val close = Button(activity).apply {
            text = "Закрыть"
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener {
                activity.setResult(Activity.RESULT_CANCELED)
                activity.finish()
            }
        }
        box.addView(title)
        box.addView(msg)
        box.addView(close)
        scroll.addView(box)
        activity.setContentView(scroll)
        close.requestFocus()
    }
}
