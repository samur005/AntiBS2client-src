package net.antibs.client.ui

import androidx.compose.ui.graphics.Color
import net.antibs.client.data.PowerButtonStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerButtonLogicTest {
    private val def = PowerButtonStyle()

    @Test fun defaultsAreCalmBreathAndMotionOn() {
        assertEquals(PowerButtonStyle.COLOR_AUTO, def.color)
        assertEquals(PowerButtonStyle.COLOR_AUTO, def.textColor)
        assertEquals(PowerButtonStyle.EFFECT_BREATH, def.effect)
        assertTrue(def.anim)
    }

    @Test fun normalizeFallsBackSafely() {
        assertEquals("auto", PowerButtonStyle.normalizeColor(null))
        assertEquals("accent", PowerButtonStyle.normalizeColor(" Accent "))
        assertEquals("teal", PowerButtonStyle.normalizeColor("teal"))
        assertEquals("auto", PowerButtonStyle.normalizeColor("magenta"))
        assertEquals("white", PowerButtonStyle.normalizeText("WHITE"))
        assertEquals("breath", PowerButtonStyle.normalizeEffect(null))
        assertEquals("none", PowerButtonStyle.normalizeEffect("none"))
        assertEquals("shimmer", PowerButtonStyle.normalizeEffect("shimmer"))
        assertEquals("Дыхание", PowerButtonStyle.effectLabel("breath"))
    }

    @Test fun livingEffectOnlyWhenConnectedHealthyVisibleAndAnimated() {
        assertTrue(PowerButtonLogic.shouldLive(true, false, def, motionOk = true, visible = true))
        assertFalse(PowerButtonLogic.shouldLive(false, false, def, true, true))
        assertFalse(PowerButtonLogic.shouldLive(true, true, def, true, true))
        assertFalse(PowerButtonLogic.shouldLive(true, false, def.copy(anim = false), true, true))
        assertFalse(PowerButtonLogic.shouldLive(true, false, def, motionOk = false, visible = true))
        assertFalse(PowerButtonLogic.shouldLive(true, false, def, true, visible = false))
        assertFalse(PowerButtonLogic.shouldLive(true, false, def.copy(effect = PowerButtonStyle.EFFECT_NONE), true, true))
        assertTrue(PowerButtonLogic.shouldLive(true, false, def.copy(effect = PowerButtonStyle.EFFECT_GLOW), true, true))
    }

    @Test fun checkedColorsApplyEvenWithoutMotion() {
        val accent = Color(0xFF22D3EE)
        val off = Color.Gray
        val prefs = def.copy(color = "pink", textColor = "black", anim = false)
        val fill = PowerButtonLogic.buttonFill(true, false, false, prefs, accent, off)
        assertEquals(Color(0xFFE91E63), fill)
        assertEquals(Color(0xFF0F172A), PowerButtonLogic.buttonText(true, false, false, prefs, fill, off))
        assertEquals(accent, PowerButtonLogic.buttonFill(true, false, false, prefs.copy(color = "accent"), accent, off))
    }

    @Test fun alertAndOffAppearancesKeepTheirStatusColors() {
        val accent = Color.Cyan
        val off = Color.Gray
        val prefs = def.copy(color = "pink", textColor = "black")
        assertEquals(Color(0xFF2E8B57), PowerButtonLogic.buttonFill(true, false, false, def, accent, off))
        assertEquals(Color(0xFFF9A825), PowerButtonLogic.buttonFill(false, true, false, prefs, accent, off))
        assertEquals(Color(0xFFB4232F), PowerButtonLogic.buttonFill(true, false, true, prefs, accent, off))
        assertEquals(off, PowerButtonLogic.buttonFill(false, false, false, prefs, accent, off))
        assertEquals(Color.White, PowerButtonLogic.buttonText(true, false, true, prefs, accent, off))
    }

    @Test fun animationsFollowToggleAndSystemFlag() {
        assertTrue(PowerButtonLogic.shouldAnimate(def, true))
        assertFalse(PowerButtonLogic.shouldAnimate(def, false))
        assertFalse(PowerButtonLogic.shouldAnimate(def.copy(anim = false), true))
    }
}
