package net.antibs.client.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.exp
import net.antibs.client.data.SelectionGlowStyle

/** Home server-row selection highlight settings, provided by AppRoot (default = [SelectionGlowStyle] defaults). */
internal val LocalSelectionGlow = staticCompositionLocalOf { SelectionGlowStyle() }

/**
 * Pure helpers for the L-shaped selection highlight (left edge + rounded bottom-left corner + bottom edge).
 * Path parameter t ∈ [0, 1]: 0 = top of the left edge, 1 = right end of the bottom edge.
 */
internal object SelectionGlowLogic {
    const val STYLE_GLINT = SelectionGlowStyle.STYLE_GLINT
    const val STYLE_PULSE = SelectionGlowStyle.STYLE_PULSE
    const val STYLE_STATIC = SelectionGlowStyle.STYLE_STATIC
    const val STYLE_CLASSIC = SelectionGlowStyle.STYLE_CLASSIC

    /** One full glint pass (top-left → bottom-right) in ms. */
    fun glintPeriodMs(speed: String?): Int = when (SelectionGlowStyle.normalizeSpeed(speed)) {
        SelectionGlowStyle.SPEED_SLOW -> 4200
        SelectionGlowStyle.SPEED_FAST -> 1600
        else -> 2600
    }

    /** One full pulse (dim → bright → dim) in ms. */
    fun pulsePeriodMs(speed: String?): Int = when (SelectionGlowStyle.normalizeSpeed(speed)) {
        SelectionGlowStyle.SPEED_SLOW -> 3600
        SelectionGlowStyle.SPEED_FAST -> 1300
        else -> 2200
    }

    /** Fade of the selection in / out when the chosen server changes, ms (the line "moves" by fading out / drawing in). */
    fun switchMs(speed: String?): Int = when (SelectionGlowStyle.normalizeSpeed(speed)) {
        SelectionGlowStyle.SPEED_SLOW -> 650
        SelectionGlowStyle.SPEED_FAST -> 260
        else -> 420
    }

    fun isClassic(p: SelectionGlowStyle): Boolean = SelectionGlowStyle.normalizeStyle(p.style) == STYLE_CLASSIC

    fun isAnimatedStyle(p: SelectionGlowStyle): Boolean =
        SelectionGlowStyle.normalizeStyle(p.style).let { it == STYLE_GLINT || it == STYLE_PULSE }

    /** Whether the infinite animation should run: animated style, motion allowed (system / lifecycle), row visible. */
    fun shouldRun(p: SelectionGlowStyle, motionOk: Boolean, visible: Boolean): Boolean =
        isAnimatedStyle(p) && motionOk && visible

    fun resolveColor(key: String?, accent: Color): Color {
        val k = SelectionGlowStyle.normalizeColor(key)
        return if (k == SelectionGlowStyle.COLOR_AUTO || k == "accent") accent else Color(Accent.argbOf(k).toInt())
    }

    fun colorLabel(key: String?): String {
        val k = SelectionGlowStyle.normalizeColor(key)
        return if (k == SelectionGlowStyle.COLOR_AUTO || k == "accent") "Авто (акцент)" else Accent.label(k)
    }

    /** Brightness multiplier of the base line for the pulse style at [phase] ∈ [0, 1). */
    fun pulseFactor(phase: Float): Float {
        val s = (1f - kotlin.math.cos(2.0 * PI * phase).toFloat()) / 2f // 0 → 1 → 0
        return 0.55f + 0.45f * s
    }

    /**
     * Glint position along the path for [phase] ∈ [0, 1): starts before the path (off the top) and ends past its end,
     * so the highlight enters and leaves smoothly.
     */
    fun glintCenter(phase: Float, margin: Float = 0.25f): Float = -margin + phase * (1f + 2f * margin)

    /** Extra brightness (0..1) of the glint at path position [t] when the glint is centred at [center]. */
    fun glintAt(t: Float, center: Float, width: Float = 0.16f): Float {
        val d = (t - center) / width
        return exp(-d * d * 2.2f)
    }

    /** Soft fade at both ends of the L so the top and right edges stay (almost) without a border. */
    fun endFade(t: Float, fade: Float = 0.14f): Float {
        val a = (t / fade).coerceIn(0f, 1f)
        val b = ((1f - t) / fade).coerceIn(0f, 1f)
        val s = minOf(a, b)
        return s * s * (3f - 2f * s)
    }

    /** Portion of the L drawn while the selection fades in ([appear] 0..1): the line draws itself from the top-left. */
    fun drawnFraction(appear: Float): Float = 0.25f + 0.75f * appear.coerceIn(0f, 1f)
}
