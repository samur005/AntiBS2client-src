package net.antibs.client.ui

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import net.antibs.client.data.AdvancedSettings
import net.antibs.client.data.SelectionGlowStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionGlowLogicTest {
    private val accent = Color(0xFF4C8DFF)

    @Test fun defaultsAreGlintNormalAccent() {
        val d = SelectionGlowStyle()
        assertEquals("glint", d.style)
        assertEquals("normal", d.speed)
        assertEquals("auto", d.color)
        assertEquals(d, AdvancedSettings().selectionGlow)
        assertEquals(accent, SelectionGlowLogic.resolveColor(d.color, accent))
        assertEquals("Бегущий блик", SelectionGlowStyle.styleLabel(d.style))
        assertEquals("Обычно", SelectionGlowStyle.speedLabel(d.speed))
    }

    @Test fun normalizationFallsBackToDefaults() {
        assertEquals("glint", SelectionGlowStyle.normalizeStyle(null))
        assertEquals("glint", SelectionGlowStyle.normalizeStyle("weird"))
        assertEquals("pulse", SelectionGlowStyle.normalizeStyle(" Pulse "))
        assertEquals("classic", SelectionGlowStyle.normalizeStyle("classic"))
        assertEquals("static", SelectionGlowStyle.normalizeStyle("static"))
        assertEquals("normal", SelectionGlowStyle.normalizeSpeed("x"))
        assertEquals("fast", SelectionGlowStyle.normalizeSpeed("FAST"))
        assertEquals("auto", SelectionGlowStyle.normalizeColor("magenta"))
        assertEquals("purple", SelectionGlowStyle.normalizeColor("purple"))
        assertEquals("Классическая рамка", SelectionGlowStyle.styleLabel("classic"))
        assertEquals("Без анимации", SelectionGlowStyle.styleLabel("static"))
    }

    @Test fun serializationRoundTripAndOldBackups() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val a = AdvancedSettings(selectionGlow = SelectionGlowStyle(style = "pulse", speed = "slow", color = "pink"))
        val text = json.encodeToString(AdvancedSettings.serializer(), a)
        assertTrue(text.contains("\"selectionGlow\""))
        assertEquals(a.selectionGlow, json.decodeFromString(AdvancedSettings.serializer(), text).selectionGlow)
        // Backup from an older version without the key → defaults.
        val old = json.decodeFromString(AdvancedSettings.serializer(), "{\"homeUrlTest\":false}")
        assertEquals(SelectionGlowStyle(), old.selectionGlow)
        assertTrue(old.selectionGlow.serversLine)
        assertTrue(old.selectionGlow.menusLine)
        // Toggles survive a backup round trip.
        val off = AdvancedSettings(selectionGlow = SelectionGlowStyle(serversLine = false, menusLine = false))
        val back = json.decodeFromString(AdvancedSettings.serializer(), json.encodeToString(AdvancedSettings.serializer(), off))
        assertFalse(back.selectionGlow.serversLine)
        assertFalse(back.selectionGlow.menusLine)
    }

    @Test fun animationRules() {
        val glint = SelectionGlowStyle()
        assertTrue(SelectionGlowLogic.shouldRun(glint, motionOk = true, visible = true))
        assertFalse(SelectionGlowLogic.shouldRun(glint, motionOk = false, visible = true))
        assertFalse(SelectionGlowLogic.shouldRun(glint, motionOk = true, visible = false))
        assertFalse(SelectionGlowLogic.shouldRun(SelectionGlowStyle(style = "static"), true, true))
        assertFalse(SelectionGlowLogic.shouldRun(SelectionGlowStyle(style = "classic"), true, true))
        assertTrue(SelectionGlowLogic.isClassic(SelectionGlowStyle(style = "classic")))
        assertTrue(SelectionGlowLogic.glintPeriodMs("slow") > SelectionGlowLogic.glintPeriodMs("normal"))
        assertTrue(SelectionGlowLogic.glintPeriodMs("normal") > SelectionGlowLogic.glintPeriodMs("fast"))
        assertTrue(SelectionGlowLogic.pulsePeriodMs("slow") > SelectionGlowLogic.pulsePeriodMs("fast"))
    }

    @Test fun pathProfiles() {
        // ends of the L fade out, middle stays full
        assertEquals(0f, SelectionGlowLogic.endFade(0f), 1e-4f)
        assertEquals(1f, SelectionGlowLogic.endFade(0.5f), 1e-4f)
        assertEquals(0f, SelectionGlowLogic.endFade(1f), 1e-4f)
        // glint travels from before the start to past the end
        assertTrue(SelectionGlowLogic.glintCenter(0f) < 0f)
        assertTrue(SelectionGlowLogic.glintCenter(1f) > 1f)
        assertTrue(SelectionGlowLogic.glintAt(0.5f, 0.5f) > 0.99f)
        assertTrue(SelectionGlowLogic.glintAt(0.9f, 0.2f) < 0.01f)
        // pulse stays within 0.55..1
        for (i in 0..20) {
            val p = SelectionGlowLogic.pulseFactor(i / 20f)
            assertTrue(p in 0.55f - 1e-4f..1f + 1e-4f)
        }
        // the line draws itself while appearing
        assertTrue(SelectionGlowLogic.drawnFraction(0f) < SelectionGlowLogic.drawnFraction(1f))
        assertEquals(1f, SelectionGlowLogic.drawnFraction(1f), 1e-4f)
    }
}
