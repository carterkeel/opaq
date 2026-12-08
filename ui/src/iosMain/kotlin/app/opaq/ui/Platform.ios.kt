package app.opaq.ui

import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import platform.Foundation.NSCalendar
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSLocale
import platform.Foundation.countryCode
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIWindow

actual fun epochSeconds(): Long = NSDate().timeIntervalSince1970.toLong()

actual fun epochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

private fun dateOf(epochSeconds: Long) = NSDate.dateWithTimeIntervalSince1970(epochSeconds.toDouble())

actual fun localDayStart(epochSeconds: Long): Long =
    NSCalendar.currentCalendar.startOfDayForDate(dateOf(epochSeconds)).timeIntervalSince1970.toLong()

actual fun formatClock(epochSeconds: Long): String = NSDateFormatter().run {
    timeStyle = NSDateFormatterShortStyle
    dateStyle = NSDateFormatterNoStyle
    stringFromDate(dateOf(epochSeconds))
}

actual fun formatDay(epochSeconds: Long): String = NSDateFormatter().run {
    setLocalizedDateFormatFromTemplate("EEEMMMd")
    stringFromDate(dateOf(epochSeconds))
}

actual fun regionUsesMiles(): Boolean = NSLocale.currentLocale.countryCode in MILES_REGIONS

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    try {
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (_: Throwable) {
        null
    }

actual fun Modifier.keepClearOfBackGesture(): Modifier = this

@Composable
actual fun bottomEdge(): BottomEdge {
    val density = LocalDensity.current
    val keyboard = with(density) { WindowInsets.ime.getBottom(density).toDp() }
    val safe = with(density) { WindowInsets.safeDrawing.getBottom(density).toDp() }
    // The home indicator's area: the safe area's bottom while the keyboard is down, kept while it's up.
    var indicator by remember { mutableStateOf(0.dp) }
    if (keyboard == 0.dp && safe != indicator) indicator = safe
    // iOS doesn't say how round the screen is. iPhones with a home indicator have corners of
    // roughly 40 to 62 pt; its 34 pt area plus a pill button's radius lands among them, so a
    // button that far in sits concentric with the corner. Older iPhones have square corners.
    val corner = if (indicator > 0.dp) indicator + BOTTOM_BUTTON_HEIGHT / 2 else 0.dp
    return BottomEdge(corner, keyboard, indicator)
}

/** iOS has no system back button; back navigation is the on-screen back arrow (swipe-back may come later). */
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

/**
 * Overrides the windows' light or dark style when the app's theme isn't following the phone, so the
 * status bar matches; following the phone clears the override.
 */
@Composable
actual fun SystemBarsTheme(dark: Boolean, followSystem: Boolean) {
    LaunchedEffect(dark, followSystem) {
        val style = when {
            followSystem -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            dark -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            else -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
        }
        @Suppress("DEPRECATION")
        UIApplication.sharedApplication.windows.forEach { (it as? UIWindow)?.overrideUserInterfaceStyle = style }
    }
}

actual fun overlayMapUiOptions(): org.maplibre.compose.map.MapUiOptions = org.maplibre.compose.map.MapUiOptions.Standard
