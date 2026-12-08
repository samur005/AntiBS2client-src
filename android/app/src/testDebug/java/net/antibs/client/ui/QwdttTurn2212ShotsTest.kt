package net.antibs.client.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.io.File
import net.antibs.client.engine.ThemeMode
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** qWDTT settings shots (ABS_SHOTS=1): auth mode, streams, DNS presets, call mode. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp-xxhdpi")
class QwdttTurn2212ShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val dir = System.getenv("SHOTS_DIR") ?: "/workspace/polish_shots/2212"

    private fun show(vm: AppViewModel, theme: ThemeMode) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        vm.setQwdtt(auth = "teams") // 2.3.11: «Режим авторизации» is shown only for service VK
        rule.setContent { AntiBSTheme(theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SettingsHome(vm, vm.ui.value, {}, {}, "SetCores") } } }
        rule.waitForIdle()
        rule.onAllNodesWithText("Режим авторизации").onFirst().performScrollTo()
        rule.waitForIdle()
    }

    private fun save(name: String) {
        val v = (rule.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view.rootView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        File(dir).mkdirs(); File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun openDialog(row: String) {
        rule.onAllNodesWithText(row).onFirst().performScrollTo()
        rule.onAllNodesWithText(row).onFirst().performClick()
        rule.waitForIdle()
        Thread.sleep(400)
    }

    @Test fun defaultsDark() { show(AppViewModel(rule.activity.application), ThemeMode.DARK); save("qwdtt_settings_defaults_dark") }
    @Test fun defaultsLight() { show(AppViewModel(rule.activity.application), ThemeMode.LIGHT); save("qwdtt_settings_defaults_light") }
    @Test fun authDialog() { show(AppViewModel(rule.activity.application), ThemeMode.DARK); openDialog("Режим авторизации"); save("qwdtt_auth_dialog_dark") }
    @Test fun streamsDialog() { show(AppViewModel(rule.activity.application), ThemeMode.DARK); openDialog("Потоки"); save("qwdtt_streams_dialog_dark") }
    @Test fun dnsDialog() { show(AppViewModel(rule.activity.application), ThemeMode.DARK); openDialog("DNS для qWDTT"); save("qwdtt_dns_dialog_dark") }
    @Test fun callDialog() { show(AppViewModel(rule.activity.application), ThemeMode.DARK); openDialog("Режим звонка"); save("qwdtt_call_dialog_dark") }
}
