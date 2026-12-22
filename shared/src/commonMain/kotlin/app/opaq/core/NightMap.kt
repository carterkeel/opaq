package app.opaq.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The dark map: OpenFreeMap's Liberty style (the light map) recoloured in place to a dark navy that
 * matches the app's dark screens (Ink, `#0F172A`), so the map can fade between the two without
 * reloading. Display only.
 *
 * Each colour in a layer's paint is replaced by its night colour: land a slate in the app's own
 * hue, water a deeper navy, roads lighter than the land around them (motorways lightest), parks a
 * faint green, labels light on dark halos. Colours inside zoom expressions are
 * replaced one by one, so the shape of the expression is kept.
 */
object NightMap {
    /** The night colours, as hue (degrees), saturation and lightness (0–1). */
    // The app's own slate family (Ink #0F172A, #1E293B), lighter than its surfaces so the buttons,
    // circle picker and people sheet stand out against the map, and in the same cool hue so the two
    // look like one design. Nothing warm: beige and brown ground turned muddy in the dark.
    val LAND = Hsl(217.0, 0.22, 0.26)
    val WATER = Hsl(222.0, 0.36, 0.19)
    val BUILDING = Hsl(217.0, 0.18, 0.31)
    private val BUILDING_EDGE = Hsl(217.0, 0.18, 0.36)
    private val MINOR_ROAD = Hsl(217.0, 0.16, 0.38)
    private val PATH = Hsl(217.0, 0.14, 0.35)
    private val MAJOR_ROAD = Hsl(217.0, 0.16, 0.46)
    private val MOTORWAY = Hsl(219.0, 0.34, 0.53)
    private val CASING = Hsl(220.0, 0.25, 0.20)
    private val RAIL = Hsl(217.0, 0.10, 0.42)
    private val BOUNDARY = Hsl(217.0, 0.16, 0.58)
    private val AEROWAY = Hsl(217.0, 0.18, 0.31)

    /** Labels' outline at night: darker than the land, so light text stands out on anything. */
    val HALO = Hsl(222.0, 0.35, 0.12)

    /** Ice (Antarctica) and the Arctic Ocean, for filling past the world's edges. */
    val ICE = Hsl(215.0, 0.18, 0.32)

    /** Paint properties that hold colours, by layer type. */
    fun colorProperties(type: String): List<String> = when (type) {
        "background" -> listOf("background-color")
        "fill" -> listOf("fill-color", "fill-outline-color")
        "line" -> listOf("line-color")
        "symbol" -> listOf("text-color")
        "fill-extrusion" -> listOf("fill-extrusion-color")
        "circle" -> listOf("circle-color", "circle-stroke-color")
        else -> emptyList()
    }

    /**
     * Other paint properties changed at night, with their night value and the value to go back to
     * when the style leaves them unset: the shaded relief is dimmed, and patterned fills (wetland,
     * squares) faded, since their pictures are drawn for a light map.
     */
    fun otherNightPaint(layerId: String, type: String, patterned: Boolean): Map<String, Pair<JsonElement, JsonElement>> = when {
        isShield(layerId) -> emptyMap()
        type == "raster" -> mapOf("raster-brightness-max" to (JsonPrimitive(0.22) to JsonPrimitive(1.0)), "raster-saturation" to (JsonPrimitive(-1.0) to JsonPrimitive(0.0)))
        type == "fill" && patterned -> mapOf("fill-opacity" to (JsonPrimitive(0.18) to JsonPrimitive(1.0)))
        // Every label gets a solid dark outline at night, street names too (Liberty draws those
        // without one), so light text stays readable over roads and parks.
        type == "symbol" -> mapOf(
            "text-halo-color" to (JsonPrimitive(Rgba.of(HALO, 0.92).css()) to JsonPrimitive("rgba(0,0,0,0)")),
            "text-halo-width" to (JsonPrimitive(1.6) to JsonPrimitive(0.0)),
        )
        else -> emptyMap()
    }

    /**
     * The night value of colour property [property] of layer [layerId] (drawing [sourceLayer] as a
     * [type] layer), whose light value is [light]; null when it has no colours to change.
     */
    fun recolor(layerId: String, sourceLayer: String?, type: String, property: String, light: JsonElement): JsonElement? {
        if (isShield(layerId)) return null
        val night = roleFor(layerId, sourceLayer, type, property)
        var changed = false
        fun walk(e: JsonElement): JsonElement = when (e) {
            is JsonPrimitive -> if (!e.isString) e else parseColor(e.content)?.let { c -> changed = true; JsonPrimitive(night(c).css()) } ?: e
            // MapLibre Native reads colours back as ["rgba", r, g, b, a].
            is JsonArray -> colorArray(e)?.let { c -> changed = true; JsonPrimitive(night(c).css()) } ?: JsonArray(e.map(::walk))
            is JsonObject -> JsonObject(e.mapValues { walk(it.value) })
        }
        val out = walk(light)
        return if (changed) out else null
    }

    /**
     * Road number shields (interstates, US highways) keep their daytime look: dark numbers on
     * their own light badges, which read fine on a dark map. Night text and outlines made them unreadable.
     */
    private fun isShield(layerId: String) = "shield" in layerId

    /** How one layer's colours change, keeping each colour's own transparency. */
    private fun roleFor(id: String, source: String?, type: String, property: String): (Rgba) -> Rgba {
        fun fixed(c: Hsl): (Rgba) -> Rgba = { it.withHsl(c) }
        return when {
            property == "background-color" -> fixed(LAND)
            property == "text-halo-color" -> { c -> Rgba.of(HALO, maxOf(c.a, 0.92)) }
            property == "text-color" -> ::nightText
            source == "water" || source == "waterway" -> fixed(WATER)
            source == "building" -> if (property == "fill-outline-color") fixed(BUILDING_EDGE) else fixed(BUILDING)
            source == "aeroway" -> fixed(AEROWAY)
            source == "boundary" -> fixed(BOUNDARY)
            source == "transportation" && type == "line" -> when {
                "rail" in id -> fixed(RAIL)
                "casing" in id -> fixed(CASING)
                "motorway" in id -> fixed(MOTORWAY)
                "trunk" in id || "primary" in id || "secondary" in id || "tertiary" in id || "_link" in id -> fixed(MAJOR_ROAD)
                "path" in id || "pedestrian" in id -> fixed(PATH)
                else -> fixed(MINOR_ROAD)
            }
            else -> ::nightGround
        }
    }

    /**
     * Parks, woods, sand, school grounds and so on: a touch lighter than the land, in its slate.
     * Green ground (parks, woods, grass) keeps a faint cool green; warm hues (sand, residential
     * beige) don't, since they looked brown at night.
     */
    private fun nightGround(c: Rgba): Rgba {
        val h = c.toHsl()
        val green = h.s >= 0.12 && h.h in 70.0..170.0
        val l = 0.29 + (h.l - 0.8).coerceIn(-0.2, 0.2) * 0.1
        return c.withHsl(if (green) Hsl(165.0, 0.14, l) else Hsl(LAND.h, LAND.s * 0.8, l))
    }

    /**
     * Labels: dark text turns nearly white (place names brightest, street names a touch softer),
     * coloured text (water names) a pale tint of its hue. Always fully opaque, so it never blends in.
     */
    private fun nightText(c: Rgba): Rgba {
        val h = c.toHsl()
        val hsl = if (h.s < 0.2) Hsl(LAND.h, 0.12, 0.96 - 0.22 * h.l) else Hsl(h.h, minOf(h.s, 0.45), maxOf(0.82, 1.0 - 0.3 * h.l))
        return Rgba.of(hsl, maxOf(c.a, 0.95))
    }

    /** Hue in degrees, saturation and lightness 0–1. */
    data class Hsl(val h: Double, val s: Double, val l: Double)

    /** A colour with channels 0–255 and alpha 0–1. */
    data class Rgba(val r: Double, val g: Double, val b: Double, val a: Double) {
        fun withHsl(c: Hsl): Rgba = of(c, a)

        fun toHsl(): Hsl {
            val r = r / 255; val g = g / 255; val b = b / 255
            val max = maxOf(r, g, b); val min = minOf(r, g, b)
            val l = (max + min) / 2
            val d = max - min
            if (d < 1e-9) return Hsl(0.0, 0.0, l)
            val s = d / (1 - abs(2 * l - 1))
            val h = when (max) {
                r -> 60 * (((g - b) / d) % 6)
                g -> 60 * ((b - r) / d + 2)
                else -> 60 * ((r - g) / d + 4)
            }
            return Hsl((h + 360) % 360, s.coerceIn(0.0, 1.0), l)
        }

        fun css(): String = "rgba(${r.roundToInt()},${g.roundToInt()},${b.roundToInt()},${(a * 1000).roundToInt() / 1000.0})"

        /** As 0xAARRGGBB. */
        fun argb(): Long = ((a * 255).roundToInt().toLong() shl 24) or (r.roundToInt().toLong() shl 16) or (g.roundToInt().toLong() shl 8) or b.roundToInt().toLong()

        companion object {
            fun of(c: Hsl, a: Double = 1.0): Rgba {
                val chroma = (1 - abs(2 * c.l - 1)) * c.s
                val hp = (c.h % 360) / 60
                val x = chroma * (1 - abs(hp % 2 - 1))
                val (r1, g1, b1) = when {
                    hp < 1 -> Triple(chroma, x, 0.0)
                    hp < 2 -> Triple(x, chroma, 0.0)
                    hp < 3 -> Triple(0.0, chroma, x)
                    hp < 4 -> Triple(0.0, x, chroma)
                    hp < 5 -> Triple(x, 0.0, chroma)
                    else -> Triple(chroma, 0.0, x)
                }
                val m = c.l - chroma / 2
                return Rgba((r1 + m) * 255, (g1 + m) * 255, (b1 + m) * 255, a.coerceIn(0.0, 1.0))
            }
        }
    }

    /** A colour written as the expression ["rgba", r, g, b, a] (or ["rgb", r, g, b]) with plain numbers; null for anything else. */
    fun colorArray(e: JsonArray): Rgba? {
        val op = (e.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (op != "rgba" && op != "rgb") return null
        val n = e.drop(1).map { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.content?.toDoubleOrNull() ?: return null }
        return when {
            op == "rgba" && n.size == 4 -> Rgba(n[0], n[1], n[2], n[3])
            op == "rgb" && n.size == 3 -> Rgba(n[0], n[1], n[2], 1.0)
            else -> null
        }
    }

    /** A CSS colour as MapLibre styles write them (#rgb, #rrggbb, rgb(), rgba(), hsl(), hsla(), a few names); null for anything else. */
    fun parseColor(text: String): Rgba? {
        val s = text.trim().lowercase()
        when (s) {
            "white" -> return Rgba(255.0, 255.0, 255.0, 1.0)
            "black" -> return Rgba(0.0, 0.0, 0.0, 1.0)
            "transparent" -> return Rgba(0.0, 0.0, 0.0, 0.0)
        }
        if (s.startsWith("#")) {
            val hex = s.drop(1)
            if (hex.any { it !in "0123456789abcdef" }) return null
            fun ch(i: Int, n: Int) = hex.substring(i * n, i * n + n).let { if (n == 1) it + it else it }.toInt(16).toDouble()
            return when (hex.length) {
                3 -> Rgba(ch(0, 1), ch(1, 1), ch(2, 1), 1.0)
                4 -> Rgba(ch(0, 1), ch(1, 1), ch(2, 1), ch(3, 1) / 255)
                6 -> Rgba(ch(0, 2), ch(1, 2), ch(2, 2), 1.0)
                8 -> Rgba(ch(0, 2), ch(1, 2), ch(2, 2), ch(3, 2) / 255)
                else -> null
            }
        }
        val open = s.indexOf('(')
        if (open < 0 || !s.endsWith(")")) return null
        val fn = s.substring(0, open).trim()
        val parts = s.substring(open + 1, s.length - 1).split(',').map { it.trim() }
        fun num(p: String): Double? = p.removeSuffix("%").trim().toDoubleOrNull()
        return when (fn) {
            "rgb", "rgba" -> {
                if (parts.size !in 3..4) return null
                val rgb = parts.take(3).map { p -> num(p)?.let { if (p.endsWith("%")) it * 2.55 else it } ?: return null }
                Rgba(rgb[0], rgb[1], rgb[2], parts.getOrNull(3)?.let { num(it) ?: return null } ?: 1.0)
            }
            "hsl", "hsla" -> {
                if (parts.size !in 3..4) return null
                val h = num(parts[0]) ?: return null
                val sat = (num(parts[1]) ?: return null) / 100
                val l = (num(parts[2]) ?: return null) / 100
                Rgba.of(Hsl(((h % 360) + 360) % 360, sat.coerceIn(0.0, 1.0), l.coerceIn(0.0, 1.0)), parts.getOrNull(3)?.let { num(it) ?: return null } ?: 1.0)
            }
            else -> null
        }
    }
}
