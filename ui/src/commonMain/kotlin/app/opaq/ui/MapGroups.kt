package app.opaq.ui

import androidx.compose.ui.geometry.Offset
import org.maplibre.compose.overlay.MapOverlayScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/** One face in a group on the map. */
internal data class GroupFace(val color: Color, val initial: String, val photo: ImageBitmap?, val dimmed: Boolean, val ring: Color = Color.White)

/** A face, ring included, is this wide on the map. */
internal const val FACE_DP = 40f

/** A thin edge (so the ring stands out on any map), the status ring, then a gap, both the pin backdrop's colour. */
private const val EDGE_DP = 1.2f
private const val STATUS_DP = 2.8f
private const val RING_DP = 5.2f

/**
 * One person on the map: their photo or initial inside their status ring (blue exact, green
 * approximate, grey offline) with an edge in the pin backdrop's colour ([edge]: white, or slate on
 * the dark map), dimmed (greyed, or a faded photo) when they're
 * offline. Its shadow and backdrop are drawn with the other pins ([PeopleAnimator]). Faces in a group are
 * the same pictures drawn at other sizes, so they can glide and grow in and out of a group.
 */
internal class FacePainter(
    private val face: GroupFace,
    private val measurer: TextMeasurer,
    private val edge: () -> Color = { Color.White },
) : Painter() {
    override val intrinsicSize: Size get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        val unit = size.minDimension / FACE_DP
        val d = FACE_DP * unit
        val center = Offset(size.width / 2, size.height / 2)
        val inner = d / 2 - RING_DP * unit
        val edge = edge()
        drawCircle(edge, d / 2, center)
        drawCircle(face.ring, d / 2 - EDGE_DP * unit, center)
        drawCircle(edge, d / 2 - (EDGE_DP + STATUS_DP) * unit, center)
        val image = face.photo
        if (image != null) {
            val side = minOf(image.width, image.height)
            val from = IntOffset((image.width - side) / 2, (image.height - side) / 2)
            clipPath(Path().apply { addOval(Rect(center, inner)) }) {
                drawImage(
                    image,
                    srcOffset = from,
                    srcSize = IntSize(side, side),
                    dstOffset = IntOffset((center.x - inner).toInt(), (center.y - inner).toInt()),
                    dstSize = IntSize((inner * 2).toInt(), (inner * 2).toInt()),
                    alpha = if (face.dimmed) 0.45f else 1f,
                )
            }
        } else {
            drawCircle(face.color, inner, center)
            label(face.initial, center, inner)
        }
    }

    private fun DrawScope.label(text: String, center: Offset, radius: Float) {
        if (text.isEmpty()) return
        val size = if (text.length > 2) radius * 0.62f else radius * 0.85f
        val layout = measurer.measure(
            text,
            style = TextStyle(color = Color.White, fontSize = size.toSp(), fontWeight = FontWeight.Bold),
            density = this,
        )
        drawText(layout, topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f))
    }
}

/** "#1251D3" as a colour; grey if it can't be read. */
internal fun hexColor(hex: String): Color =
    hex.removePrefix("#").toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: Color(0xFF9E9E9E)

/**
 * Beyond the top and bottom of the world the map draws nothing, which showed as a white band when
 * the map was dragged right up or down with the people sheet out of the way. These fill it with the
 * colour the map has at that edge: the Arctic Ocean above, Antarctic ice below (as the OpenFreeMap
 * styles colour them). They're placed at the camera's longitude and twice the screen wide, so they
 * always cover it.
 */
@Composable
internal fun MapOverlayScope.WorldEdges(dark: Boolean, lon: Double, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
    val north = mapColor(dark, Color(0xFF9EBDFF), NightEdges.north)
    val south = mapColor(dark, Color(0xFFE0ECEC), NightEdges.south)
    val at = lon.takeIf { it.isFinite() } ?: 0.0
    Box(
        Modifier.placedAt(org.maplibre.spatialk.geojson.Position(at, -WORLD_EDGE_LAT), Alignment.TopCenter)
            .size(width * 2, height)
            .drawBehind { drawRect(south) },
    )
    Box(
        Modifier.placedAt(org.maplibre.spatialk.geojson.Position(at, WORLD_EDGE_LAT), Alignment.BottomCenter)
            .size(width * 2, height)
            .drawBehind { drawRect(north) },
    )
}

/** The Arctic Ocean and Antarctic ice as the dark map paints them. */
private object NightEdges {
    val north = nightOf("water", "water", "fill", "fill-color", "rgb(158,189,255)")
    val south = nightOf("landcover_ice", "landcover", "fill", "fill-color", "rgba(224, 236, 236, 1)")
}

/** Just inside Web Mercator's edge (85.0511°), so the fill overlaps the map by a hair and no seam shows. */
private const val WORLD_EDGE_LAT = 85.04
