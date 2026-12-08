package app.opaq.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The dark map's colours: Liberty's paint recoloured to a navy that matches the app. */
class NightMapTest {
    private fun color(e: kotlinx.serialization.json.JsonElement?) = assertNotNull(NightMap.parseColor(assertNotNull(e).jsonPrimitive.content))

    @Test
    fun readsTheColourFormatsStylesUse() {
        assertEquals(NightMap.Rgba(255.0, 255.0, 255.0, 1.0), NightMap.parseColor("#fff"))
        assertEquals(NightMap.Rgba(248.0, 244.0, 240.0, 1.0), NightMap.parseColor("#f8f4f0"))
        assertEquals(NightMap.Rgba(158.0, 189.0, 255.0, 1.0), NightMap.parseColor("rgb(158,189,255)"))
        assertEquals(0.7, NightMap.parseColor("rgba(255,255,255,0.7)")!!.a)
        val orange = NightMap.parseColor("hsl(26,87%,62%)")!!.toHsl()
        assertTrue(kotlin.math.abs(orange.h - 26) < 1 && kotlin.math.abs(orange.l - 0.62) < 0.01)
        assertEquals(0.84, NightMap.parseColor("hsla(0,3%,85%,0.84)")!!.a)
        assertNull(NightMap.parseColor("interpolate"))
        assertNull(NightMap.parseColor("zoom"))
    }

    @Test
    fun landIsDarkNavyAndWaterDarkerStill() {
        val land = color(NightMap.recolor("background", null, "background", "background-color", JsonPrimitive("#f8f4f0"))).toHsl()
        val water = color(NightMap.recolor("water", "water", "fill", "fill-color", JsonPrimitive("rgb(158,189,255)"))).toHsl()
        // Dark, but not black, and a greyer slate than the app's own navy.
        assertTrue(land.l in 0.2..0.32 && land.h in 205.0..235.0, "land $land")
        assertTrue(water.l in 0.12..0.22, "water $water")
        // The buttons and people sheet (Ink #0F172A up to #1E293B, lightness 0.11 to 0.17) mustn't blend into it.
        assertTrue(land.l - 0.17 >= 0.07, "land too close to the app's surfaces: $land")
        assertTrue(land.l - water.l >= 0.05, "land and water must stay apart: $land, $water")
    }

    @Test
    fun groundStaysInTheAppsCoolSlate() {
        // Sand and residential beige turned a muddy brown at night; parks keep only a faint green.
        for (light in listOf("hsl(43,100%,84%)", "hsla(35,57%,88%,0.49)", "#f8f4f0")) {
            val ground = color(NightMap.recolor("landuse", "landuse", "fill", "fill-color", JsonPrimitive(light))).toHsl()
            assertTrue(ground.h in 205.0..235.0 && ground.s < 0.25, "$light $ground")
        }
        val park = color(NightMap.recolor("park", "park", "fill", "fill-color", JsonPrimitive("#d8e8c8"))).toHsl()
        assertTrue(park.h in 140.0..190.0 && park.s < 0.2, "park $park")
        // The shaded relief at low zoom goes grey, not brown.
        val relief = NightMap.otherNightPaint("natural_earth", "raster", patterned = false)
        assertEquals(-1.0, relief.getValue("raster-saturation").first.jsonPrimitive.content.toDouble())
    }

    @Test
    fun roadsStandOutFromTheLand() {
        val land = NightMap.LAND.l
        for (id in listOf("road_minor", "road_trunk_primary", "road_motorway", "bridge_street")) {
            val road = color(NightMap.recolor(id, "transportation", "line", "line-color", JsonPrimitive("#fff"))).toHsl()
            assertTrue(road.l - land >= 0.09, "$id $road")
        }
    }

    @Test
    fun labelsTurnLightOnDarkHalos() {
        val text = color(NightMap.recolor("label_city", "place", "symbol", "text-color", JsonPrimitive("#000"))).toHsl()
        val street = color(NightMap.recolor("highway-name-minor", "transportation_name", "symbol", "text-color", JsonPrimitive("#666"))).toHsl()
        assertTrue(text.l > 0.9, "text $text")
        assertTrue(street.l > 0.8, "street names $street")
        // Every label gets a solid dark outline, street names too (Liberty gives them none).
        val halo = NightMap.otherNightPaint("label_city", "symbol", patterned = false).getValue("text-halo-color").first
        assertTrue(color(halo).toHsl().l < NightMap.LAND.l, "halo $halo")
        assertTrue(color(halo).a > 0.9)
    }

    @Test
    fun zoomExpressionsKeepTheirShape() {
        val light = Json.parseToJsonElement("""["interpolate",["linear"],["zoom"],9,"hsla(0,3%,85%,0.84)",12,"hsla(35,57%,88%,0.49)"]""")
        val night = assertNotNull(NightMap.recolor("landuse_residential", "landuse", "fill", "fill-color", light)) as JsonArray
        assertEquals(7, night.size)
        assertEquals("interpolate", night[0].jsonPrimitive.content)
        assertEquals(9, night[3].jsonPrimitive.content.toInt())
        // Each colour keeps its own transparency.
        assertEquals(0.84, color(night[4]).a)
        assertEquals(0.49, color(night[6]).a)
        assertTrue(color(night[4]).toHsl().l < 0.3)
    }

    @Test
    fun readsColoursAsMapLibreNativeGivesThemBack() {
        // The map reads paint back with colours as ["rgba", r, g, b, a], in zoom expressions too.
        val water = assertNotNull(NightMap.recolor("water", "water", "fill", "fill-color", Json.parseToJsonElement("""["rgba",158,189,255,1]""")))
        assertTrue(color(water).toHsl().l < 0.22)
        val road = Json.parseToJsonElement("""["interpolate",["linear"],["zoom"],5,["rgba",240,140,60,1],6,["rgba",255,200,130,1]]""")
        val night = assertNotNull(NightMap.recolor("road_motorway", "transportation", "line", "line-color", road)) as JsonArray
        assertEquals(7, night.size)
        assertTrue(color(night[4]).toHsl().l in 0.4..0.55, "motorway ${color(night[4]).toHsl()}")
        // An expression that only looks like one is left alone.
        assertNull(NightMap.recolor("x", null, "line", "line-color", Json.parseToJsonElement("""["rgba",["get","r"],0,0,1]""")))
    }

    @Test
    fun highwayShieldsKeepTheirDaytimeLook() {
        // Dark numbers on light badges: a night outline or light text made them unreadable.
        for (id in listOf("highway-shield-us-interstate", "road_shield_us", "highway-shield-non-us")) {
            assertNull(NightMap.recolor(id, "transportation_name", "symbol", "text-color", JsonPrimitive("#000")))
            assertTrue(NightMap.otherNightPaint(id, "symbol", patterned = false).isEmpty())
        }
    }

    @Test
    fun nothingToChangeGivesNull() {
        assertNull(NightMap.recolor("x", null, "line", "line-color", Json.parseToJsonElement("""["get","colour"]""")))
    }
}
