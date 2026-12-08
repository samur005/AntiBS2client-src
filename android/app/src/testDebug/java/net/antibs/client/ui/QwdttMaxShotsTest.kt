package net.antibs.client.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.io.File
import net.antibs.client.engine.ThemeMode
import net.antibs.client.vk.MaxLoginScreen
import net.antibs.client.vk.MaxLoginState
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** MAX login + merged qWDTT section shots (ABS_SHOTS=1) → /workspace/polish_shots/max. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h1300dp-xxhdpi")
class QwdttMaxShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val dir = System.getenv("SHOTS_DIR") ?: "/workspace/polish_shots/max"

    private fun settings(section: String, auth: String? = null, theme: ThemeMode = ThemeMode.DARK): AppViewModel {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        val vm = AppViewModel(rule.activity.application)
        if (auth != null) vm.setQwdtt(auth = auth)
        rule.setContent { AntiBSTheme(theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SettingsHome(vm, vm.ui.value, {}, {}, section) } } }
        rule.waitForIdle(); Thread.sleep(300); rule.waitForIdle()
        return vm
    }

    private fun scrollTo(text: String) {
        rule.onAllNodesWithText(text).onFirst().performScrollTo(); rule.waitForIdle(); Thread.sleep(300)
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

    private fun login(state: MaxLoginState, name: String) {
        Assume.assumeTrue(System.getenv("ABS_SHOTS") == "1")
        rule.setContent {
            AntiBSTheme(ThemeMode.DARK) {
                MaxLoginScreen(state, {}, {}) {
                    // Robolectric cannot render a real WebView; this box stands for the web.max.ru sign-in page.
                    Box(Modifier.fillMaxSize().background(Color(0xFFF2F3F5)), contentAlignment = Alignment.Center) {
                        Text("web.max.ru — вход по номеру телефона и SMS-коду\n(здесь открывается страница MAX)", color = Color(0xFF333333))
                    }
                }
            }
        }
        rule.waitForIdle(); save(name)
    }

    @Test fun after_tunnelCard() { settings("Settings"); expandSettingsCard("Настройки туннеля", mainHub = true); scrollTo("Ядра и протоколы"); save("after_settings_tunnel_no_deploy") }
    @Test fun after_qwdttTeams() { settings("SetCores", auth = "teams"); scrollTo("Режим авторизации"); save("after_qwdtt_teams") }
    @Test fun after_qwdttMax() { settings("SetCores", auth = "max"); scrollTo("Аккаунт MAX"); save("after_qwdtt_max_mode") }
    @Test fun after_authDialogMax() { settings("SetCores", auth = "max"); click("Сервис для подключения"); save("after_qwdtt_auth_dialog_max") }
    @Test fun after_hashesTeams() { settings("SetCores"); scrollTo("Проверить хеши"); save("after_hashes_teams") }
    @Test fun after_hashesAccount() { settings("SetCores", auth = "account"); scrollTo("Сгенерировать хеш"); save("after_hashes_account_generate") }
    @Test fun after_hashesAccountNoVk() { settings("SetCores", auth = "account"); click("Сгенерировать хеш"); save("after_hashes_account_generate_not_bound") }
    @Test fun after_deploy() { settings("SetCores"); scrollTo("Деплой на VPS"); save("after_defaults_and_deploy") }
    @Test fun after_light() { settings("SetCores", auth = "max", theme = ThemeMode.LIGHT); scrollTo("Аккаунт MAX"); save("after_qwdtt_max_mode_light") }
    @Test fun maxLoginStart() = login(MaxLoginState(loading = false), "max_login_screen")
    @Test fun maxLoginSaved() = login(MaxLoginState(loading = false, signedIn = true, saved = true,
        status = "Вход выполнен, токен и устройство сохранены. Можно нажать «Готово» или открыть свою группу/чат в MAX."), "max_login_signed_in")
}
