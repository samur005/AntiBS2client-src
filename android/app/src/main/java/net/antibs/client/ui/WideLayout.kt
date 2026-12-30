package net.antibs.client.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 2.3.37: Adaptive width classes (Material 3 WindowWidthSizeClass breakpoints) for phones,
 * car head units (1024×600 mdpi, 1280×720 mdpi/tvdpi), tablets, and Android TV (1920×1080).
 * Compact (< 600 dp) keeps the phone layout and scaling unchanged.
 */
enum class WindowWidthClass { COMPACT, MEDIUM, EXPANDED }

object WideLayout {
    const val MEDIUM_MIN_DP = 600
    const val EXPANDED_MIN_DP = 840
    const val TWO_PANE_SETTINGS_MIN_DP = 720
    const val MAX_SINGLE_COLUMN_DP = 720
    const val MAX_CARD_DP = 520
    const val MAX_DIALOG_DP = 560

    fun widthClass(widthDp: Int): WindowWidthClass = when {
        widthDp >= EXPANDED_MIN_DP -> WindowWidthClass.EXPANDED
        widthDp >= MEDIUM_MIN_DP -> WindowWidthClass.MEDIUM
        else -> WindowWidthClass.COMPACT
    }

    /** NavigationRail replaces the bottom bar on Medium/Expanded widths and on Android TV. */
    fun useRail(widthDp: Int, isTv: Boolean): Boolean =
        isTv || widthClass(widthDp) != WindowWidthClass.COMPACT

    /** Home uses a two-pane split (banner + power on left, server list on right) on wide screens and TV. */
    fun useTwoPaneHome(widthDp: Int, isTv: Boolean): Boolean =
        isTv || widthClass(widthDp) != WindowWidthClass.COMPACT

    /** Settings uses a two-pane split (hub on left, active settings page on right) on wide screens and TV. */
    fun useTwoPaneSettings(widthDp: Int, isTv: Boolean): Boolean =
        isTv || widthDp >= TWO_PANE_SETTINGS_MIN_DP

    /**
     * Density scale factor for [AdaptiveUi]:
     * - Android TV: [TvMode.scale] (unchanged)
     * - Compact phones (< 600 dp): [UiScale.scale] (unchanged)
     * - Wide non-TV screens (car head units 1024×600 / 1280×720, tablets): gentle height-based scale
     *   so low-density landscape head units keep comfortable vertical room without tiny or oversized controls.
     */
    fun adaptiveScale(widthDp: Int, heightDp: Int, isTv: Boolean): Float = when {
        isTv -> TvMode.scale(widthDp, heightDp)
        widthClass(widthDp) == WindowWidthClass.COMPACT -> UiScale.scale(widthDp, heightDp)
        heightDp <= 0 -> 1f
        else -> (heightDp / 560f).coerceIn(0.88f, 1.08f)
    }
}

val LocalWindowWidthClass = staticCompositionLocalOf { WindowWidthClass.COMPACT }
val LocalIsWide = staticCompositionLocalOf { false }
val LocalTwoPaneSettings = staticCompositionLocalOf { false }
val LocalInTwoPaneDetail = staticCompositionLocalOf { false }
