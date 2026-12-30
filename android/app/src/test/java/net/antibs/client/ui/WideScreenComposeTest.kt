package net.antibs.client.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import net.antibs.client.engine.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class WideScreenComposeTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test
    @Config(sdk = [34], qualifiers = "w392dp-h850dp-xxhdpi")
    fun phoneUsesCompactAndBottomBar() {
        var wide = true
        var twoPane = true
        var cls = WindowWidthClass.EXPANDED
        rule.setContent {
            AntiBSTheme(ThemeMode.DARK) {
                wide = LocalIsWide.current
                twoPane = LocalTwoPaneSettings.current
                cls = LocalWindowWidthClass.current
                MainBottomBar(MainTab.Home, onSelect = {})
            }
        }
        rule.waitForIdle()
        assertFalse(wide)
        assertFalse(twoPane)
        assertEquals(WindowWidthClass.COMPACT, cls)
        rule.onNodeWithContentDescription(MainTab.Home.label).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1024dp-h600dp-mdpi")
    fun headUnit1024x600MdpiUsesWideRailAndTwoPane() {
        var wide = false
        var twoPane = false
        var cls = WindowWidthClass.COMPACT
        rule.setContent {
            AntiBSTheme(ThemeMode.DARK) {
                wide = LocalIsWide.current
                twoPane = LocalTwoPaneSettings.current
                cls = LocalWindowWidthClass.current
                MainSideRail(MainTab.Home, onSelect = {})
            }
        }
        rule.waitForIdle()
        assertTrue(wide)
        assertTrue(twoPane)
        assertEquals(WindowWidthClass.EXPANDED, cls)
        rule.onNodeWithText(MainTab.Home.label).assertIsDisplayed()
        rule.onNodeWithText(MainTab.Net.label).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w960dp-h540dp-tvdpi")
    fun headUnit1280x720TvdpiUsesWideRailAndTwoPane() {
        var wide = false
        var twoPane = false
        rule.setContent {
            AntiBSTheme(ThemeMode.DARK) {
                wide = LocalIsWide.current
                twoPane = LocalTwoPaneSettings.current
                MainSideRail(MainTab.Home, onSelect = {})
            }
        }
        rule.waitForIdle()
        assertTrue(wide)
        assertTrue(twoPane)
        rule.onNodeWithText(MainTab.Home.label).assertIsDisplayed()
        rule.onNodeWithText(MainTab.Shop.label).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi")
    fun androidTv1080pDetectsTvAndRendersSideRail() {
        var tv = false
        var wide = false
        var twoPane = false
        rule.setContent {
            AntiBSTheme(ThemeMode.DARK) {
                tv = LocalIsTv.current
                wide = LocalIsWide.current
                twoPane = LocalTwoPaneSettings.current
                MainSideRail(MainTab.Home, onSelect = {})
            }
        }
        rule.waitForIdle()
        assertTrue(tv)
        assertTrue(wide)
        assertTrue(twoPane)
        rule.onNodeWithText(MainTab.Home.label).assertIsDisplayed()
    }
}
