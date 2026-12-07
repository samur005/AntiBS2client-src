package net.antibs.client.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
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

/** «Сервис для подключения» VK / MAX shots (ABS_SHOTS=1) → /workspace/polish_shots/max. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h1300dp-xxhdpi")
class QwdttServiceShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val dir = System.getenv("SHOTS_DIR") ?: "/workspace/polish_shots/max"

    private fun show(auth: String, theme: ThemeMode) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        val vm = AppViewModel(rule.activity.application)
        vm.setQwdtt(auth = auth)
        rule.setContent { AntiBSTheme(theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SettingsHome(vm, vm.ui.value, {}, {}, "SetCores") } } }
        rule.waitForIdle(); Thread.sleep(300); rule.waitForIdle()
        rule.onAllNodesWithText("Сервис для подключения").onFirst().performScrollTo()
        rule.waitForIdle(); Thread.sleep(300)
    }

    private fun click(text: String) {
        rule.onAllNodesWithText(text).onFirst().performScrollTo(); rule.onAllNodesWithText(text).onFirst().performClick()
        rule.waitForIdle(); Thread.sleep(400)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val v = (rule.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view.rootView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        File(dir).mkdirs(); File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun serviceVkDark() { show("teams", ThemeMode.DARK); save("service_vk_dark") }
    @Test fun serviceVkLight() { show("teams", ThemeMode.LIGHT); save("service_vk_light") }
    @Test fun serviceMaxDark() { show("max", ThemeMode.DARK); save("service_max_dark") }
    @Test fun serviceMaxLight() { show("max", ThemeMode.LIGHT); save("service_max_light") }
    @Test fun serviceDialogDark() { show("teams", ThemeMode.DARK); click("Сервис для подключения"); save("service_dialog_dark") }
    @Test fun serviceDialogLight() { show("max", ThemeMode.LIGHT); click("Сервис для подключения"); save("service_dialog_light") }
}
