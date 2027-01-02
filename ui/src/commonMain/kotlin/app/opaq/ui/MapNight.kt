package app.opaq.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opaq.core.NightMap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.style.TransitionOptions
import kotlin.time.Duration.Companion.milliseconds

/** How long the map takes to fade between its light and dark colours. */
internal const val MAP_FADE_MILLIS = 1500

/** The dark map's land, for anything drawn in Compose that should match it. */
internal val NightLand = Color(NightMap.Rgba.of(NightMap.LAND).argb())

/**
 * The backdrop and edge of people's pins and groups on the dark map: a light slate (Tailwind's
 * slate-500), clearly lighter than the land without the glare of white.
 */
internal val PinBackdropNight = Color(0xFF64748B)

/** The dark map's label outline. */
internal val NightHalo = Color(NightMap.Rgba.of(NightMap.HALO).argb())

/** One paint property of one base-style layer: its light value and its night value. */
private class NightPaintEntry(val layer: String, val property: String, val light: JsonElement, val night: JsonElement)

/**
 * Turns the map dark or light by changing the colours of the style's own layers in place
 * ([NightMap]), with MapLibre fading each one over [MAP_FADE_MILLIS], so there's no reload and no
 * flash. Layers this app adds (people's areas, places, history paths) are left alone.
 *
 * The first time a map is drawn dark it's painted at once, and [NightCover] hides it until then.
 * Returns whether the map is still waiting for that first painting.
 */
@Composable
internal fun rememberNightPaint(mapState: MapState, dark: Boolean): Boolean {
    val ready = mapState.style.loadState is StyleLoadState.Ready
    // What the map shows: null until a loaded style has been painted (or left light) once.
    var painted by remember(mapState) { mutableStateOf<Boolean?>(null) }
    val entries = remember(mapState) { arrayOfNulls<List<NightPaintEntry>>(1) }
    LaunchedEffect(mapState, ready, dark) {
        if (!ready) {
            // A new style generation has its own layers and handles: read them again.
            painted = null
            entries[0] = null
            return@LaunchedEffect
        }
        val was = painted
        if (was == dark) return@LaunchedEffect
        if (was == null && !dark) {
            painted = false
            return@LaunchedEffect
        }
        // The style's layers are listed a moment after it's ready.
        snapshotFlow { mapState.style.layers.any() }.first { it }
        val list = entries[0] ?: readNightPaint(mapState).also { if (it.isNotEmpty()) entries[0] = it }
        if (list.isEmpty()) return@LaunchedEffect
        val fade = if (was == null) 0 else MAP_FADE_MILLIS
        val options = TransitionOptions(duration = fade.milliseconds)
        for (e in list) {
            val layer = mapState.style.layers[e.layer]?.asMutable ?: continue
            layer.setPaintTransition(e.property, options)
            layer.setPaintProperty(e.property, if (dark) e.night else e.light)
        }
        painted = dark
    }
    return dark && painted == null
}

/** Every colour (and the few other paint values) the night palette changes, with both values. */
private suspend fun readNightPaint(mapState: MapState): List<NightPaintEntry> {
    val out = ArrayList<NightPaintEntry>()
    for (layer in mapState.style.layers.toList()) {
        // Null for layers this app declares itself: those choose their own colours.
        if (layer.asMutable == null) continue
        for (property in NightMap.colorProperties(layer.type)) {
            val light = runCatching { layer.getProperty(property) }.getOrNull() ?: continue
            val night = NightMap.recolor(layer.id, layer.sourceLayer, layer.type, property, light) ?: continue
            out += NightPaintEntry(layer.id, property, light, night)
        }
        val patterned = layer.type == "fill" && runCatching { layer.getProperty("fill-pattern") }.getOrNull() != null
        for ((property, values) in NightMap.otherNightPaint(layer.id, layer.type, patterned)) {
            val light = runCatching { layer.getProperty(property) }.getOrNull() ?: values.second
            out += NightPaintEntry(layer.id, property, light, values.first)
        }
    }
    return out
}

/**
 * Covers a map that opens dark until its colours are changed, so it never shows light for a
 * moment first, then fades away.
 */
@Composable
internal fun NightCover(covered: Boolean, modifier: Modifier = Modifier) {
    val alpha by animateFloatAsState(if (covered) 1f else 0f, tween(if (covered) 0 else 350), label = "night cover")
    if (alpha > 0f) Box(modifier.fillMaxSize().alpha(alpha).background(NightLand))
}

/** The map credits' colour, fading with the map: dark text on the light map, light on the dark one. */
@Composable
fun mapCreditColor(): Color {
    val dark = LocalMapDark.current
    val target = if (dark) Color.White.copy(alpha = 0.75f) else Palette.Ink.copy(alpha = 0.65f)
    return animateColorAsState(target, tween(MAP_FADE_MILLIS), label = "map credit").value
}

/**
 * How much the status bar's fade needs strengthening, 0 to 1, fading with the map: white icons (a
 * dark app theme) over the light map need a stronger fade than when the theme and map match.
 */
@Composable
fun statusBarClash(): Float {
    val clash = LocalDarkTheme.current && !LocalMapDark.current
    return animateFloatAsState(if (clash) 1f else 0f, tween(MAP_FADE_MILLIS), label = "status bar fade").value
}

/**
 * The soft fade over the top of a map that runs under the status bar, [barHeight] tall, so the clock,
 * signal and battery stay readable. The icons follow the app theme, so a dark theme over the light map
 * (white icons on pale streets) gets a stronger fade than when the theme and the map match.
 */
@Composable
fun StatusBarFade(barHeight: Dp, modifier: Modifier = Modifier) {
    val scrim = MaterialTheme.colorScheme.background
    val clash = statusBarClash()
    Box(
        modifier
            .fillMaxWidth()
            .height(barHeight + 28.dp + 8.dp * clash)
            .background(Brush.verticalGradient(listOf(scrim.copy(alpha = 0.72f + 0.2f * clash), scrim.copy(alpha = 0.35f + 0.25f * clash), scrim.copy(alpha = 0f)))),
    )
}

/** A colour of the light map and its night version, fading between them with the map. */
@Composable
internal fun mapColor(dark: Boolean, light: Color, night: Color): Color =
    animateColorAsState(if (dark) night else light, tween(MAP_FADE_MILLIS), label = "map colour").value

/** A light-map colour (as a style writes it) in its night version, as [NightMap] would paint it. */
internal fun nightOf(layer: String, sourceLayer: String?, type: String, property: String, light: String): Color {
    val night = NightMap.recolor(layer, sourceLayer, type, property, JsonPrimitive(light)) as? JsonPrimitive
    val rgba = night?.let { NightMap.parseColor(it.content) } ?: return NightLand
    return Color(rgba.argb())
}
