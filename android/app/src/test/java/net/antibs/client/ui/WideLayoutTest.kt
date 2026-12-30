package net.antibs.client.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WideLayoutTest {
    @Test fun phoneCompactStaysUnchanged() {
        assertEquals(WindowWidthClass.COMPACT, WideLayout.widthClass(392))
        assertEquals(WindowWidthClass.COMPACT, WideLayout.widthClass(599))
        assertFalse(WideLayout.useRail(392, isTv = false))
        assertFalse(WideLayout.useTwoPaneHome(392, isTv = false))
        assertFalse(WideLayout.useTwoPaneSettings(392, isTv = false))
        assertEquals(UiScale.scale(392, 850), WideLayout.adaptiveScale(392, 850, isTv = false), 0.0001f)
    }

    @Test fun mediumScreenUsesRailAndTwoPaneHome() {
        assertEquals(WindowWidthClass.MEDIUM, WideLayout.widthClass(600))
        assertEquals(WindowWidthClass.MEDIUM, WideLayout.widthClass(700))
        assertTrue(WideLayout.useRail(640, isTv = false))
        assertTrue(WideLayout.useTwoPaneHome(640, isTv = false))
        assertFalse(WideLayout.useTwoPaneSettings(640, isTv = false))
        assertTrue(WideLayout.useTwoPaneSettings(720, isTv = false))
    }

    @Test fun carHeadUnit1024x600Mdpi() {
        // 1024x600 @ mdpi (1.0) -> 1024x600 dp
        assertEquals(WindowWidthClass.EXPANDED, WideLayout.widthClass(1024))
        assertTrue(WideLayout.useRail(1024, isTv = false))
        assertTrue(WideLayout.useTwoPaneHome(1024, isTv = false))
        assertTrue(WideLayout.useTwoPaneSettings(1024, isTv = false))
        val scale = WideLayout.adaptiveScale(1024, 600, isTv = false)
        assertTrue("Expected scale in 0.88..1.08, got $scale", scale in 0.88f..1.08f)
    }

    @Test fun carHeadUnit1280x720TvdpiAndMdpi() {
        // 1280x720 @ tvdpi (1.331) -> ~960x540 dp; @ mdpi (1.0) -> 1280x720 dp
        for ((w, h) in listOf(960 to 540, 1280 to 720)) {
            assertEquals(WindowWidthClass.EXPANDED, WideLayout.widthClass(w))
            assertTrue(WideLayout.useRail(w, isTv = false))
            assertTrue(WideLayout.useTwoPaneHome(w, isTv = false))
            assertTrue(WideLayout.useTwoPaneSettings(w, isTv = false))
            val scale = WideLayout.adaptiveScale(w, h, isTv = false)
            assertTrue("Expected scale in 0.88..1.08 for ${w}x${h}, got $scale", scale in 0.88f..1.08f)
        }
    }

    @Test fun androidTv1920x1080() {
        // 1920x1080 @ xhdpi (2.0) -> 960x540 dp
        assertTrue(WideLayout.useRail(960, isTv = true))
        assertTrue(WideLayout.useTwoPaneHome(960, isTv = true))
        assertTrue(WideLayout.useTwoPaneSettings(960, isTv = true))
        assertEquals(TvMode.scale(960, 540), WideLayout.adaptiveScale(960, 540, isTv = true), 0.0001f)
    }

    @Test fun deviceCompatRussianMessages() {
        val vpnMsg = DeviceCompat.vpnConsentUnavailableMessage()
        assertTrue(vpnMsg.contains("com.android.vpndialogs"))
        assertTrue(vpnMsg.contains("Прокси"))

        val wvMsg = DeviceCompat.webViewUnavailableMessage("MAX")
        assertTrue(wvMsg.contains("WebView"))
        assertTrue(wvMsg.contains("MAX"))

        val abiMsg = DeviceCompat.unsupportedProtocolOnAbiMessage("OpenVPN", "armeabi-v7a")
        assertTrue(abiMsg.contains("OpenVPN"))
        assertTrue(abiMsg.contains("armeabi-v7a"))

        assertTrue(DeviceCompat.isNaiveUnsupportedError("FATAL: unknown outbound type: naive"))
        assertTrue(DeviceCompat.isNaiveUnsupportedError("naive outbound is not included in this build"))
        assertFalse(DeviceCompat.isNaiveUnsupportedError("connection refused"))
    }
}
