package net.antibs.client.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.antibs.client.R
import net.antibs.client.data.Holiday
import net.antibs.client.data.HolidayArt
import net.antibs.client.data.HolidayArtwork
import net.antibs.client.data.SeasonalFx
import kotlin.math.roundToInt

/** True when the system animator/transition scale is 0 (reduced motion). */
internal fun systemReduceMotion(ctx: android.content.Context): Boolean = runCatching {
    val r = ctx.contentResolver
    Settings.Global.getFloat(r, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
        Settings.Global.getFloat(r, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/** Fade only the margins of the approved artwork; no solid rectangular badge. */
private fun Modifier.fadedArt(alpha: Float): Modifier = graphicsLayer {
    this.alpha = alpha
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithContent {
    drawContent()
    drawRect(
        Brush.horizontalGradient(0f to Color.Transparent, .025f to Color.Black, .975f to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
    drawRect(
        Brush.verticalGradient(0f to Color.Transparent, .075f to Color.Black, .925f to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
}

/**
 * The same holiday artwork used on the list header and settings preview.
 * Each native-size sheet is a sprite atlas; only its selected source band
 * is drawn, with aspect ratio and original approved lettering preserved.
 * No per-frame decoding, no touch/gesture handler, no extra overlay.
 */
@Composable
internal fun SeasonalHolidayStrip(
    holiday: Holiday,
    fx: SeasonalFx = SeasonalFx(),
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") animate: Boolean = true,
) {
    if (!fx.showLabel) return
    val art = HolidayArtwork.artFor(holiday)
    val headline = HolidayArtwork.headline(holiday)
    val resId = when (art.sheet) {
        1 -> R.drawable.holiday_art_sheet_1
        2 -> R.drawable.holiday_art_sheet_2
        else -> R.drawable.holiday_art_sheet_3
    }
    val image = ImageBitmap.imageResource(resId)
    val alpha = (fx.labelAlpha / 100f).coerceIn(.2f, 1f)
    val nativeTitle = HolidayArtwork.useNativeTitle(holiday, fx.labelColor)
    val caption = if (holiday.custom) "${holiday.emoji} $headline" else headline
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = (maxWidth.coerceAtMost(560.dp) * HolidayArtwork.widthFraction(fx.labelSize))
            .coerceAtLeast(1.dp)
        val height = (width / art.aspectRatio).coerceAtLeast(1.dp)
        Box(
            Modifier.width(width).height(height).fadedArt(alpha)
                .semantics { contentDescription = headline },
            contentAlignment = Alignment.Center,
        ) {
            if (!nativeTitle) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width.roundToInt()
                    val h = size.height.roundToInt()
                    if (w <= 0 || h <= 0) return@Canvas
                    drawImage(
                        image = image,
                        srcOffset = IntOffset(0,art.top),
                        srcSize = IntSize(art.sheetWidth,art.height),
                        dstSize = IntSize(w,h),
                    )
                }
            } else {
                // User-defined date or chosen text colour: display the same
                // decorative ends, leave the central space for accessible,
                // real dynamic text rather than painting over another title.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    ArtEnd(image, art, first = true, Modifier.weight(.20f).fillMaxHeight())
                    val color = if (fx.labelColor != 0L) Color(fx.labelColor.toInt()) else MaterialTheme.colorScheme.onBackground
                    Text(
                        caption,
                        modifier = Modifier.weight(.60f).padding(horizontal = 2.dp),
                        color = color, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        fontSize = (16f * fx.labelSize.coerceIn(60,200)/100f).coerceIn(10f,25f).sp,
                        lineHeight = (18f * fx.labelSize.coerceIn(60,200)/100f).coerceIn(12f,28f).sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    ArtEnd(image, art, first = false, Modifier.weight(.20f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun ArtEnd(image: ImageBitmap, art: HolidayArt, first: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val part = (art.sheetWidth * .19f).roundToInt()
        val w = size.width.roundToInt(); val h = size.height.roundToInt()
        if (w <= 0 || h <= 0) return@Canvas
        drawImage(
            image = image,
            srcOffset = IntOffset(if(first) 0 else art.sheetWidth-part, art.top),
            srcSize = IntSize(part, art.height),
            dstSize = IntSize(w,h),
        )
        // Blend the crop into the central native title in both themes.
        drawRect(Brush.horizontalGradient(
            if(first) listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha=.65f))
            else listOf(Color.Black.copy(alpha=.65f), Color.Transparent, Color.Transparent)
        ), blendMode = BlendMode.DstOut)
    }
}
