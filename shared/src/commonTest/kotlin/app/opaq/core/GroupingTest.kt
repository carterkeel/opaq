package app.opaq.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupingTest {
    // Pensacola and Gulf Breeze, about 8 km apart (the screenshots in #146).
    private val pensacola = 30.35 to -87.21
    private val gulfBreeze = 30.40 to -87.13

    @Test
    fun farApartAtCityZoomCloseTogetherZoomedOut() {
        assertEquals(listOf(listOf(0), listOf(1)), Grouping.group(listOf(pensacola, gulfBreeze), zoom = 10.0))
        assertEquals(listOf(listOf(0, 1)), Grouping.group(listOf(pensacola, gulfBreeze), zoom = 5.0))
    }

    @Test
    fun groupsKeepTheirOrderAndAnchor() {
        // Three in one house and one across town at street level.
        val house = 30.35 to -87.21
        val points = listOf(house, 30.35001 to -87.21001, 30.36 to -87.19, 30.35002 to -87.20999)
        assertEquals(listOf(listOf(0, 1, 3), listOf(2)), Grouping.group(points, zoom = 15.0))
    }

    @Test
    fun splitZoomSeparatesThem() {
        val zoom = assertNotNull(Grouping.splitZoom(listOf(pensacola, gulfBreeze)))
        assertEquals(2, Grouping.group(listOf(pensacola, gulfBreeze), zoom).size)
        assertTrue(zoom < 12)
    }

    @Test
    fun sameSpotCantBeSplit() {
        assertNull(Grouping.splitZoom(listOf(pensacola, pensacola)))
        // About a metre apart: would need a zoom past what the map shows.
        assertNull(Grouping.splitZoom(listOf(pensacola, 30.35001 to -87.21)))
    }

    @Test
    fun offsetFollowsThePanEvenOffScreen() {
        // Zoomed out over Asia: the US is far to the west, off the left of the screen, not at its edge.
        val (dx, dy) = Grouping.offsetFrom(40.0, 90.0, 40.0, -90.0, zoom = 1.0)
        assertEquals(-512.0, dx, 1e-6)
        assertEquals(0.0, dy, 1e-6)
        // Panning further east moves it further west, smoothly, until the nearer copy of the world takes over.
        val further = Grouping.offsetFrom(40.0, 100.0, 40.0, -90.0, zoom = 1.0).first
        assertEquals(1024.0 * 170 / 360, further, 1e-6)
        assertTrue(Grouping.offsetFrom(40.0, 80.0, 40.0, -90.0, zoom = 1.0).first < -512.0 * 0.9)
        // Across the date line it takes the near way round.
        assertEquals(2048.0 * 2 / 360, Grouping.offsetFrom(0.0, 179.0, 0.0, -179.0, zoom = 2.0).first, 1e-6)
        // North is up.
        assertTrue(Grouping.offsetFrom(0.0, 0.0, 50.0, 0.0, zoom = 3.0).second < 0)
    }

    @Test
    fun aGroupStaysOnOneCopyOfTheWorld() {
        // Zoomed right out over the Arabian Sea: half a world away runs through California, between
        // a group's people in San Francisco and Denver. Each alone would go on a different copy,
        // a world apart; with the group's first person as the anchor they stay side by side.
        val sf = 37.77 to -122.42
        val denver = 39.74 to -104.99
        val zoom = 0.6
        val centerLon = 60.0
        val alone = Grouping.offsetFrom(20.0, centerLon, sf.first, sf.second, zoom).first
        val apart = Grouping.offsetFrom(20.0, centerLon, denver.first, denver.second, zoom).first
        assertTrue(kotlin.math.abs(alone - apart) > 512.0)
        val together = Grouping.offsetFrom(20.0, centerLon, denver.first, denver.second, zoom, sf.first, sf.second).first
        val gap = (-104.99 + 122.42) / 360.0 * 512.0 * kotlin.math.exp(zoom * kotlin.math.ln(2.0))
        assertEquals(alone + gap, together, 1e-6)
    }

    @Test
    fun aSplitGroupsPointerJoinsFacesOnOneCopyOnly() {
        // Zoomed right out (the world 860 dp wide), a group of three just split: two are still on
        // the copy left of the screen, the third is now on the next copy over. Averaging all three
        // put the shrinking pointer's tip over Turkey, with nobody there.
        val world = 860f
        assertEquals(listOf(0, 1), Grouping.onOneCopy(floatArrayOf(-300f, -280f, -300f + world + 25f), world))
        // The odd one out first: still the two together.
        assertEquals(listOf(1, 2), Grouping.onOneCopy(floatArrayOf(560f, -300f, -280f), world))
        // All on one copy, however spread out: everyone.
        assertEquals(listOf(0, 1, 2), Grouping.onOneCopy(floatArrayOf(-300f, 50f, 100f), world))
        // World not known yet: everyone.
        assertEquals(listOf(0, 1), Grouping.onOneCopy(floatArrayOf(0f, 2000f), 0f))
    }
}
