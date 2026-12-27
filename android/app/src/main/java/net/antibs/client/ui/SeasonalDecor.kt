package net.antibs.client.ui

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin
import net.antibs.client.data.Holiday
import net.antibs.client.data.HolidayStyle
import net.antibs.client.data.SeasonalFx

/** True when the system animator/transition scale is 0 (reduced motion). */
internal fun systemReduceMotion(ctx: android.content.Context): Boolean = runCatching {
    val r = ctx.contentResolver
    Settings.Global.getFloat(r, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
        Settings.Global.getFloat(r, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/**
 * 2.0.34: compact holiday chip for the Home list header (icon + name on a shimmering holiday gradient).
 * Renders nothing useful if [holiday] is null — callers should skip the slot entirely.
 */
@Composable
internal fun SeasonalHolidayStrip(
    holiday: Holiday,
    fx: SeasonalFx = SeasonalFx(),
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    val pal = HolidayStyle.palette(holiday.id)
    val colors = pal.colors.map { Color(it.toInt()) }
    val textColor = if (fx.labelColor != 0L) Color(fx.labelColor.toInt()) else Color(pal.text.toInt())
    val reduce = !animate || systemReduceMotion(LocalContext.current)
    if (holiday.id == "ny") {
        FestiveLightsStrip(holiday, fx, colors, textColor, modifier, reduce)
        return
    }
    val motion = rememberInfiniteTransition(label = "holiday-motion")
    val shiftAnim by motion.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "shift",
    )
    val pulseAnim by motion.animateFloat(
        initialValue = 0.96f, targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pulse",
    )
    val shift = if (reduce) 0f else shiftAnim
    val pulse = if (reduce) 1f else pulseAnim
    val shape = RoundedCornerShape(16.dp)
    val fs = (13f * fx.labelSize / 100f).coerceIn(11f, 18f).sp
    Box(
        modifier
            .height(32.dp)
            .widthIn(min = 120.dp)
            .clip(shape)
            .graphicsLayer { alpha = (fx.labelAlpha / 100f).coerceIn(0.2f, 1f) },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val travel = w * 1.6f
            val x0 = if (reduce) -w * 0.15f else -travel * 0.25f + shift * travel
            drawRect(
                brush = Brush.linearGradient(
                    colors = colors,
                    start = Offset(x0, 0f),
                    end = Offset(x0 + w, size.height),
                    tileMode = TileMode.Mirror,
                ),
            )
            // soft highlight sheen
            val hx = if (reduce) w * 0.35f else (shift * (w + 80f) - 40f)
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent),
                    start = Offset(hx - 36f, 0f),
                    end = Offset(hx + 36f, size.height),
                ),
            )
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            Text(
                holiday.emoji,
                fontSize = (16f * fx.labelSize / 100f).coerceIn(14f, 22f).sp,
                modifier = Modifier.graphicsLayer { scaleX = pulse; scaleY = pulse },
                maxLines = 1,
            )
            Text(
                "  ${holiday.name}",
                color = textColor,
                fontWeight = FontWeight.SemiBold,
                fontSize = fs,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/** Burgundy and amber, with calm sequential lights, not the former rainbow strip. */
@Composable
private fun FestiveLightsStrip(
    holiday: Holiday,
    fx: SeasonalFx,
    colors: List<Color>,
    textColor: Color,
    modifier: Modifier,
    reduceMotion: Boolean,
) {
    // When animations are disabled no infinite transition is created.
    val phase = if (reduceMotion) 0f else {
        val transition = rememberInfiniteTransition(label = "festive-lights")
        val value by transition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(7200, easing = LinearEasing), RepeatMode.Restart),
            label = "golden-sheen",
        )
        value
    }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(32.dp)
            .widthIn(min = 120.dp)
            .clip(shape)
            .border(1.dp, Color(0xFFB88A49), shape)
            .graphicsLayer { alpha = (fx.labelAlpha / 100f).coerceIn(0.2f, 1f) },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawRect(Brush.linearGradient(colors, start = Offset.Zero, end = Offset(w, h)))
            val hx = if (reduceMotion) w * .62f else -w * .25f + w * 1.5f * phase
            val spread = w * .23f
            drawRect(Brush.linearGradient(
                listOf(Color.Transparent, Color(0xFFFFCC83).copy(alpha = .14f), Color.Transparent),
                start = Offset(hx - spread, 0f), end = Offset(hx + spread, h),
            ))

            // Fine hanging wire, inside the top edge; the text and tree remain unobscured.
            val left = 14.dp.toPx().coerceAtMost(w * .13f)
            val right = w - left
            val count = ((right-left) / 28.dp.toPx()).toInt().coerceIn(4, 12)
            val step = (right-left) / (count-1)
            val y = 2.4.dp.toPx()
            val wire = Path().apply {
                moveTo(left, y)
                for (i in 1 until count) {
                    val x = left + step*i
                    quadraticTo(x-step/2f, y+1.5.dp.toPx(), x, y)
                }
            }
            drawPath(wire, Color(0xFFAA7D40), style = Stroke(width = .65.dp.toPx(), cap = StrokeCap.Round))
            val warm = Color(0xFFFFBD51)
            for (i in 0 until count) {
                val x = left + step*i
                val glow = if (reduceMotion) .9f else .58f + .42f * ((sin(phase * 12.56637f - i * .72f) + 1f) / 2f)
                val center = Offset(x, y + 1.dp.toPx())
                drawCircle(warm.copy(alpha = .13f * glow), 3.2.dp.toPx(), center)
                drawCircle(warm.copy(alpha = .32f * glow), 2.dp.toPx(), center)
                drawCircle(Color(0xFFFFD78C).copy(alpha = glow), 1.2.dp.toPx(), center)
                drawCircle(Color(0xFFFFF7D6).copy(alpha = glow), .65.dp.toPx(), center)
            }
            // Small evergreen sprigs at the corners, not a second animated effect.
            for (side in listOf(1f, -1f)) {
                val anchor = if (side > 0) 7.dp.toPx() else w - 7.dp.toPx()
                val stemEnd = Offset(anchor + side * 8.dp.toPx(), 7.dp.toPx())
                drawLine(Color(0xFF987144), Offset(anchor, 1.8.dp.toPx()), stemEnd, .7.dp.toPx(), StrokeCap.Round)
                for (i in 1..4) {
                    val x = anchor + side * i * 1.5.dp.toPx()
                    val yy = (2f + i*.75f).dp.toPx()
                    drawLine(Color(0xFF59834B), Offset(x, yy), Offset(x-side*3.dp.toPx(), yy+3.dp.toPx()), .65.dp.toPx(), StrokeCap.Round)
                    drawLine(Color(0xFF84A662), Offset(x, yy), Offset(x+side*2.dp.toPx(), yy-2.dp.toPx()), .65.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(holiday.emoji, fontSize = (16f * fx.labelSize / 100f).coerceIn(14f, 22f).sp, maxLines = 1)
            Text(
                "  ${holiday.name}", color = textColor,
                fontWeight = FontWeight.SemiBold,
                fontSize = (13f * fx.labelSize / 100f).coerceIn(11f, 18f).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}
