package net.antibs.client.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import net.antibs.client.engine.ThemeMode
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.2.11 shots (ABS_SHOTS=1): Home server rows without the left radio/check.
 * Override output with SHOTS_DIR (used for before/after folders).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class Home2211ShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val dir = System.getenv("SHOTS_DIR") ?: "/workspace/polish_shots/2211"

    private fun shot(theme: ThemeMode, name: String, content: @Composable () -> Unit) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        rule.mainClock.autoAdvance = false
        rule.setContent { AntiBSTheme(theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(80)
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun rowList(compact: Boolean) {
        val ok = Color(0xFF22C55E)
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp)) {
            Text(
                if (compact) "Компактный список" else "Список серверов",
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            ServerRow(
                flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality",
                ping = "41 мс", pingColor = ok, selected = false, compact = compact, onClick = {}, onPing = {},
            )
            ServerRow(
                flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality",
                ping = "92 мс", pingColor = ok, selected = true, compact = compact, onClick = {}, onPing = {},
            )
            ServerRow(
                flag = "🇳🇱", title = "Нидерланды", subtitle = "", badge = "Hysteria2",
                ping = "118 мс", pingColor = ok, selected = false, compact = compact, onClick = {}, onPing = {},
            )
            ServerRow(
                flag = "⚡", title = "Автовыбор сервера", subtitle = "", badge = "Автовыбор",
                ping = "77 мс", pingColor = ok, selected = false, compact = compact, onClick = {}, onPing = {},
            )
            ServerRow(
                flag = "🇷🇺", title = "⇄🇵🇱 Варшава", subtitle = "", badge = "Цепь",
                ping = "64 мс", pingColor = ok, selected = false, compact = compact, onClick = {}, onPing = {},
            )
            ServerRow(
                flag = "🇷🇺", title = "⇄🇵🇱 Варшава", subtitle = "", badge = "Цепь",
                ping = "64 мс", pingColor = ok, selected = true, compact = compact, onClick = {}, onPing = {},
            )
        }
    }

    @Test fun rowsLight() = shot(ThemeMode.LIGHT, "rows_light") { rowList(false) }
    @Test fun rowsDark() = shot(ThemeMode.DARK, "rows_dark") { rowList(false) }
    @Test fun rowsCompactLight() = shot(ThemeMode.LIGHT, "rows_compact_light") { rowList(true) }
    @Test fun rowsCompactDark() = shot(ThemeMode.DARK, "rows_compact_dark") { rowList(true) }
}
