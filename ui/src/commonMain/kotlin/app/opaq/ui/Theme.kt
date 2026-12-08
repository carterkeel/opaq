package app.opaq.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import app.opaq.core.model.THEME_DARK
import app.opaq.core.model.THEME_LIGHT
import app.opaq.core.model.THEME_MIDNIGHT
import app.opaq.core.model.THEME_SYSTEM
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A clean, Signal-like look: white or Ink (Opaq's dark navy) surfaces, one ultramarine accent, soft grey
 * containers, pill buttons, and the phone's own system font (Roboto on Android, San Francisco on
 * iOS), which is what Signal uses on each platform.
 */
object Palette {
    /** Opaq's dark colour (brand guidelines v1.0): text on light screens, the dark theme's background. */
    val Ink = Color(0xFF0F172A)
    val Ultramarine = Color(0xFF2C6BED)
    val UltramarineDark = Color(0xFF8AB2FF)
    val Green = Color(0xFF0B8A3E)
    val GreenDark = Color(0xFF5BD68A)
    val Amber = Color(0xFFB45309)
    val Red = Color(0xFFD32F2F)
}

private val Light = lightColorScheme(
    primary = Palette.Ultramarine,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE5FB),
    onPrimaryContainer = Color(0xFF16397E),
    secondary = Color(0xFF545863),
    secondaryContainer = Color(0xFFE6E9F0),
    onSecondaryContainer = Palette.Ink,
    background = Color.White,
    onBackground = Palette.Ink,
    surface = Color.White,
    onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFF0F1F4),
    onSurfaceVariant = Color(0xFF5C5F66),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F7F9),
    surfaceContainer = Color(0xFFF0F1F4),
    surfaceContainerHigh = Color(0xFFE9EBEF),
    surfaceContainerHighest = Color(0xFFE2E4E9),
    outline = Color(0xFFC4C6CC),
    outlineVariant = Color(0xFFE6E7EA),
    error = Palette.Red,
    errorContainer = Color(0xFFFCE4E4),
    onErrorContainer = Color(0xFFB71C1C),
)

private val Dark = darkColorScheme(
    primary = Palette.UltramarineDark,
    onPrimary = Color(0xFF0A2557),
    primaryContainer = Color(0xFF233A6B),
    onPrimaryContainer = Color(0xFFDCE5FB),
    secondary = Color(0xFFB9BCC4),
    secondaryContainer = Color(0xFF2A3447),
    onSecondaryContainer = Color(0xFFE6E7EA),
    background = Palette.Ink,
    onBackground = Color(0xFFE9E9EA),
    surface = Palette.Ink,
    onSurface = Color(0xFFE9E9EA),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFA9ACB3),
    surfaceContainerLowest = Color(0xFF0A1020),
    surfaceContainerLow = Color(0xFF141D31),
    surfaceContainer = Color(0xFF192236),
    surfaceContainerHigh = Color(0xFF202A3E),
    surfaceContainerHighest = Color(0xFF283247),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF283247),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF3B1D1D),
    onErrorContainer = Color(0xFFFFB4AB),
)

/** Dark with a pure black background: neutral greys instead of Ink's navy, the same accent and text. */
private val Midnight = Dark.copy(
    secondaryContainer = Color(0xFF2E3036),
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF1C1C1E),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF111112),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF242426),
    surfaceContainerHighest = Color(0xFF2C2C2E),
    outline = Color(0xFF4A4D55),
    outlineVariant = Color(0xFF2C2C2E),
)

private val System = FontFamily.Default

private val AppTypography = Typography(
    headlineMedium = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 24.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = System, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = System, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = System, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = System, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
)

/**
 * Concentric corners: the corner radius for a shape set [padding] inside one whose corners have
 * radius [outer], so both corners share a centre and the gap stays even round the bend. Zero once
 * the padding reaches the outer radius (the inner shape's corner is then square).
 */
fun concentricRadius(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(0.dp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Whether the app is showing its dark colours, which can differ from the phone's setting. */
val LocalDarkTheme = staticCompositionLocalOf { false }

/** [mode] is `AppState.themeMode`: follow the phone (the default), or always light, dark or midnight. */
@Composable
fun OpaqTheme(mode: String = THEME_SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        THEME_LIGHT -> false
        THEME_DARK, THEME_MIDNIGHT -> true
        else -> isSystemInDarkTheme()
    }
    SystemBarsTheme(dark, followSystem = mode != THEME_LIGHT && mode != THEME_DARK && mode != THEME_MIDNIGHT)
    CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = when {
                mode == THEME_MIDNIGHT -> Midnight
                dark -> Dark
                else -> Light
            },
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

/** The "verified" green, readable in both themes. */
@Composable
fun verifiedGreen(): Color = if (LocalDarkTheme.current) Palette.GreenDark else Palette.Green

/**
 * People on the map (#146). Someone on their own is a [SINGLE_FACE] face on a small white pointer.
 * People whose pins would overlap form a group, its faces sized by how recently each moved compared
 * with the others: one [LARGE_FACE], most between [MEDIUM_HIGH] and [MEDIUM_LOW], a few [SMALL_FACE].
 * They're [GAP] apart on one white backdrop [MARGIN] round each face that tapers into a pointer
 * [GROUP_TAIL] long, whose tip is the group's middle. All in dp.
 */
object MapPins {
    const val SINGLE_FACE = 39f
    const val SMALL_FACE = 21f
    const val MEDIUM_LOW = 26f
    const val MEDIUM_HIGH = 32.5f
    const val LARGE_FACE = 47f
    const val GAP = 4f
    const val MARGIN = 4.5f

    /** Pins closer than this are grouped. */
    const val GROUP_GAP = SINGLE_FACE + 5f

    /** How far a pointer shows below its face or backdrop, and a single pin's pointer's width at its base. */
    const val SINGLE_TAIL = 15.5f
    const val GROUP_TAIL = 17f
    const val SINGLE_ARROW = 26f

    /** How far a single pin's pointer reaches up inside its face, so the two join with no gap. */
    const val ARROW_INSET = 13f

    /** Roughly how long a face takes to glide into or out of a group, in ms. */
    const val SETTLE_MILLIS = 420
}
