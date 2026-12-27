package net.antibs.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

internal val LocalNewYearDecor = staticCompositionLocalOf { false }
internal val LocalSeasonalDate = staticCompositionLocalOf { java.time.LocalDate.now() }

/** Thin irregular snow crust, drawn over the top edge only. No layout or input changes. */
internal fun Modifier.snowCap(enabled: Boolean, inset: Float = 12f, thickness: Float = 3.2f): Modifier {
    if (!enabled) return this
    return drawWithCache {
        val edge = inset.dp.toPx().coerceAtMost(size.width * 0.25f)
        val height = thickness.dp.toPx().coerceAtMost(size.height * 0.2f)
        val width = (size.width - 2 * edge).coerceAtLeast(0f)
        val count = (width / 6.dp.toPx()).toInt().coerceAtLeast(2)
        val rnd = Random(31)
        val cap = Path().apply {
            moveTo(0f, height * 2.0f)
            quadraticTo(edge * 0.25f, height * 0.1f, edge, height * 0.2f)
            for (i in 1..count) {
                val x = edge + width * i / count
                quadraticTo(x - width / count / 2f, height * (rnd.nextFloat() * 0.55f), x, height * (0.05f + rnd.nextFloat() * 0.45f))
            }
            quadraticTo(size.width - edge * 0.25f, height * 0.1f, size.width, height * 2f)
            quadraticTo(size.width - edge * 0.3f, height * 1.35f, size.width - edge, height)
            for (i in count - 1 downTo 0) {
                val x = edge + width * i / count
                quadraticTo(x + width / count / 2f, height * (0.95f + rnd.nextFloat() * 0.55f), x, height * (0.8f + rnd.nextFloat() * 0.45f))
            }
            quadraticTo(edge * 0.25f, height * 1.1f, 0f, height * 2f)
            close()
        }
        val fill = Brush.verticalGradient(listOf(Color.White, Color(0xFFF6FAFF), Color(0xFFB7C9D9)), startY = 0f, endY = (2 * height).coerceAtLeast(1f))
        onDrawWithContent {
            drawContent()
            if (width > 0 && height > 0) drawPath(cap, fill)
        }
    }
}

@Composable
internal fun WinterBrandIcon(enabled: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.size(30.dp)) {
        Image(painterResource(net.antibs.client.R.drawable.brand_icon), null,
            Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)))
        if (enabled) Canvas(Modifier.matchParentSize()) { drawSantaHat() }
    }
}

/** Small independent caps on the letter tops, not a strip masking the title. */
@Composable
internal fun WinterBrandTitle(enabled: Boolean, style: TextStyle) {
    val title = "AntiBS2client"
    if (!enabled) {
        Text(title, style = style, maxLines = 1)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        title, style = style, maxLines = 1,
        onTextLayout = { layout = it },
        modifier = Modifier.drawWithContent {
            drawContent()
            val textLayout = layout ?: return@drawWithContent
            for (index in listOf(0, 2, 4, 5, 6, 8, 10, 12)) {
                if (index >= textLayout.getLineEnd(0, visibleEnd = true)) continue
                val b = textLayout.getBoundingBox(index)
                val left = b.left + b.width * 0.16f
                val right = b.right - b.width * 0.14f
                val y = b.top + b.height * (if (title[index] == 'e') 0.40f else 0.23f)
                val height = 1.8.dp.toPx().coerceAtMost(b.height * 0.12f)
                if (right <= left || height <= 0f) continue
                val cap = Path().apply {
                    moveTo(left, y)
                    quadraticTo(left + (right-left)*0.20f, y-height*1.1f, (left+right)/2f, y-height*0.68f)
                    quadraticTo(right, y-height*1.4f, right, y)
                    quadraticTo((left+right)/2f, y+height*0.35f, left, y)
                    close()
                }
                drawPath(cap, Brush.verticalGradient(listOf(Color.White, Color(0xFFD4E4F0)), startY = y-height, endY = y+height))
            }
        },
    )
}

/** Red stocking cap with folded tip, white trim and pompom; the BS mark stays visible. */
private fun DrawScope.drawSantaHat() {
    val w = size.width
    val h = size.height
    val hat = Path().apply {
        moveTo(w * 0.13f, h * 0.28f)
        cubicTo(w * 0.28f, -h * 0.06f, w * 0.60f, -h * 0.14f, w * 0.76f, h * 0.03f)
        cubicTo(w * 0.86f, h * 0.10f, w * 0.86f, h * 0.19f, w * 0.93f, h * 0.33f)
        lineTo(w * 0.78f, h * 0.30f)
        cubicTo(w * 0.72f, h * 0.15f, w * 0.70f, h * 0.17f, w * 0.71f, h * 0.37f)
        close()
    }
    drawPath(hat, Brush.linearGradient(listOf(Color(0xFFFF5252), Color(0xFF9B1725)), Offset(w * .25f, 0f), Offset(w * .82f, h * .4f)))
    val brim = Path().apply {
        moveTo(w * .10f, h * .23f)
        quadraticTo(w * .42f, h * .20f, w * .74f, h * .30f)
        quadraticTo(w * .81f, h * .36f, w * .72f, h * .43f)
        quadraticTo(w * .38f, h * .31f, w * .13f, h * .36f)
        quadraticTo(w * .03f, h * .30f, w * .10f, h * .23f)
        close()
    }
    drawPath(brim, Brush.verticalGradient(listOf(Color.White, Color(0xFFDAE4EC)), startY = h * .2f, endY = h * .43f))
    drawCircle(Color(0xFFD8E1EA), w * .10f, Offset(w * .92f, h * .34f))
    drawCircle(Color.White, w * .08f, Offset(w * .90f, h * .32f))
}

@Composable
internal fun NewYearPreview(modifier: Modifier = Modifier) {
    Column(modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WinterBrandIcon(true)
            Spacer(Modifier.width(6.dp))
            WinterBrandTitle(true, TextStyle(color = Color.White, fontSize = 17.sp))
        }
        Box(Modifier.width(180.dp).height(18.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF263440)).snowCap(true, 8f, 2f))
        Box(Modifier.width(160.dp).height(33.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF348B59)).snowCap(true, 8f, 2.5f),
            contentAlignment = Alignment.Center) {
            Text("⏻  Подключить", color = Color.White, fontSize = 13.sp)
        }
    }
}
