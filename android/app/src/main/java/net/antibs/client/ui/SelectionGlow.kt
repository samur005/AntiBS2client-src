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

/**
 * Subscription group card: the same L-shaped line, calmer — no running glint, only a very slow gentle breath
 * (period = 2× the pulse setting) when the selection style is animated and motion is allowed.
 */
@Composable
internal fun Modifier.subscriptionGlowLine(
    corner: Dp = 14.dp,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
): Modifier = composed {
    val st = SelectionGlowStyle.normalizeStyle(prefs.style)
    val phase = rememberGlowPhase(SelectionGlowLogic.isAnimatedStyle(prefs), pulse = st != SelectionGlowStyle.STYLE_GLINT, speed = prefs.speed, factor = 2)
    if (SelectionGlowLogic.isClassic(prefs) || !prefs.serversLine) this
    else {
        val color = SelectionGlowLogic.resolveColor(prefs.color, Accent.current)
        this.drawWithContent {
            drawContent()
            // glint style → running glint along the whole group L; pulse / static → calm slow breath (subscription-card look)
            if (st == SelectionGlowStyle.STYLE_GLINT) drawSelectionL(color, corner.toPx(), 1f, st, phase, calm = false)
            else drawSelectionL(color, corner.toPx(), 1f, SelectionGlowStyle.STYLE_PULSE, phase, calm = true)
        }
    }
}

/**
 * Phase 0..1 of the glow animation. The infinite transition exists only while [animated] and motion is allowed and the
 * lifecycle is RESUMED (battery-friendly); otherwise the phase is fixed (0 = glint off the path / mid pulse is not used).
 * Screenshot tests may pin it via [SelectionGlowHooks.fixedPhase].
 */
@Composable
private fun rememberGlowPhase(animated: Boolean, pulse: Boolean, speed: String, factor: Int): Float {
    val ctx = LocalContext.current
    val motionOk = remember(ctx) { PowerButtonLogic.motionOk(ctx) }
    val resumed = rememberLifecycleResumed()
    val fixed = SelectionGlowHooks.fixedPhase
    if (fixed != null) return fixed
    if (!animated || !motionOk || !resumed) return if (pulse) 0.5f else -1f
    val base = if (pulse) SelectionGlowLogic.pulsePeriodMs(speed) else SelectionGlowLogic.glintPeriodMs(speed)
    val tr = rememberInfiniteTransition(label = "selGlow")
    val p by tr.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(base * factor, easing = LinearEasing), RepeatMode.Restart),
        label = "selGlowPhase",
    )
    return p
}

private const val SEGMENTS = 44

/** Draws the L: left edge (from below the top-left corner) → rounded bottom-left corner → bottom edge (stops before the right corner). */
internal fun DrawScope.drawSelectionL(
    color: Color,
    cornerPx: Float,
    appear: Float,
    style: String,
    phase: Float,
    calm: Boolean,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val inset = 1.1.dp.toPx()
    val r = cornerPx.coerceAtMost(minOf(w, h) / 2f - inset).coerceAtLeast(0f)
    val left = inset
    val bottom = h - inset
    val topStart = (r * 0.55f).coerceAtLeast(inset + 2.dp.toPx())
    val rightEnd = w - inset - r * 0.55f
    val path = Path().apply {
        moveTo(left, topStart)
        lineTo(left, bottom - r)
        if (r > 0.5f) {
            arcTo(
                rect = androidx.compose.ui.geometry.Rect(left, bottom - 2f * r, left + 2f * r, bottom),
                startAngleDegrees = 180f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        } else {
            lineTo(left, bottom)
        }
        lineTo(rightEnd, bottom)
    }
    val pm = PathMeasure()
    pm.setPath(path, false)
    val len = pm.length
    if (len <= 0f) return
    val drawn = SelectionGlowLogic.drawnFraction(appear)
    val pulse = when {
        calm -> 0.82f + 0.18f * ((SelectionGlowLogic.pulseFactor(phase) - 0.55f) / 0.45f) // 0.82..1.0, very gentle
        style == SelectionGlowStyle.STYLE_PULSE -> SelectionGlowLogic.pulseFactor(phase)
        else -> 1f
    }
    val glintCenter = if (!calm && style == SelectionGlowStyle.STYLE_GLINT) SelectionGlowLogic.glintCenter(phase) else null
    val baseAlpha = if (calm) 0.72f else 1f
    val stroke = (if (calm) 1.8.dp else 2.2.dp).toPx()
    val glowW = (if (calm) 5.dp else 7.dp).toPx()
    val glowW2 = (if (calm) 3.dp else 4.dp).toPx()
    val seg = Path()
    val bright = lerp(color, Color.White, 0.65f)
    for (i in 0 until SEGMENTS) {
        val t0 = i / SEGMENTS.toFloat()
        val t1 = (i + 1) / SEGMENTS.toFloat()
        if (t0 >= drawn) break
        val tEnd = minOf(t1, drawn)
        val tm = (t0 + tEnd) / 2f
        seg.reset()
        // slight overlap avoids gaps between segments
        pm.getSegment(t0 * len, (tEnd * len + 0.6f).coerceAtMost(len), seg, true)
        val fade = SelectionGlowLogic.endFade(tm)
        // the drawing tip while appearing: soften it
        val tip = if (drawn < 0.999f) ((drawn - tm) / 0.12f).coerceIn(0f, 1f) else 1f
        val g = glintCenter?.let { SelectionGlowLogic.glintAt(tm, it) } ?: 0f
        val a = appear * fade * tip * pulse * baseAlpha
        if (a <= 0.003f) continue
        val c = lerp(color, bright, g * 0.85f)
        val boost = 1f + 0.6f * g
        drawPath(seg, color.copy(alpha = (a * 0.16f * boost).coerceAtMost(1f)), style = Stroke(width = glowW * (1f + 0.3f * g), cap = StrokeCap.Round))
        drawPath(seg, color.copy(alpha = (a * 0.32f * boost).coerceAtMost(1f)), style = Stroke(width = glowW2, cap = StrokeCap.Round))
        drawPath(seg, c.copy(alpha = (a * (0.92f + 0.08f * g)).coerceAtMost(1f)), style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

/** Screenshot tests: pin the expand/collapse progress of group bodies (0 = collapsed, 1 = expanded); null = animate. */
internal object GroupRevealHooks {
    @JvmField var fixedProgress: Float? = null
}

/**
 * Body of an expandable Home group (subscription / «Без подписки»): its height animates 0 → full when the group opens and
 * back when it closes, clipping the content, so an L-line drawn around the whole group extends down / retracts with it.
 * Honours the system «Убрать анимацию» and [GroupRevealHooks.fixedProgress].
 */
@Composable
internal fun GroupReveal(
    expanded: Boolean,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val motionOk = remember(ctx) { PowerButtonLogic.motionOk(ctx) }
    val dur = if (motionOk) (SelectionGlowLogic.switchMs(prefs.speed) * 3 / 2) else 0
    val animated by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(dur, easing = FastOutSlowInEasing),
        label = "groupReveal",
    )
    val progress = GroupRevealHooks.fixedProgress ?: animated
    if (progress <= 0.001f) return
    androidx.compose.ui.layout.Layout(
        content = content,
        modifier = Modifier.fillMaxWidth().clipToBounds(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val full = placeables.sumOf { it.height }
        val h = (full * progress.coerceIn(0f, 1f)).roundToInt()
        layout(constraints.maxWidth, h) {
            var y = 0
            placeables.forEach { p -> p.place(0, y); y += p.height }
        }
    }
}

/**
 * L-line around a whole Home group (header card + its expanded server rows). Same style / speed / colour settings as the
 * server selection; calm (no running glint, very slow breath) like the subscription card.
 */
@Composable
internal fun Modifier.groupGlowLine(
    corner: Dp = 14.dp,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
): Modifier = composed {
    val st = SelectionGlowStyle.normalizeStyle(prefs.style)
    val phase = rememberGlowPhase(SelectionGlowLogic.isAnimatedStyle(prefs), pulse = st != SelectionGlowStyle.STYLE_GLINT, speed = prefs.speed, factor = 2)
    if (SelectionGlowLogic.isClassic(prefs) || !prefs.serversLine) this
    else {
        val color = SelectionGlowLogic.resolveColor(prefs.color, Accent.current)
        this.drawWithContent {
            drawContent()
            // glint style → running glint along the whole group L; pulse / static → calm slow breath (subscription-card look)
            if (st == SelectionGlowStyle.STYLE_GLINT) drawSelectionL(color, corner.toPx(), 1f, st, phase, calm = false)
            else drawSelectionL(color, corner.toPx(), 1f, SelectionGlowStyle.STYLE_PULSE, phase, calm = true)
        }
    }
}

/**
 * Shared L-line for grouped menu / settings cards (Settings home, settings sub-pages, shop / tools cards). Same style /
 * speed / colour settings as the server list, but always calm: no running glint, only a very slow gentle breath when the
 * style is animated and motion is allowed (battery / visual noise). «Классическая рамка» and the «L-линия в меню» toggle
 * switch it off (the card keeps its usual border).
 */
@Composable
internal fun Modifier.menuGlowLine(
    corner: Dp = 18.dp,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
): Modifier = composed {
    if (!prefs.menusLine || SelectionGlowLogic.isClassic(prefs)) this
    else {
        val phase = rememberGlowPhase(SelectionGlowLogic.isAnimatedStyle(prefs), pulse = true, speed = prefs.speed, factor = 2)
        val color = SelectionGlowLogic.resolveColor(prefs.color, Accent.current)
        this.drawWithContent {
            drawContent()
            drawSelectionL(color, corner.toPx(), 1f, SelectionGlowStyle.STYLE_PULSE, phase, calm = true)
        }
    }
}

/** Bottom-left corner radius of a card drawn with [ssShape] (cyber cuts only top-start / bottom-end → bottom-left is square). */
internal fun ssBottomStartRadius(style: ServerStyle, r: Dp): Dp = when (style) {
    ServerStyle.CYBER -> 0.dp
    ServerStyle.MATERIAL -> r + 4.dp
    else -> r
}

/**
 * Inside a unified Home server-list canvas (subscription group: header + its server rows as one continuous list).
 * Rows there drop their own rounded outline / vertical gaps and are separated by the settings-style [RowDivider].
 */
internal val LocalServerCanvas = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Unified Home server-list canvas: the subscription / «Без подписки» header and its server rows form one continuous
 * container with shared rounded outer corners (no gaps, settings-style dividers between rows). The L-line is drawn around
 * the outer edge of this container — outside the clip, so its glow is not cut — and follows the container while the body
 * expands / collapses ([GroupReveal]). Without the L (toggle off / «Классическая рамка») the canvas gets the usual faint
 * full outline.
 */
@Composable
internal fun ServerListCanvas(
    corner: Dp = 14.dp,
    prefs: SelectionGlowStyle = LocalSelectionGlow.current,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val lOn = prefs.serversLine && !SelectionGlowLogic.isClassic(prefs)
    androidx.compose.runtime.CompositionLocalProvider(LocalServerCanvas provides true) {
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth()
                .groupGlowLine(corner, prefs)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .then(if (lOn) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f), shape)),
            content = content,
        )
    }
}

/** Divider between rows of the server-list canvas — exactly the settings grouped-list divider (colour, 1 dp, 60/14 dp inset). */
@Composable
internal fun ServerCanvasDivider() {
    androidx.compose.runtime.CompositionLocalProvider(LocalInCard provides true) { RowDivider() }
}
