package app.opaq.core

import app.opaq.core.HistoryPath.Kind
import app.opaq.core.model.Activity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryPathTest {
    private val metersPerDegree = 6_371_000.0 * PI / 180

    /** A point [east] and [north] metres from a fixed origin. */
    private fun at(east: Double, north: Double) = GeoPoint(41.0 + north / metersPerDegree, -87.6 + east / (metersPerDegree * cos(41.0 * PI / 180)))

    private fun point(t: Long, east: Double, north: Double, a: Activity = Activity.WALKING, acc: Float? = null): HistoryPoint {
        val g = at(east, north)
        return HistoryPoint(t, g.lat, g.lon, a, acc)
    }

    private fun meters(a: GeoPoint, b: GeoPoint) = MotionPolicy.distanceMeters(a.lat, a.lon, b.lat, b.lon)

    /** How far [p] is from the line through [line]'s points. */
    private fun offLine(p: GeoPoint, line: List<GeoPoint>): Double {
        val flat = Flat(line.first())
        val (px, py) = flat.xy(p.lat, p.lon)
        return (1 until line.size).minOf { i ->
            val (ax, ay) = flat.xy(line[i - 1].lat, line[i - 1].lon)
            val (bx, by) = flat.xy(line[i].lat, line[i].lon)
            distanceToSegment(px, py, ax, ay, bx, by)
        }
    }

    /** A lake 400 m across between x = 100 and x = 500, from y = -300 to y = 300. */
    private val lake = listOf(listOf(at(100.0, -300.0), at(500.0, -300.0), at(500.0, 300.0), at(100.0, 300.0)))

    /** A walk east along y = 0 at 1.5 m/s, a point every 10 s. */
    private fun walk(fromX: Double, toX: Double, startT: Long): List<HistoryPoint> =
        (0..((toX - fromX) / 15).toInt()).map { i -> point(startT + i * 10L, fromX + i * 15.0, 0.0) }

    @Test
    fun gpsSpikesAreLeftOut() {
        // Walking east along y = 0, with two fixes thrown 60 m to the side.
        val path = walk(0.0, 300.0, 0).toMutableList()
        path[5] = path[5].let { point(it.t, 75.0, 60.0) }
        path[12] = path[12].let { point(it.t, 180.0, -70.0) }
        val runs = HistoryPath.draw(path, Activity.WALKING)
        assertEquals(1, runs.size)
        assertEquals(Kind.RECORDED, runs[0].kind)
        val straight = listOf(at(0.0, 0.0), at(300.0, 0.0))
        runs[0].points.forEach { assertTrue(offLine(it, straight) < 1.0, "the line should stay on the walk, not go out to the spikes") }
    }

    @Test
    fun roughFixesAreLeftOut() {
        val path = walk(0.0, 150.0, 0).toMutableList()
        path[4] = point(path[4].t, 60.0, 250.0, acc = 400f)
        val runs = HistoryPath.draw(path, Activity.WALKING)
        runs.flatMap { it.points }.forEach { assertTrue(offLine(it, listOf(at(0.0, 0.0), at(150.0, 0.0))) < 1.0) }
    }

    @Test
    fun aRealCornerIsKept() {
        // East 150 m, then north 150 m: a real turn, walked steadily.
        val east = (0..10).map { point(it * 10L, it * 15.0, 0.0) }
        val north = (1..10).map { point(100L + it * 10L, 150.0, it * 15.0) }
        val runs = HistoryPath.draw(east + north, Activity.WALKING)
        assertEquals(1, runs.size)
        val line = runs[0].points
        assertTrue(meters(line.last(), at(150.0, 150.0)) < 0.5, "the line ends where the walk did")
        assertTrue(meters(line.first(), at(0.0, 0.0)) < 0.5, "the line starts where the walk did")
        // The corner is rounded, but only by a few metres.
        val nearest = line.minOf { meters(it, at(150.0, 0.0)) }
        assertTrue(nearest in 0.5..8.0, "corner cut by $nearest m")
    }

    @Test
    fun smoothingRoundsCornersByOnlyAFewMetres() {
        val zig = listOf(at(0.0, 0.0), at(100.0, 0.0), at(100.0, 100.0), at(200.0, 100.0))
        val out = HistoryPath.smooth(zig, 5.0)
        assertTrue(out.size > zig.size)
        assertEquals(zig.first(), out.first())
        assertTrue(meters(out.last(), zig.last()) < 0.01)
        out.forEach { assertTrue(offLine(it, zig) < 3.0) }
    }

    @Test
    fun noLineIsDrawnAcrossALakeWhenNothingWasRecorded() {
        // Recorded on the west shore, then nothing for 5 minutes, then on the east shore.
        val west = walk(0.0, 90.0, 0)
        val east = walk(510.0, 600.0, 360)
        val runs = HistoryPath.draw(west + east, Activity.WALKING, PathMap(water = listOf(lake)))
        assertTrue(runs.none { it.kind == Kind.ESTIMATED }, "no guess straight over the water")
        assertEquals(2, runs.size)
        runs.flatMap { it.points }.forEach { p -> assertTrue(meters(p, at(300.0, 0.0)) > 200, "nothing drawn over the lake") }
    }

    @Test
    fun aGapRoundALakeFollowsTheRoad() {
        // A road round the north of the lake.
        val road = MapRoad(listOf(at(0.0, 0.0), at(90.0, 0.0), at(90.0, 350.0), at(510.0, 350.0), at(510.0, 0.0), at(600.0, 0.0)))
        val west = walk(0.0, 90.0, 0)
        val east = walk(510.0, 600.0, 600)
        val runs = HistoryPath.draw(west + east, Activity.WALKING, PathMap(listOf(road), listOf(lake)))
        val guess = runs.filter { it.kind == Kind.ESTIMATED }
        assertEquals(1, guess.size, "the gap is drawn as an estimate")
        guess[0].points.forEach { p -> assertTrue(offLine(p, road.points) < 6.0, "the estimate keeps to the road") }
        assertTrue(guess[0].points.any { it.lat > at(0.0, 300.0).lat }, "it goes round the lake")
    }

    @Test
    fun aGapOnLandIsAStraightEstimate() {
        val west = walk(0.0, 90.0, 0)
        val east = walk(400.0, 500.0, 300)
        val runs = HistoryPath.draw(west + east, Activity.WALKING)
        val guess = runs.single { it.kind == Kind.ESTIMATED }
        assertTrue(meters(guess.points.first(), at(90.0, 0.0)) < 1.0)
        assertTrue(meters(guess.points.last(), at(400.0, 0.0)) < 1.0)
        assertEquals(2, runs.count { it.kind == Kind.RECORDED })
    }

    @Test
    fun aLongSilenceIsNotGuessed() {
        val west = walk(0.0, 90.0, 0)
        val east = walk(400.0, 500.0, 60 * 60)
        val runs = HistoryPath.draw(west + east, Activity.WALKING)
        assertTrue(runs.none { it.kind == Kind.ESTIMATED })
    }

    @Test
    fun anImpossiblyFastGapIsNotGuessed() {
        // 2 km on foot in 2 minutes.
        val runs = HistoryPath.draw(walk(0.0, 90.0, 0) + walk(2000.0, 2090.0, 180), Activity.WALKING)
        assertTrue(runs.none { it.kind == Kind.ESTIMATED })
    }

    @Test
    fun drivingOverABridgeStaysSolid() {
        // A road straight across the lake (a bridge) with points 200 m apart, 10 s apart.
        val bridge = MapRoad(listOf(at(-100.0, 0.0), at(700.0, 0.0)))
        val drive = (0..4).map { point(it * 10L, it * 150.0, 3.0, Activity.DRIVING) }
        val runs = HistoryPath.draw(drive, Activity.DRIVING, PathMap(listOf(bridge), listOf(lake)))
        assertTrue(runs.all { it.kind == Kind.RECORDED }, "a drive over a bridge is not a guess")
        assertEquals(1, runs.size)
    }

    @Test
    fun steadyWalkIsOneSolidLine() {
        val runs = HistoryPath.draw(walk(0.0, 600.0, 0), Activity.WALKING)
        assertEquals(listOf(Kind.RECORDED), runs.map { it.kind })
    }

    @Test
    fun theFirstPointCanBePinned() {
        val road = MapRoad(listOf(at(-50.0, 8.0), at(400.0, 8.0)))
        val path = walk(0.0, 150.0, 0)
        val pinned = HistoryPath.draw(path, Activity.WALKING, PathMap(listOf(road)), pinFirst = true)
        assertTrue(meters(pinned[0].points.first(), at(0.0, 0.0)) < 0.1)
        val loose = HistoryPath.draw(path, Activity.WALKING, PathMap(listOf(road)))
        assertTrue(meters(loose[0].points.first(), at(0.0, 8.0)) < 0.5)
    }

    @Test
    fun routeJoinsRoadsThatMeet() {
        val a = listOf(at(0.0, 0.0), at(200.0, 0.0))
        val b = listOf(at(200.0, 0.0), at(200.0, 200.0))
        val route = RoadRoute.find(at(10.0, 2.0), at(198.0, 190.0), listOf(a, b), 20.0, 1000.0)
        assertTrue(route != null)
        assertTrue(route.any { meters(it, at(200.0, 0.0)) < 1.0 }, "turns at the junction")
        assertEquals(null, RoadRoute.find(at(10.0, 2.0), at(500.0, 500.0), listOf(a, b), 20.0, 1000.0))
    }

    @Test
    fun aTurnGoesThroughTheJunctionNotAcrossTheBlock() {
        // Driving south down one street, then east along another, with a fix every 60 m or so:
        // the last fix before the corner and the first after it are on different streets.
        val southbound = MapRoad(listOf(at(0.0, 400.0), at(0.0, 0.0), at(0.0, -200.0)))
        val eastbound = MapRoad(listOf(at(-200.0, 0.0), at(0.0, 0.0), at(400.0, 0.0)))
        val drive = listOf(
            point(0, 2.0, 300.0, Activity.DRIVING), point(5, -3.0, 220.0, Activity.DRIVING), point(10, 4.0, 140.0, Activity.DRIVING),
            point(15, -2.0, 60.0, Activity.DRIVING), point(20, 60.0, 5.0, Activity.DRIVING), point(25, 140.0, -4.0, Activity.DRIVING),
            point(30, 220.0, 3.0, Activity.DRIVING),
        )
        val runs = HistoryPath.draw(drive, Activity.DRIVING, PathMap(listOf(southbound, eastbound)))
        assertEquals(1, runs.size)
        val line = runs[0].points
        val corner = line.minOf { meters(it, at(0.0, 0.0)) }
        assertTrue(corner < 3.0, "the turn should go through the junction, came within $corner m")
        line.forEach { p -> assertTrue(offLine(p, listOf(at(0.0, 400.0), at(0.0, 0.0), at(400.0, 0.0))) < 3.0, "the line keeps to the streets") }
    }

    /** Zoomed out, the roads on screen run for hundreds of km. The lookup grid used to take every cell
     *  in each piece's bounding box, and the app ran out of memory while pinching the history map. */
    @Test
    fun zoomedOutRoadsDontFillMemory() {
        val roads = (-20..20).map { i -> listOf(at(-200_000.0, -200_000.0 + i * 5_000), at(200_000.0, 200_000.0 + i * 5_000)) }
        val path = listOf(at(0.0, 0.0), at(3_000.0, 3_000.0))
        val graph = RoadGraph(roads, Flat(path.first()), path)
        assertTrue(graph.gridSize < 1_000, "only road near the path is looked up, not ${graph.gridSize} cells")
        // A path that long itself still takes only the cells its roads run through.
        val long = RoadGraph(roads, Flat(path.first()), listOf(at(-50_000.0, -50_000.0), at(50_000.0, 50_000.0)))
        assertTrue(long.gridSize < 200_000, "${long.gridSize} cells")
    }

    @Test
    fun longDiagonalRoadsAreStillFound() {
        // Steep, shallow, vertical, level and backwards: a point anywhere along each is on it.
        val ends = listOf(at(900.0, 7_000.0), at(7_000.0, 900.0), at(0.0, 7_000.0), at(7_000.0, 0.0), at(-6_000.0, 4_000.0), at(-3_000.0, -7_000.0))
        for (end in ends) {
            val start = at(0.0, 0.0)
            fun along(t: Double) = GeoPoint(start.lat + (end.lat - start.lat) * t, start.lon + (end.lon - start.lon) * t)
            for (k in 0 until 200) {
                val a = along(k / 200.0)
                val b = along((k + 1) / 200.0)
                val route = RoadRoute.find(a, b, listOf(listOf(start, end)), attachMeters = 1.0, maxMeters = 100.0)
                assertTrue(route != null, "no road found at $k of 200 towards $end")
            }
        }
    }
}
