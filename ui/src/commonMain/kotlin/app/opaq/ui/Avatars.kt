package app.opaq.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.opaq.core.crypto.PlatformCrypto
import app.opaq.core.crypto.fromBase64
import app.opaq.core.crypto.hexToBytes
import app.opaq.core.model.AppState

/**
 * Default avatars: a pastel circle with the person's initial in a deeper shade of the same hue,
 * twelve hues to pick from. Everyone gets one derived from their key until they choose.
 */
object AvatarColors {
    data class Pair(val container: Color, val content: Color)

    val all = listOf(
        Pair(Color(0xFFE3E3FE), Color(0xFF3838F5)), // indigo
        Pair(Color(0xFFDDE7FC), Color(0xFF1251D3)), // blue
        Pair(Color(0xFFD8E8F0), Color(0xFF086DA0)), // teal blue
        Pair(Color(0xFFCDE4CD), Color(0xFF067906)), // green
        Pair(Color(0xFFEAE0F8), Color(0xFF661AFF)), // violet
        Pair(Color(0xFFF5E3FE), Color(0xFF9F00F0)), // purple
        Pair(Color(0xFFF6D8EC), Color(0xFFB8057C)), // magenta
        Pair(Color(0xFFF5D7D7), Color(0xFFBE0404)), // red
        Pair(Color(0xFFFEF5D0), Color(0xFF836B01)), // gold
        Pair(Color(0xFFEAE6D5), Color(0xFF7D6F40)), // sand
        Pair(Color(0xFFD2D2DC), Color(0xFF4F4F6D)), // slate
        Pair(Color(0xFFD7D7D9), Color(0xFF5C5C5C)), // grey
    )

    /** What a screen reader calls each color in [all]. */
    val names = listOf("Indigo", "Blue", "Teal", "Green", "Violet", "Purple", "Magenta", "Red", "Gold", "Sand", "Slate", "Gray")

    fun defaultIndex(pubkey: String): Int = try {
        (PlatformCrypto.sha256(pubkey.hexToBytes())[0].toInt() and 0xff) % all.size
    } catch (_: Throwable) {
        0
    }

    fun forIndex(index: Int?, pubkey: String): Pair = all[(index ?: defaultIndex(pubkey)).mod(all.size)]

    /** In dark mode the pastel becomes the text and a deep tint becomes the circle, like Signal. */
    @Composable
    fun themed(pair: Pair): Pair =
        if (LocalDarkTheme.current) Pair(pair.content.copy(alpha = 0.55f).compositeOver(MaterialTheme.colorScheme.background), pair.container) else pair
}

/** Everything needed to draw someone's avatar. */
data class AvatarInfo(val pubkey: String, val name: String, val colorIndex: Int?, val photo: String?, val verified: Boolean)

/** Looks up a member's avatar from their published profile, or ours for "me". */
fun avatarFor(state: AppState, pubkey: String, me: String, fallbackName: String): AvatarInfo {
    if (pubkey == me) return AvatarInfo(pubkey, state.myName.ifBlank { "You" }, state.myColor, state.myPhoto, verified = false)
    val p = state.profiles[pubkey]
    val name = state.contacts[pubkey]?.label ?: p?.name?.ifBlank { null } ?: fallbackName.ifBlank { "Unnamed" }
    // "Show profile photos" off: everyone else gets their initial avatar.
    val photo = if (state.showPhotos) p?.photo else null
    return AvatarInfo(pubkey, name, p?.color, photo, verified = state.contacts[pubkey]?.verified == true)
}

/** Decoded photos, keyed by the base64 text, so scrolling lists don't decode the same JPEG twice. */
internal object PhotoCache {
    private val map = LinkedHashMap<String, ImageBitmap?>()
    fun get(b64: String): ImageBitmap? {
        map[b64]?.let { return it }
        val img = try { decodeImage(b64.fromBase64()) } catch (_: Throwable) { null }
        map[b64] = img
        if (map.size > 64) map.remove(map.keys.first())
        return img
    }
}

/** A photo cropped to a circle, for a person's dot on the map (the map can't clip images itself). */
internal class CirclePhotoPainter(private val image: ImageBitmap) : Painter() {
    override val intrinsicSize: Size get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        // Centre-crop to a square, then draw it inside a circle that fills the icon.
        val side = minOf(image.width, image.height)
        val from = IntOffset((image.width - side) / 2, (image.height - side) / 2)
        val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)) }
        clipPath(circle) {
            drawImage(image, srcOffset = from, srcSize = IntSize(side, side), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        }
    }
}

/**
 * A round avatar: the person's photo if they shared one, otherwise their initial on their color.
 * Verified people get a small check badge (bottom-right), like a verified safety number.
 */
@Composable
fun Avatar(
    info: AvatarInfo,
    size: Dp = 48.dp,
    dimmed: Boolean = false,
    showVerified: Boolean = true,
    modifier: Modifier = Modifier,
    ring: Format.Ring? = null,
) {
    val colors = AvatarColors.themed(AvatarColors.forIndex(info.colorIndex, info.pubkey))
    val alpha by animateFloatAsState(if (dimmed) 0.45f else 1f, label = "avatarDim")
    // The status ring (blue exact, green approximate, grey offline) sits outside the picture with a
    // small gap, and changes colour smoothly.
    val ringWidth = (size.value * 0.055f).coerceIn(2f, 4f).dp
    val inset = if (ring != null) ringWidth * 1.8f else 0.dp
    val inner = size - inset * 2
    val ringTint by animateColorAsState(ring?.let { ringColor(it) } ?: Color.Transparent, label = "avatarRing")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (ring != null) Box(Modifier.size(size).border(ringWidth, ringTint, CircleShape))
        // A solid base, so a see-through colour or a faded photo never shows a map behind it.
        val base = MaterialTheme.colorScheme.background
        Box(Modifier.size(inner).clip(CircleShape).background(base))
        Crossfade(targetState = info.photo, label = "avatarPhoto") { photo ->
            val image = remember(photo) { photo?.let { PhotoCache.get(it) } }
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = alpha,
                    modifier = Modifier.size(inner).clip(CircleShape),
                )
            } else {
                Box(
                    Modifier.size(inner).clip(CircleShape).background(colors.container.copy(alpha = colors.container.alpha * alpha)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        Format.initial(info.name),
                        color = colors.content.copy(alpha = alpha),
                        fontWeight = FontWeight.Medium,
                        fontSize = (inner.value * 0.42f).sp,
                    )
                }
            }
        }
        if (showVerified) VerifiedBadge(info.verified, size)
    }
}

/** The status ring's colour: the accent for an exact location, green for approximate, grey for offline. */
@Composable
fun ringColor(ring: Format.Ring): Color = when (ring) {
    Format.Ring.EXACT -> MaterialTheme.colorScheme.primary
    Format.Ring.APPROXIMATE -> verifiedGreen()
    Format.Ring.OFFLINE -> if (LocalDarkTheme.current) Color(0xFF6B7280) else Color(0xFFA3A8B2)
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.VerifiedBadge(visible: Boolean, avatarSize: Dp) {
    val scale by animateFloatAsState(if (visible) 1f else 0f, animationSpec = spring(dampingRatio = 0.5f, stiffness = 500f), label = "badge")
    if (scale <= 0.01f) return
    val badge = (avatarSize.value * 0.36f).coerceIn(14f, 28f).dp
    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .offset(x = 2.dp, y = 2.dp)
            .scale(scale)
            .size(badge)
            .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            .padding(2.dp)
            .background(verifiedGreen(), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.Check, contentDescription = "Verified", tint = Color.White, modifier = Modifier.size(badge * 0.62f))
    }
}

/** Map marker color for a member: the deep shade of their avatar color. */
fun markerColorHex(info: AvatarInfo): String {
    val c = AvatarColors.forIndex(info.colorIndex, info.pubkey).content
    fun h(v: Float) = (v * 255).toInt().coerceIn(0, 255).toString(16).padStart(2, '0')
    return "#" + h(c.red) + h(c.green) + h(c.blue)
}
