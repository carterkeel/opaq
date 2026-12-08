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
}
