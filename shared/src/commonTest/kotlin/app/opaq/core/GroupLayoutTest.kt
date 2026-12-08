package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Point
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GroupLayoutTest {
    private fun noOverlaps(c: List<Pair<Double, Double>>, r: List<Double>, gap: Double) {
        for (i in c.indices) for (j in i + 1 until c.size) {
            val d = hypot(c[i].first - c[j].first, c[i].second - c[j].second)
            assertTrue(d >= r[i] + r[j] + gap - 0.01, "faces $i and $j overlap: $d")
        }
    }

    @Test
    fun facesKeepTheirSideAndNeverOverlap() {
        // North-west, north-east, south-west, south-east (screen y grows downwards).
        val spots = listOf(-10.0 to -10.0, 10.0 to -9.0, -9.0 to 10.0, 11.0 to 11.0)
        val radii = listOf(28.0, 12.0, 20.0, 16.0)
        val c = GroupLayout.pack(spots, radii, 4.0)
        noOverlaps(c, radii, 4.0)
        assertTrue(c[0].first < c[1].first && c[0].second < c[2].second, "north-west face should be top-left: $c")
        assertTrue(c[3].first > c[2].first && c[3].second > c[1].second, "south-east face should be bottom-right: $c")
    }

    @Test
    fun packedTightly() {
        val radii = List(6) { 16.0 }
        val spots = List(6) { i -> kotlin.math.cos(i * 1.1) * 5 to kotlin.math.sin(i * 1.1) * 5 }
        val c = GroupLayout.pack(spots, radii, 4.0)
        noOverlaps(c, radii, 4.0)
        // Every face touches at least one other (no face left floating with space round it).
        c.indices.forEach { i ->
            val nearest = c.indices.filter { it != i }.minOf { j -> hypot(c[i].first - c[j].first, c[i].second - c[j].second) - 36.0 }
            assertTrue(nearest < 4.0 + 1.0, "face $i is $nearest dp from its nearest neighbour")
        }
    }

    @Test
    fun sameSpotStillFansOut() {
        val c = GroupLayout.pack(List(3) { 0.0 to 0.0 }, List(3) { 14.0 }, 4.0)
        noOverlaps(c, List(3) { 14.0 }, 4.0)
    }

    @Test
    fun sizedByRankInTheGroup() {
        // Most recent largest (only one), the longest ago small, the rest medium in order.
        val r = GroupLayout.radii(listOf(600.0, 30.0, 7200.0, 900.0, 650.0, 40.0, 100.0, 3000.0), 8.0, 10.0, 13.0, 19.0, 14.0)
        assertEquals(19.0, r[1])
        assertEquals(1, r.count { it == 19.0 })
        assertEquals(8.0, r[2]); assertEquals(8.0, r[7])
        assertTrue(r[5] >= r[6] && r[6] >= r[0] && r[0] >= r[4] && r[4] >= r[3])
        assertTrue(r[5] <= 13.0 && r[3] >= 10.0)
        assertEquals(listOf(14.0), GroupLayout.radii(listOf(5.0), 8.0, 10.0, 13.0, 19.0, 14.0))
        // Two people: one large, one medium. Same time: still exactly one largest.
        assertEquals(listOf(19.0, 13.0), GroupLayout.radii(listOf(100.0, 100.0), 8.0, 10.0, 13.0, 19.0, 14.0))
    }

    @Test
    fun pointerSitsUnderTheShape() {
        val radii = listOf(20.0, 14.0, 18.0)
        val c = GroupLayout.pack(listOf(-5.0 to 0.0, 5.0 to 0.0, 0.0 to 6.0), radii, 4.0)
        val circles = c.mapIndexed { i, (x, y) -> GroupLayout.Circle(x, y, radii[i]) }
        val lift = GroupLayout.lift(circles, 5.0, 18.0)
        val lifted = circles.map { it.copy(y = it.y - lift) }
        assertEquals(-18.0, GroupLayout.bottomAt(0.0, lifted, 5.0)!!, 1e-6)
    }

    @Test
    fun pocketsFilledBetweenTouchingFacesOnly() {
        // Four faces in a square, touching: the hole in the middle is filled.
        val x = floatArrayOf(0f, 36f, 0f, 36f)
        val y = floatArrayOf(0f, 0f, 36f, 36f)
        val r = FloatArray(4) { 21f }
        assertTrue(GroupLayout.pockets(x, y, r).any { it.alpha > 0.99f })
        // Spread far apart: nothing to fill.
        val far = floatArrayOf(0f, 200f, 0f, 200f)
        assertTrue(GroupLayout.pockets(far, floatArrayOf(0f, 0f, 200f, 200f), r).isEmpty())
    }

    @Test
    fun overlappingGroupsAreJoined() {
        val boxes = mapOf(0 to doubleArrayOf(0.0, 0.0, 50.0, 50.0), 1 to doubleArrayOf(40.0, 0.0, 90.0, 50.0), 2 to doubleArrayOf(300.0, 0.0, 340.0, 50.0))
        val merged = GroupLayout.mergeOverlapping(listOf(listOf(0), listOf(1), listOf(2)), 0.0) { g ->
            val b = g.map { boxes.getValue(it) }
            doubleArrayOf(b.minOf { it[0] }, b.minOf { it[1] }, b.maxOf { it[2] }, b.maxOf { it[3] })
        }
        assertEquals(listOf(listOf(0, 1), listOf(2)), merged)
    }

    @Test
    fun lastMovedFromActivityAndPath() {
        val moving = MemberLocation(30.0, -87.0, 10f, speed = 3f, activity = Activity.WALKING, time = 1_000)
        assertEquals(1_000.0, GroupLayout.lastMoved(moving))
        val still = MemberLocation(30.0, -87.0, 10f, activity = Activity.STILL, time = 5_000, points = listOf(Point(30.01, -87.0, 4_000), Point(30.0, -87.0, 4_900)))
        assertEquals(4_000.0, GroupLayout.lastMoved(still))
    }
}
