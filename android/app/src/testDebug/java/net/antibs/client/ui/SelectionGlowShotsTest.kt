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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import net.antibs.client.data.SelectionGlowStyle
import net.antibs.client.data.Subscription
import net.antibs.client.engine.ThemeMode
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Selection-glow shots (ABS_SHOTS=1) → /workspace/polish_shots/anim (override with SHOTS_DIR). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class SelectionGlowShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private var dir = System.getenv("SHOTS_DIR") ?: "/workspace/polish_shots/anim"

    private fun shot(theme: ThemeMode, name: String, phase: Float? = null, content: @Composable () -> Unit) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        SelectionGlowHooks.fixedPhase = phase
        try {
            rule.mainClock.autoAdvance = false
            rule.setContent {
                AntiBSTheme(theme) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
            rule.mainClock.advanceTimeBy(1000)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(80)
            val v = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir).mkdirs()
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            SelectionGlowHooks.fixedPhase = null
        }
    }

    private val sub = Subscription(
        id = "s1", url = "https://example.com/sub", title = "🇪🇺 Основная подписка",
        upload = 3L shl 30, download = 9L shl 30, total = 150L shl 30, expireEpoch = 1_798_000_000,
    )

    /** The Home server-list canvas as built by Screens.kt: header + rows, no gaps, settings-style dividers. */
    @Composable
    private fun homeList(compact: Boolean, prefs: SelectionGlowStyle = SelectionGlowStyle()) {
        val ok = Color(0xFF22C55E)
        CompositionLocalProvider(LocalSelectionGlow provides prefs) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
              ServerListCanvas {
                SubCard(sub, realServers = 10, refreshing = false, pinging = false, nowSec = 1_762_732_800, expanded = true,
                    onToggle = {}, onRefresh = {}, onPing = {}, onDelete = {}, onCopy = {})
                ServerCanvasDivider()
                ServerRow(flag = "⚡", title = "Автовыбор сервера", subtitle = "", badge = "Автовыбор", ping = "77 мс", pingColor = ok, selected = false, compact = compact, onClick = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = compact, onClick = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality", ping = "92 мс", pingColor = ok, selected = true, compact = compact, onClick = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇳🇱", title = "Нидерланды", subtitle = "", badge = "Hysteria2", ping = "118 мс", pingColor = ok, selected = false, compact = compact, onClick = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇷🇺", title = "⇄🇵🇱 Варшава", subtitle = "", badge = "Цепь", ping = "64 мс", pingColor = ok, selected = false, compact = compact, onClick = {})
              }
            }
        }
    }

    @Composable
    private fun stylesGrid() {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectionGlowStyle.styleOptions.forEach { (id, label) ->
                Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                val ok = Color(0xFF22C55E)
                CompositionLocalProvider(LocalSelectionGlow provides SelectionGlowStyle(style = id)) {
                  ServerListCanvas {
                    SubCard(sub, realServers = 3, refreshing = false, pinging = false, nowSec = 1_762_732_800, expanded = true,
                        onToggle = {}, onRefresh = {}, onPing = {}, onDelete = {}, onCopy = {})
                    GroupReveal(true) {
                        Column(Modifier.fillMaxWidth()) {
                            ServerCanvasDivider()
                            ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                            ServerCanvasDivider()
                            ServerRow(flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality", ping = "92 мс", pingColor = ok, selected = true, compact = false, onClick = {})
                        }
                    }
                  }
                }
            }
        }
    }

    @Composable
    private fun groups(firstProgress: Float) {
        val ok = Color(0xFF22C55E)
        CompositionLocalProvider(LocalSelectionGlow provides SelectionGlowStyle()) {
          Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GroupRevealHooks.fixedProgress = if (firstProgress >= 1f) null else firstProgress
            ServerListCanvas {
                SubCard(sub, realServers = 10, refreshing = false, pinging = false, nowSec = 1_762_732_800, expanded = true,
                    onToggle = {}, onRefresh = {}, onPing = {}, onDelete = {}, onCopy = {})
                GroupReveal(true) {
                    Column(Modifier.fillMaxWidth()) {
                        ServerCanvasDivider()
                        ServerRow(flag = "⚡", title = "Автовыбор сервера", subtitle = "", badge = "Автовыбор", ping = "77 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                        ServerCanvasDivider()
                        ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                        ServerCanvasDivider()
                        ServerRow(flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality", ping = "92 мс", pingColor = ok, selected = true, compact = false, onClick = {})
                        ServerCanvasDivider()
                        ServerRow(flag = "🇳🇱", title = "Нидерланды", subtitle = "", badge = "Hysteria2", ping = "118 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                    }
                }
            }
            GroupRevealHooks.fixedProgress = null
            ServerListCanvas {
                SubCard(sub.copy(id = "s2", title = "Рабочая подписка"), realServers = 5, refreshing = false, pinging = false, nowSec = 1_762_732_800, expanded = false,
                    onToggle = {}, onRefresh = {}, onPing = {}, onDelete = {}, onCopy = {})
                GroupReveal(false) {
                    ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                }
            }
          }
        }
    }

    @Test fun groupExpandedDark() = shot(ThemeMode.DARK, "group_expanded_dark", phase = 0.45f) { groups(1f) }
    @Test fun groupExpandedLight() = shot(ThemeMode.LIGHT, "group_expanded_light", phase = 0.45f) { groups(1f) }
    @Test fun groupMidDark() = shot(ThemeMode.DARK, "group_mid_expand_dark", phase = 0.45f) { groups(0.45f) }
    @Test fun groupMidLight() = shot(ThemeMode.LIGHT, "group_mid_expand_light", phase = 0.45f) { groups(0.45f) }

    @Test fun selectedDark() = shot(ThemeMode.DARK, "selected_dark", phase = 0.45f) { homeList(false) }
    @Test fun selectedLight() = shot(ThemeMode.LIGHT, "selected_light", phase = 0.45f) { homeList(false) }
    @Test fun compactDark() = shot(ThemeMode.DARK, "compact_dark", phase = 0.45f) { homeList(true) }
    @Test fun compactLight() = shot(ThemeMode.LIGHT, "compact_light", phase = 0.45f) { homeList(true) }
    @Test fun stylesDark() = shot(ThemeMode.DARK, "styles_dark", phase = 0.45f) { stylesGrid() }
    @Test fun glint1() = shot(ThemeMode.DARK, "glint_phase_1", phase = 0.15f) { homeList(false) }
    @Test fun glint2() = shot(ThemeMode.DARK, "glint_phase_2", phase = 0.45f) { homeList(false) }
    @Test fun glint3() = shot(ThemeMode.DARK, "glint_phase_3", phase = 0.75f) { homeList(false) }
    @Test fun settings() = shot(ThemeMode.DARK, "settings_selection_glow") {
        val vm = AppViewModel(rule.activity.application)
        SelectionGlowPage(vm, onBack = {})
    }

    // ───────── menus: L-line on grouped settings cards + Settings home collapsed by default ─────────
    private fun menuShot(theme: ThemeMode, name: String, section: String, expand: List<String> = emptyList()) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        SelectionGlowHooks.fixedPhase = 0.45f
        val prevDir = dir
        dir = "$prevDir/menus"
        try {
            val vm = AppViewModel(rule.activity.application)
            rule.setContent {
                AntiBSTheme(theme) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        SettingsHome(vm, vm.ui.value, {}, {}, section)
                    }
                }
            }
            rule.waitForIdle()
            expand.forEach { t -> rule.onNodeWithText(t).performClick(); rule.waitForIdle() }
            rule.mainClock.advanceTimeBy(800)
            rule.waitForIdle()
            val v = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir).mkdirs()
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            dir = prevDir
            SelectionGlowHooks.fixedPhase = null
        }
    }

    @Test fun menusHomeDark() = menuShot(ThemeMode.DARK, "settings_home_dark", "Settings")
    @Test fun menusHomeLight() = menuShot(ThemeMode.LIGHT, "settings_home_light", "Settings")
    @Test fun menusCoresDark() = menuShot(ThemeMode.DARK, "cores_qwdtt_expanded_dark", "SetCores", listOf("qWDTT (VK TURN)"))
    @Test fun menusCoresLight() = menuShot(ThemeMode.LIGHT, "cores_qwdtt_expanded_light", "SetCores", listOf("qWDTT (VK TURN)"))
    @Test fun menusInterfaceDark() = menuShot(ThemeMode.DARK, "interface_dark", "Interface")
    @Test fun menusInterfaceLight() = menuShot(ThemeMode.LIGHT, "interface_light", "Interface")
}
