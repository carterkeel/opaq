package app.opaq.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.opaq.core.Daylight
import app.opaq.core.model.AppState
import app.opaq.core.model.MAP_DARK
import app.opaq.core.model.MAP_LIGHT
import app.opaq.core.model.mapModeOrDefault
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Whether the maps are drawn dark right now: the Map setting, and with Automatic, whether the sun has set where you are. */
val LocalMapDark = compositionLocalOf { false }

/**
 * Whether the maps should be dark now (Settings → Appearance → Map). Light or Dark are simply that.
 * Automatic is dark from sunset to sunrise where you are ([Daylight]), worked out on this phone
 * from your newest location in any circle (rounded to about 10 km: plenty for the sun), or, before
 * there is one, from the phone's time zone. Nothing is sent anywhere.
 *
 * Checked again every minute and whenever the app comes back to the screen, so the map turns
 * within a minute of sunset or sunrise.
 */
@Composable
fun rememberMapDark(state: AppState, me: String): Boolean {
    val mode = state.mapModeOrDefault
    if (mode == MAP_DARK) return true
    if (mode == MAP_LIGHT) return false
    val spot = remember(state.locations, me) { roughSpot(state, me) }
    var dark by remember(spot) { mutableStateOf(sunDown(spot)) }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    LaunchedEffect(spot, resumed) {
        while (true) {
            dark = sunDown(spot)
            delay(60_000)
        }
    }
    return dark
}

/** Your newest location in any circle, to about 0.1° (≈10 km), or null if there's none yet. */
private fun roughSpot(state: AppState, me: String): Pair<Double, Double>? =
    state.locations.values.mapNotNull { it[me] }
        .filter { it.lat.isFinite() && it.lon.isFinite() }
        .maxByOrNull { it.time }
        ?.let { (it.lat * 10).roundToInt() / 10.0 to (it.lon * 10).roundToInt() / 10.0 }

private fun sunDown(spot: Pair<Double, Double>?): Boolean {
    val now = epochSeconds()
    if (spot != null) return Daylight.isDark(spot.first, spot.second, now)
    // Local midnight in UTC seconds gives the time zone's offset (east of UTC is positive).
    val midnight = ((localDayStart(now) % 86_400) + 86_400) % 86_400
    val offset = ((86_400 - midnight) % 86_400).let { if (it > 14 * 3600) it - 86_400 else it }
    return Daylight.isDarkByTimeZone(offset.toInt(), now)
}
