package net.antibs.client.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxWidth
import kotlin.math.roundToInt
import androidx.compose.ui.composed
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import net.antibs.client.data.SelectionGlowStyle

/** Screenshot tests: fixed animation phase (0..1) so frames at different phases can be captured; null = animate. */
internal object SelectionGlowHooks {
    @JvmField var fixedPhase: Float? = null
}

/** True while the host lifecycle is RESUMED (infinite animations pause in the background). */
@Composable
private fun rememberLifecycleResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return resumed
}

/**
 * Selection highlight of a server row.
 *
 * - [selected] false → nothing (the usual faint outline is drawn by the caller).
 * - style «Классическая рамка» → the old full [classicColor] border.
 * - otherwise → an accent-coloured glowing L along the left and bottom edges with a rounded bottom-left corner,
 *   animated (running glint / pulse) according to the settings; fades / draws itself in and out when the selection changes.
 *   PLUS a full rounded outline around the selected server.
 */
@Composable
internal fun Modifier.selectionHighlight(
    selected: Boolean,
    corner: Dp = 14.dp,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
    classicColor: Color = AntiBSColors.Blue,
    classicWidth: Dp = 2.dp,
): Modifier = composed {
    // All state is remembered unconditionally (stable composition slots).
    val appear by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(SelectionGlowLogic.switchMs(prefs.speed), easing = FastOutSlowInEasing),
        label = "selAppear",
    )
    val phase = rememberGlowPhase(SelectionGlowLogic.isAnimatedStyle(prefs), pulse = SelectionGlowStyle.normalizeStyle(prefs.style) == SelectionGlowStyle.STYLE_PULSE, speed = prefs.speed, factor = 1)
    when {
        appear <= 0.001f -> this
        SelectionGlowLogic.isClassic(prefs) ->
            this.border(classicWidth, classicColor.copy(alpha = classicColor.alpha * appear), RoundedCornerShape(corner))
        else -> {
            val style = SelectionGlowStyle.normalizeStyle(prefs.style)
            val color = SelectionGlowLogic.resolveColor(prefs.color, Accent.current)
            this.border(classicWidth, color.copy(alpha = color.alpha * appear * 0.85f), RoundedCornerShape(corner))
                .drawWithContent {
                    drawContent()
                    drawSelectionL(color, corner.toPx(), appear, style, phase, calm = false)
                }
        }
    }
}

// ... rest of the file remains the same ...
