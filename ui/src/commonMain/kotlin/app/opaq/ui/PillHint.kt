package app.opaq.ui

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Settings → Sharing on iPhones with a Dynamic Island ([PlatformBridge.sharingHint]): how to hide
 * the blue location pill. A short looping picture of the top of a phone, where a finger swipes
 * left across the island and the pill folds away into it, above a line saying what to do.
 *
 * @param needsAlways location access isn't Always yet. Until it is, iOS keeps a pill that can't
 *   be swiped away (IosLocationService.wantsSession), so the text says so.
 */
@Composable
fun PillSwipeHint(needsAlways: Boolean, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(20.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IslandSwipe(Modifier.width(240.dp).height(72.dp).clipToBounds())
            Spacer(Modifier.height(10.dp))
            Text("Hide the blue pill", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(
                if (needsAlways) {
                    "While you're sharing, a blue pill shows at the top of the screen. Set location access to Always and it goes away. Sharing carries on."
                } else {
                    "While you're sharing, a blue pill shows at the top of the screen. Swipe it left to hide it. Sharing carries on."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** One loop of [IslandSwipe], in milliseconds. */
private const val LOOP_MILLIS = 3600

/** iOS's own location blue, so the picture looks like the pill people see. */
private val PillBlue = Color(0xFF0A84FF)

/**
 * The top of a phone, about 0.6 of real size, drawn from a single looping clock (`t`, 0 to
 * [LOOP_MILLIS]): the island wide with the blue pill in it; a finger lands on it, swipes left and
 * lifts while the island shrinks back and the pill goes; a pause; then the pill comes back.
 * Only the drawing reads the clock, so the animation redraws without recomposing.
 */
@Composable
private fun IslandSwipe(modifier: Modifier) {
    val t by rememberInfiniteTransition(label = "pillSwipe").animateFloat(
        initialValue = 0f,
        targetValue = LOOP_MILLIS.toFloat(),
        animationSpec = infiniteRepeatable(tween(LOOP_MILLIS, easing = LinearEasing), RepeatMode.Restart),
        label = "pillSwipeClock",
    )
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val clockStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
    val clock = remember(measurer, clockStyle) { measurer.measure("9:41", clockStyle) }

    Canvas(modifier) {
        val w = size.width
        val screenTop = 4.dp.toPx()
        val cx = w / 2
        val cy = screenTop + 18.dp.toPx() // the island's centre
        val islandH = 23.dp.toPx()
        val islandHalf = 39.dp.toPx() // half the island's own width
        val spread = 22.dp.toPx() // how much wider each side it is with the pill in it

        // Where we are in the loop: finger lands, swipes, lifts; pill goes, later comes back.
        val land = phase(t, 500f, 700f)
        val lift = phase(t, 1450f, 1750f)
        val move = phase(t, 750f, 1400f)
        val gone = phase(t, 800f, 1450f) * (1f - phase(t, 3000f, 3450f))

        // The screen: a soft wallpaper inside the phone's outline, fading into the card below.
        val screen = RoundRect(0f, screenTop, w, size.height + 40.dp.toPx(), CornerRadius(34.dp.toPx()))
        val screenPath = Path().apply { addRoundRect(screen) }
        drawPath(screenPath, Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface), startY = screenTop, endY = size.height))
        drawPath(screenPath, colors.outline, style = Stroke(2.dp.toPx()))

        // Status bar: the time on the left, the battery on the right, level with the island.
        drawText(clock, colors.onSurface, Offset(30.dp.toPx(), cy - clock.size.height / 2f))
        drawBattery(Offset(w - 30.dp.toPx() - 18.dp.toPx(), cy - 4.dp.toPx()), colors.onSurface)

        // The island, wider while the pill is in it.
        val half = islandHalf + spread * (1f - gone)
        val island = RoundRect(cx - half, cy - islandH / 2, cx + half, cy + islandH / 2, CornerRadius(islandH / 2))
        val islandPath = Path().apply { addRoundRect(island) }
        drawPath(islandPath, Color.Black)

        // The pill on the island's leading side: slides left and fades as the island closes over it.
        val pillAlpha = (1f - gone * 1.4f).coerceIn(0f, 1f)
        if (pillAlpha > 0f) {
            clipPath(islandPath) {
                val inset = 3.dp.toPx()
                val pillW = 26.dp.toPx()
                val left = island.left + inset - 10.dp.toPx() * gone
                val pill = RoundRect(left, island.top + inset, left + pillW, island.bottom - inset, CornerRadius((islandH - 2 * inset) / 2))
                drawPath(Path().apply { addRoundRect(pill) }, PillBlue, alpha = pillAlpha)
                translate(left + pillW / 2, cy) { drawLocationArrow(5.dp.toPx(), Color.White.copy(alpha = pillAlpha)) }
            }
        }

        // The finger: a round touch mark that lands on the island's right, swipes left and lifts,
        // leaving a short fading trail to show which way it went.
        val fingerAlpha = land * (1f - lift)
        if (fingerAlpha > 0f) {
            val startX = cx + 26.dp.toPx()
            val x = startX + (cx - 34.dp.toPx() - startX) * move
            val r = 13.dp.toPx() * (1f + 0.25f * (1f - land) + 0.2f * lift)
            if (move > 0f) {
                drawRoundRect(
                    Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.45f * fingerAlpha), Color.Transparent), startX = x, endX = startX + r),
                    topLeft = Offset(x, cy - r * 0.7f),
                    size = Size(startX + r - x, r * 1.4f),
                    cornerRadius = CornerRadius(r * 0.7f),
                )
            }
            drawCircle(Color(0xFF8E8E93).copy(alpha = 0.6f * fingerAlpha), r, Offset(x, cy))
            drawCircle(Color.White.copy(alpha = 0.9f * fingerAlpha), r, Offset(x, cy), style = Stroke(2.dp.toPx()))
        }

        // Fade the bottom of the phone into the card.
        val fade = 28.dp.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, colors.surfaceVariant), startY = size.height - fade, endY = size.height),
            topLeft = Offset(0f, size.height - fade),
            size = Size(w, fade),
        )
    }
}

/** 0 before [from], 1 after [to], eased between. */
private fun phase(t: Float, from: Float, to: Float, easing: Easing = FastOutSlowInEasing): Float =
    easing.transform(((t - from) / (to - from)).coerceIn(0f, 1f))

/** A small battery outline, mostly full, 18 dp wide with its tip, its top left at [at]. */
private fun DrawScope.drawBattery(at: Offset, color: Color) {
    val body = Size(15.dp.toPx(), 8.dp.toPx())
    val corner = CornerRadius(2.5.dp.toPx())
    drawRoundRect(color.copy(alpha = 0.45f), at, body, corner, style = Stroke(1.dp.toPx()))
    val gap = 1.5.dp.toPx()
    drawRoundRect(color, Offset(at.x + gap, at.y + gap), Size((body.width - 2 * gap) * 0.75f, body.height - 2 * gap), CornerRadius(1.5.dp.toPx()))
    drawRoundRect(color.copy(alpha = 0.45f), Offset(at.x + body.width + 1.dp.toPx(), at.y + 2.5.dp.toPx()), Size(1.5.dp.toPx(), 3.dp.toPx()), CornerRadius(1.dp.toPx()))
}

/** iOS's location arrow, pointing up and right, about 2 × [r] across, centred on the origin. */
private fun DrawScope.drawLocationArrow(r: Float, color: Color) {
    val arrow = Path().apply {
        moveTo(r, -r)
        lineTo(-r, -0.15f * r)
        lineTo(-0.05f * r, 0.05f * r)
        lineTo(0.15f * r, r)
        close()
    }
    drawPath(arrow, color)
}
