package app.opaq.core

import app.opaq.core.crypto.PlatformCrypto
import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Point
import app.opaq.core.model.Precision
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** In-memory [HistoryFiles] for tests. */
class MemoryHistoryFiles : HistoryFiles {
    val files = linkedMapOf<String, MutableList<String>>()
    override fun list() = files.keys.toList()
    override fun append(name: String, line: String) { files.getOrPut(name) { mutableListOf() } += line }
    override fun read(name: String) = files[name].orEmpty().toList()
    override fun delete(name: String) { files.remove(name) }
}

class HistoryTest {
    private val t0 = 1_763_000_000L
    private val key = PlatformCrypto.randomBytes(32)
    private val ben = "b".repeat(64)

    private fun at(t: Long, lat: Double, a: Activity, points: List<Point> = emptyList(), precision: Precision? = null) =
        MemberLocation(lat, -87.6, accuracy = 8f, activity = a, time = t, points = points, precision = precision)

    @Test
    fun keepsMovesAndActivityChangesButThinsOutStandingStill() = runTest {
        val files = MemoryHistoryFiles()
        val h = LocationHistory(files)
        // Still for an hour, an update every 5 minutes: kept every 15 minutes.
        (0 until 12).forEach { h.record(key, ben, at(t0 + it * 300L, 41.0, Activity.STILL)) }
        // Then drives off: every update (30 s, ~400 m apart) is kept, plus the path points inside.
        val drive = (1..10).map { i ->
            val t = t0 + 3600 + i * 30L
            at(t, 41.0 + i * 0.004, Activity.DRIVING, points = listOf(Point(41.0 + i * 0.004 - 0.002, -87.6, t - 15)))
        }
        drive.forEach { h.record(key, ben, it) }
        val got = h.read(key, ben, t0, t0 + 7200)
        val still = got.filter { it.a == Activity.STILL }
        assertEquals(listOf(t0, t0 + 900, t0 + 1800, t0 + 2700), still.map { it.t })
        assertEquals(20, got.count { it.a == Activity.DRIVING }, "updates and their path points")
        assertEquals(got.sortedBy { it.t }, got)
        // The same update arriving again (another circle, or a relay replay) isn't stored twice.
        h.record(key, ben, drive.last())
        assertEquals(got.size, h.read(key, ben, t0, t0 + 7200).size)
    }

    @Test
    fun drivesKeepTheirSpeedAndCyclingCountsAsDriving() = runTest {
        val h = LocationHistory(MemoryHistoryFiles())
        // 20 m/s (about 45 mph), with a path point 300 m back 15 s earlier.
        val t = t0 + 60
        h.record(key, ben, at(t, 41.0, Activity.DRIVING, points = listOf(Point(41.0 - 0.0027, -87.6, t - 15))).copy(speed = 20f))
        val got = h.read(key, ben, t0, t0 + 3600)
        assertEquals(20f, got.last().v)
        assertEquals(20.0, got.first().v!!.toDouble(), 1.0)
        // An older phone's "cycling" is stored as driving.
        h.record(key, ben, at(t + 120, 41.01, Activity.CYCLING).copy(speed = 6f))
        assertEquals(Activity.DRIVING, h.read(key, ben, t0, t0 + 3600).last().a)
        // Walking keeps no speed.
        h.record(key, ben, at(t + 600, 41.02, Activity.WALKING).copy(speed = 1.4f))
        assertEquals(null, h.read(key, ben, t0, t0 + 3600).last().v)
        val drive = HistorySegments.build(h.read(key, ben, t0, t0 + 3600)).first { it.activity == Activity.DRIVING }
        assertEquals(20.0, drive.topSpeed!!.toDouble(), 0.1, "the fastest kept speed, reported or worked out from the path")
    }

    @Test
    fun pausesShowInHistory() = runTest {
        // #156: still at home, sharing paused for two hours, then a walk.
        val h = LocationHistory(MemoryHistoryFiles())
        h.record(key, ben, at(t0, 41.0, Activity.STILL))
        h.record(key, ben, at(t0 + 600, 41.0, Activity.STILL).copy(status = MemberLocation.PAUSED))
        h.record(key, ben, at(t0 + 600 + 7200, 41.0, Activity.STILL))
        h.record(key, ben, at(t0 + 600 + 7300, 41.002, Activity.WALKING))
        val segments = HistorySegments.build(h.read(key, ben, t0, t0 + 86_400))
        val pause = segments.single { it.paused }
        assertEquals(t0 + 600, pause.start)
        assertEquals(t0 + 600 + 7200, pause.end, "the pause lasts until the next update")
        assertEquals(listOf(false, true, false, false), segments.map { it.paused })
    }

    @Test
    fun filesAreEncryptedAndDontNameThePerson() = runTest {
        val files = MemoryHistoryFiles()
        val h = LocationHistory(files)
        h.record(key, ben, at(t0, 41.123456, Activity.WALKING))
        val (name, lines) = files.files.entries.single()
        assertFalse(ben.take(16) in name)
        assertFalse(lines.any { "41.123456" in it || "WALKING" in it })
        assertTrue(h.read(PlatformCrypto.randomBytes(32), ben, t0 - 10, t0 + 10).isEmpty(), "unreadable without the key")
        assertEquals(41.123456, h.read(key, ben, t0 - 10, t0 + 10).single().lat)
    }

    @Test
    fun approximateUpdatesArentRecorded() = runTest {
        val h = LocationHistory(MemoryHistoryFiles())
        h.record(key, ben, at(t0, 41.0, Activity.STILL, precision = Precision.CITY))
        assertTrue(h.read(key, ben, t0 - 10, t0 + 10).isEmpty())
    }

    @Test
    fun pruningDropsOldDaysAndPeopleWhoLeft() = runTest {
        val files = MemoryHistoryFiles()
        val h = LocationHistory(files)
        val cal = "c".repeat(64)
        (0..9).forEach { d -> h.record(key, ben, at(t0 + d * 86_400L, 41.0 + d, Activity.STILL)) }
        h.record(key, cal, at(t0, 42.0, Activity.STILL))
        val now = t0 + 9 * 86_400L
        // What the app asks about before deleting: different days, not files.
        assertEquals(3, h.daysBefore(now, 7))
        assertEquals(0, h.daysBefore(now, 30))
        assertEquals(10, h.daysBefore(now, 0))
        h.prune(now, keepDays = 7, keepPubkeys = setOf(ben))
        assertEquals(0, h.daysBefore(now, 7))
        val left = h.read(key, ben, t0 - 86_400, now + 1).map { LocationHistory.day(it.t) }
        assertEquals((LocationHistory.day(now) - 6..LocationHistory.day(now)).toList(), left)
        assertTrue(h.read(key, cal, t0 - 10, t0 + 10).isEmpty(), "Cal left every circle: their history goes")
        h.prune(now, keepDays = 0, keepPubkeys = setOf(ben))
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun turningHistoryOffAndOnRecordsSomeoneStillStraightAway() = runTest {
        val h = LocationHistory(MemoryHistoryFiles())
        h.record(key, ben, at(t0, 41.0, Activity.STILL))
        // An ordinary prune keeps thinning against the last point, which is still stored.
        h.prune(t0 + 30, keepDays = 7, keepPubkeys = setOf(ben))
        h.record(key, ben, at(t0 + 60, 41.0, Activity.STILL))
        assertEquals(listOf(t0), h.read(key, ben, t0 - 10, t0 + 1000).map { it.t })
        // Turned off, then on again a minute later: the next update is the first one kept.
        h.prune(t0 + 90, keepDays = 0, keepPubkeys = setOf(ben))
        h.record(key, ben, at(t0 + 120, 41.0, Activity.STILL))
        assertEquals(listOf(t0 + 120), h.read(key, ben, t0 - 10, t0 + 1000).map { it.t })
    }

    @Test
    fun segmentsFoldShortStopsIntoTheDrive() {
        fun p(t: Long, lat: Double, a: Activity) = HistoryPoint(t0 + t, lat, -87.6, a)
        val points = listOf(
            p(0, 41.0, Activity.STILL), p(900, 41.0, Activity.STILL),
            p(1000, 41.01, Activity.DRIVING), p(1030, 41.02, Activity.DRIVING),
            p(1060, 41.02, Activity.STILL), // a red light
            p(1120, 41.03, Activity.DRIVING), p(1500, 41.10, Activity.DRIVING),
            p(1600, 41.10, Activity.STILL), p(3000, 41.10, Activity.STILL),
        )
        val segments = HistorySegments.build(points)
        assertEquals(listOf(Activity.STILL, Activity.DRIVING, Activity.STILL), segments.map { it.activity })
        assertEquals(t0 + 1000, segments[1].start)
        assertEquals(t0 + 1600, segments[1].end)
        assertTrue(segments[1].meters > 9_000, "about 11 km driven: ${segments[1].meters}")
        assertEquals(0.0, segments[0].meters)
    }

    @Test
    fun aGpsJumpDoesNotMakeTheAverageFasterThanTheTop() {
        // A drive north at 25 m/s (about 56 mph), one update every 10 s, reporting its speed.
        fun p(t: Long, lat: Double, acc: Float? = 8f, v: Float? = 25f) = HistoryPoint(t0 + t, lat, -87.6, Activity.DRIVING, acc, v)
        val step = 25.0 * 10 / 111_195.0                     // degrees of latitude in 10 s
        val points = (0..30).map { p(it * 10L, 41.0 + it * step) }.toMutableList()
        points[10] = p(100, 41.0 + 10 * step + 0.02, v = null)      // a fix 2.2 km off, and back
        points[20] = p(200, 41.0 + 20 * step + 0.01, acc = 900f, v = null)  // a rough network fix
        val drive = HistorySegments.build(points).single()
        val top = drive.topSpeed!!
        val average = drive.averageSpeed!!
        assertEquals(25f, top, 0.01f)
        assertTrue(average <= top, "average $average is never over the top speed $top")
        assertTrue(average > 20f, "about the speed driven: $average")
        // 7.5 km driven; the 500 m round each jump is left out with it, never doubled.
        assertTrue(drive.meters in 6_800.0..7_600.0, "the jumps aren't counted as distance: ${drive.meters}")
    }

    @Test
    fun wholeSecondFixTimesDontInflateTheSpeeds() = runTest {
        // An iPhone driving north at 31 m/s (about 70 mph): a fix about every second, its time cut
        // to whole seconds, and an update every 10 s with the last 6 fixes as its path. Cutting
        // the times can make 1.9 s look like 1, which made point-to-point speeds nearly double.
        val h = LocationHistory(MemoryHistoryFiles())
        val speed = 31.0
        val gaps = listOf(0.9, 1.1, 0.95, 1.05, 1.0, 0.92, 1.08) // seconds between fixes
        val fixes = mutableListOf<Pair<Double, Double>>() // exact time, metres north
        var time = 0.3
        var i = 0
        while (time < 600) {
            fixes += time to speed * time
            time += gaps[i++ % gaps.size]
        }
        fun lat(m: Double) = 41.0 + m / 111_195.0
        var next = 10.0
        fixes.forEachIndexed { k, (ft, _) ->
            if (ft < next) return@forEachIndexed
            val recent = fixes.subList(maxOf(0, k - 5), k + 1)
            val path = recent.dropLast(1).map { (pt, pm) -> Point(lat(pm), -87.6, t0 + pt.toLong()) }
            val (lt, lm) = recent.last()
            h.record(key, ben, at(t0 + lt.toLong(), lat(lm), Activity.DRIVING, points = path).copy(speed = speed.toFloat()))
            next = ft + 10
        }
        val drive = HistorySegments.build(h.read(key, ben, t0, t0 + 3600)).single()
        assertEquals(speed, drive.topSpeed!!.toDouble(), 0.5, "the top speed is the one driven")
        assertEquals(speed, drive.averageSpeed!!.toDouble(), 2.0, "so is the average")
        h.read(key, ben, t0, t0 + 3600).mapNotNull { it.v }.forEach {
            assertTrue(it < speed * 1.3, "no stored speed far over the real one: $it")
        }
    }

    @Test
    fun reportedSpeedsSetTheTopOverOnesWorkedOutFromThePath() {
        // An older file: a path point's speed was worked out across one cut-short second.
        fun p(t: Long, lat: Double, acc: Float?, v: Float?) = HistoryPoint(t0 + t, lat, -87.6, Activity.DRIVING, acc, v)
        val step = 31.0 * 10 / 111_195.0
        val points = (0..30).flatMap { k ->
            listOf(p(k * 10L - 1, 41.0 + (k - 0.1) * step, null, 58f), p(k * 10L, 41.0 + k * step, 8f, 31f))
        }.drop(1)
        val drive = HistorySegments.build(points).single()
        assertEquals(31f, drive.topSpeed!!, 0.01f)
        assertTrue(drive.averageSpeed!! <= 31f)
        // With no reported speed at all, the path's speeds are still used.
        assertEquals(58f, HistorySegments.topSpeed(points.map { it.copy(acc = null) })!!, 0.01f)
    }

    @Test
    fun aShortBlipHasNoAverage() {
        fun p(t: Long, lat: Double) = HistoryPoint(t0 + t, lat, -87.6, Activity.DRIVING, 8f, 20f)
        val drive = HistorySegments.build(listOf(p(0, 41.0), p(10, 41.002))).single()
        assertEquals(null, drive.averageSpeed, "ten seconds is too little to give an average")
    }
}
