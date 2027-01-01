package app.opaq.core

import app.opaq.core.model.Activity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A road from the map tiles on screen, and who can use it. */
class MapRoad(val points: List<GeoPoint>, val walkable: Boolean = true, val drivable: Boolean = true)

/**
 * The map shapes a history path is drawn against: roads and water from the vector tiles already
 * on screen. Nothing is fetched to make it and no location leaves the phone.
 */
class PathMap(
    val roads: List<MapRoad> = emptyList(),
    /** Water areas (lakes, rivers, sea), each a polygon as its rings: the outline, then any islands. */
    val water: List<List<List<GeoPoint>>> = emptyList(),
) {
    companion object {
        val EMPTY = PathMap()
    }
}

/**
 * Turns a moving stretch of recorded history into lines to draw: display only, on this phone.
 * Stored points are never changed, and nothing is sent to a map-matching or routing service.
 *
 * 1. **Clean.** Rough fixes (over 50 m) are left out, and so is a point the person couldn't have
 *    reached and come back from in the time between its neighbours: GPS jumping to one side and
 *    back, which drew the zigzag spikes.
 * 2. **Split.** A step with nothing recorded for a while, a long way between points, or straight
 *    across water is a gap: few or no updates came through (weak signal, phone asleep), so the way
 *    taken there isn't known.
 * 3. **Snap.** Each recorded run is lined up with nearby roads ([RoadSnap]).
 * 4. **Fill gaps.** A gap is drawn as an [Kind.ESTIMATED] stretch along the roads on screen
 *    ([RoadRoute]) when they join its two ends in a believable distance, else as a straight line,
 *    unless that would cross water or be faster than the person was going: then nothing is drawn.
 * 5. **Turn at junctions.** Two snapped points on different roads are joined along the roads,
 *    through the junction, when that's about as direct, rather than cutting across the block.
 * 6. **Smooth.** Corners are rounded off very slightly (Chaikin, cutting at most 3–4 m), so the line
 *    doesn't look jagged but still turns where the road does.
 */
object HistoryPath {
    enum class Kind { RECORDED, ESTIMATED }

    data class Run(val kind: Kind, val points: List<GeoPoint>)

    /** Fixes rougher than this are left out (a network fix can be hundreds of metres off). */
    const val MAX_ACCURACY_METERS = 50f

    /** Longer than this with nothing recorded and no line is drawn at all, not even an estimate. */
    const val MAX_ESTIMATE_SECONDS = 20 * 60L

    /** Nothing recorded for this long (updates go out every ~10 s while moving) may be a gap... */
    private const val GAP_SECONDS = 40L

    /** Faster than this on foot, between points or across a gap, is a GPS jump (running included). */
    private const val WALK_MAX_SPEED = 7.0

    /** A route found for a gap may be this many times the straight distance (plus [ROUTE_EXTRA_METERS]). */
    private const val ROUTE_DETOUR = 2.5
    private const val ROUTE_EXTRA_METERS = 300.0

    /** Two points further apart than this may have gone round a corner between them. */
    private const val TURN_MIN_METERS = 8.0

    /** A snapped point is on its road to within float error; this is how close counts as on it. */
    private const val ON_ROAD_METERS = 1.0

    /** The way round by road may be this many times the straight line (a right angle is 1.41), plus a bit. */
    private const val TURN_DETOUR = 1.5
    private const val TURN_EXTRA_METERS = 20.0

    /** A step crossing water is kept as recorded if a road (a bridge) joins its ends about this directly. */
    private const val BRIDGE_DETOUR = 1.3

    private class Profile(
        val walking: Boolean,
        /** The fastest believable speed between two points. */
        val maxSpeed: Double,
        /** ...and for a gap: someone walking doesn't keep up a run for minutes. */
        val gapSpeed: Double,
        /** A step longer than this with nothing recorded for [GAP_SECONDS] is a gap. */
        val gapMeters: Double,
        /** A step longer than this is a gap however quickly it was made. */
        val longStep: Double,
        /** How far from a road a point may be to be put on it. */
        val snapMeters: Double,
        /** How far from a road a gap's end may be for the estimate to follow roads. */
        val attachMeters: Double,
        /** A point further than this to one side of its neighbours' line... */
        val spikeMeters: Double,
        /** ...that would need this much extra speed to visit is a GPS jump, not a real move. */
        val detourSpeed: Double,
        /** How much of a corner smoothing may cut off. */
        val cornerMeters: Double,
        /** Neighbouring points within this many seconds are averaged a little to steady the line. */
        val steadySeconds: Long,
        /** ...moving a point at most this far. */
        val steadyMeters: Double,
    )

    private val WALK = Profile(true, WALK_MAX_SPEED, 3.5, 60.0, 150.0, 12.0, 40.0, 10.0, 1.5, 3.0, 40, 4.0)
    private val DRIVE = Profile(false, HistorySegments.MAX_STEP_SPEED.toDouble(), HistorySegments.MAX_STEP_SPEED.toDouble(), 250.0, 1500.0, 25.0, 60.0, 20.0, 8.0, 4.0, 8, 8.0)

    /**
     * The lines to draw for [points] (one moving stretch, oldest first) done as [activity]. With
     * [pinFirst], the line still leaves from exactly the first point (the dot of a stop before it)
     * rather than from where that point snaps to a road.
     */
    fun draw(points: List<HistoryPoint>, activity: Activity, map: PathMap = PathMap.EMPTY, pinFirst: Boolean = false): List<Run> {
        val profile = if (activity == Activity.WALKING) WALK else DRIVE
        val clean = clean(points.filter { !it.p }, profile)
        if (clean.size < 2) return emptyList()
        val flat = Flat(clean.first().let { GeoPoint(it.lat, it.lon) })
        val roads = map.roads.filter { if (profile.walking) it.walkable else it.drivable }.map { it.points }
        val water = Water(map.water, flat)
        val graph = RoadGraph(roads, flat, clean.map { GeoPoint(it.lat, it.lon) })

        // Recorded runs, and between each pair whether a gap may be estimated (true) or left empty.
        val runs = mutableListOf(mutableListOf(clean[0]))
        val joins = mutableListOf<Boolean>()
        // Steps over water that a road may turn out to cross directly (a bridge): run index after the step.
        val overWater = mutableSetOf<Int>()
        for (i in 1 until clean.size) {
            val a = clean[i - 1]
            val b = clean[i]
            when (val kind = step(a, b, profile, water, flat)) {
                Step.OK -> runs.last() += b
                Step.GAP, Step.WATER -> {
                    if (kind == Step.WATER) overWater += runs.size
                    joins += true
                    runs += mutableListOf(b)
                }
                Step.BREAK -> {
                    joins += false
                    runs += mutableListOf(b)
                }
            }
        }

        val first = clean.first() === points.firstOrNull()
        val drawn = runs.mapIndexed { k, run ->
            val geo = steady(run, profile).map { GeoPoint(it.lat, it.lon) }
            val snapped = if (geo.size >= 2) followRoads(RoadSnap.snap(geo, roads, profile.snapMeters), graph, flat) else geo
            if (k == 0 && pinFirst && first && snapped.first() != geo.first()) listOf(geo.first()) + snapped else snapped
        }

        val estimated = ArrayList<Run>()
        val recorded = ArrayList<Run>()
        // A recorded run can carry on across a bridge, so build each solid line up as we go.
        var current = ArrayList<GeoPoint>()
        fun flush() {
            if (current.size >= 2) recorded += Run(Kind.RECORDED, smooth(current, profile.cornerMeters, flat))
            current = ArrayList()
        }
        for (k in drawn.indices) {
            if (k > 0) {
                val from = drawn[k - 1].last()
                val to = drawn[k].first()
                val dt = runs[k].first().t - runs[k - 1].last().t
                if (joins[k - 1]) {
                    val fill = fill(from, to, dt, profile, graph, water, flat)
                    if (fill != null && k in overWater && fill.size > 2 && length(fill, flat) <= distance(from, to, flat) * BRIDGE_DETOUR + 50) {
                        // Over a bridge: as recorded as the rest.
                        current.addAll(fill.drop(1))
                        current.addAll(drawn[k].drop(1))
                        continue
                    }
                    flush()
                    if (fill != null) estimated += Run(Kind.ESTIMATED, smooth(fill, profile.cornerMeters, flat))
                } else flush()
            }
            if (current.isEmpty()) current.addAll(drawn[k]) else current.addAll(drawn[k].drop(1))
        }
        flush()
        return estimated + recorded
    }

    /**
     * Turns at junctions: two points on different roads (one before a corner, one after) were
     * joined straight, cutting through the block. Where the roads join them about as directly,
     * the line goes round by the road instead, through the junction. Points off any road are left.
     */
    private fun followRoads(line: List<GeoPoint>, graph: RoadGraph, flat: Flat): List<GeoPoint> {
        if (graph.isEmpty() || line.size < 2) return line
        val out = ArrayList<GeoPoint>(line.size)
        out += line[0]
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val b = line[i]
            val straight = distance(a, b, flat)
            if (straight > TURN_MIN_METERS) {
                val route = graph.route(a, b, ON_ROAD_METERS, straight * TURN_DETOUR + TURN_EXTRA_METERS)
                if (route != null && length(route, flat) > straight + 1.0) out.addAll(route.subList(1, route.size - 1))
            }
            out += b
        }
        return out
    }

    private enum class Step { OK, GAP, WATER, BREAK }

    private fun step(a: HistoryPoint, b: HistoryPoint, profile: Profile, water: Water, flat: Flat): Step {
        val dt = b.t - a.t
        val d = distance(a, b, flat)
        if (dt > MAX_ESTIMATE_SECONDS) return Step.BREAK
        if (dt <= 0) return if (d > 50) Step.BREAK else Step.OK
        // The fixes' own error can make a step look faster than it was.
        val excess = max(0.0, d - (a.acc ?: 0f) - (b.acc ?: 0f))
        if (excess / dt > profile.maxSpeed) return Step.BREAK
        if (dt > GAP_SECONDS && d > profile.gapMeters) return Step.GAP
        if (d > profile.longStep) return Step.GAP
        if (d > 30 && water.crosses(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon))) return Step.WATER
        return Step.OK
    }

    /**
     * What to draw across a gap from [from] to [to], [dt] seconds apart: along the roads if they
     * join them believably, else straight, or nothing if straight would cross water or be too fast.
     */
    private fun fill(from: GeoPoint, to: GeoPoint, dt: Long, profile: Profile, graph: RoadGraph, water: Water, flat: Flat): List<GeoPoint>? {
        val straight = distance(from, to, flat)
        if (straight < 1) return null
        val limit = profile.gapSpeed
        val route = graph.route(from, to, profile.attachMeters, straight * ROUTE_DETOUR + ROUTE_EXTRA_METERS)
        if (route != null) {
            val len = length(route, flat)
            if (dt <= 0 || len / dt <= limit * 1.3) return route
        }
        if (water.crosses(from, to)) return null
        if (dt > 0 && straight / dt > limit) return null
        return listOf(from, to)
    }

    /**
     * Leaves out rough fixes and GPS jumps: a point well to one side of the line between its
     * neighbours that would have taken a burst of speed to visit and come back from.
     */
    internal fun clean(points: List<HistoryPoint>, activity: Activity): List<HistoryPoint> =
        clean(points, if (activity == Activity.WALKING) WALK else DRIVE)

    private fun clean(points: List<HistoryPoint>, profile: Profile): List<HistoryPoint> {
        var ps = points.filter { (it.acc ?: 0f) <= MAX_ACCURACY_METERS }
        if (ps.size < 3) return ps
        val flat = Flat(GeoPoint(ps.first().lat, ps.first().lon))
        repeat(3) {
            val out = ArrayList<HistoryPoint>(ps.size)
            var changed = false
            for (i in ps.indices) {
                val b = ps[i]
                val a = out.lastOrNull()
                val c = ps.getOrNull(i + 1)
                val drop = when {
                    a != null && c != null -> spike(a, b, c, profile, flat)
                    // An end point is a jump if getting to it is impossible but the next step is fine.
                    a == null && c != null -> ps.getOrNull(i + 2)?.let { d -> tooFast(b, c, profile, flat) && !tooFast(c, d, profile, flat) } ?: false
                    a != null -> out.size >= 2 && tooFast(a, b, profile, flat) && !tooFast(out[out.size - 2], a, profile, flat)
                    else -> false
                }
                if (drop) changed = true else out += b
            }
            ps = out
            if (!changed || ps.size < 3) return ps
        }
        return ps
    }

    private fun tooFast(a: HistoryPoint, b: HistoryPoint, profile: Profile, flat: Flat): Boolean {
        val dt = b.t - a.t
        val d = distance(a, b, flat)
        if (dt <= 0) return d > 50
        return max(0.0, d - (a.acc ?: 0f) - (b.acc ?: 0f)) / dt > profile.maxSpeed
    }

    private fun spike(a: HistoryPoint, b: HistoryPoint, c: HistoryPoint, profile: Profile, flat: Flat): Boolean {
        val (ax, ay) = flat.xy(a.lat, a.lon)
        val (bx, by) = flat.xy(b.lat, b.lon)
        val (cx, cy) = flat.xy(c.lat, c.lon)
        val ab = hypot(bx - ax, by - ay)
        val bc = hypot(cx - bx, cy - by)
        val ac = hypot(cx - ax, cy - ay)
        val aside = distanceToSegment(bx, by, ax, ay, cx, cy)
        if (aside <= max(profile.spikeMeters, (b.acc ?: 0f).toDouble())) return false
        val dt = max(1L, c.t - a.t)
        return (ab + bc - ac) / dt > profile.detourSpeed
    }

    /** A light average of each point with close neighbours in time, steadying a wobbling line. */
    private fun steady(run: List<HistoryPoint>, profile: Profile): List<HistoryPoint> {
        if (run.size < 3) return run
        return run.mapIndexed { i, p ->
            if (i == 0 || i == run.size - 1) return@mapIndexed p
            val a = run[i - 1]
            val c = run[i + 1]
            if (p.t - a.t > profile.steadySeconds || c.t - p.t > profile.steadySeconds) return@mapIndexed p
            // Moved a few metres at most, so a real corner isn't cut short.
            val lat = (a.lat + 2 * p.lat + c.lat) / 4
            val lon = (a.lon + 2 * p.lon + c.lon) / 4
            val moved = MotionPolicy.distanceMeters(p.lat, p.lon, lat, lon)
            val k = if (moved <= profile.steadyMeters) 1.0 else profile.steadyMeters / moved
            p.copy(lat = p.lat + (lat - p.lat) * k, lon = p.lon + (lon - p.lon) * k)
        }
    }

    /**
     * Rounds the corners of [line] (Chaikin's corner cutting, three rounds), cutting at most
     * [cornerMeters] from each side of a corner so the line stays on the road it was put on.
     * The ends stay where they are.
     */
    internal fun smooth(line: List<GeoPoint>, cornerMeters: Double, flat: Flat = Flat(line.first())): List<GeoPoint> {
        if (line.size < 3) return line
        var xs = DoubleArray(line.size) { flat.xy(line[it].lat, line[it].lon).first }
        var ys = DoubleArray(line.size) { flat.xy(line[it].lat, line[it].lon).second }
        val rounds = if (line.size > 4000) 1 else if (line.size > 1000) 2 else 3
        repeat(rounds) {
            val nx = ArrayList<Double>(xs.size * 2)
            val ny = ArrayList<Double>(ys.size * 2)
            nx += xs[0]; ny += ys[0]
            for (i in 0 until xs.size - 1) {
                val dx = xs[i + 1] - xs[i]
                val dy = ys[i + 1] - ys[i]
                val len = hypot(dx, dy)
                if (len < 0.01) continue
                val t = min(0.25, cornerMeters / len)
                // The first and last points stay put, so the line still starts and ends where it did.
                if (i > 0) { nx += xs[i] + dx * t; ny += ys[i] + dy * t }
                if (i < xs.size - 2) { nx += xs[i] + dx * (1 - t); ny += ys[i] + dy * (1 - t) }
            }
            nx += xs.last(); ny += ys.last()
            xs = nx.toDoubleArray(); ys = ny.toDoubleArray()
        }
        return xs.indices.map { flat.geo(xs[it], ys[it]) }
    }

    private fun distance(a: HistoryPoint, b: HistoryPoint, flat: Flat): Double {
        val (ax, ay) = flat.xy(a.lat, a.lon)
        val (bx, by) = flat.xy(b.lat, b.lon)
        return hypot(bx - ax, by - ay)
    }

    private fun distance(a: GeoPoint, b: GeoPoint, flat: Flat): Double {
        val (ax, ay) = flat.xy(a.lat, a.lon)
        val (bx, by) = flat.xy(b.lat, b.lon)
        return hypot(bx - ax, by - ay)
    }

    private fun length(line: List<GeoPoint>, flat: Flat): Double = (1 until line.size).sumOf { distance(line[it - 1], line[it], flat) }
}

/** Flat metres east and north of [origin]: plenty accurate over a day's travel on screen. */
internal class Flat(origin: GeoPoint) {
    private val lat0 = origin.lat
    private val lon0 = origin.lon
    private val mLat = 6_371_000.0 * PI / 180
    private val mLon = mLat * cos(lat0 * PI / 180)
    fun xy(lat: Double, lon: Double) = Pair((lon - lon0) * mLon, (lat - lat0) * mLat)
    fun geo(x: Double, y: Double) = GeoPoint(lat0 + y / mLat, lon0 + x / mLon)
}

internal fun distanceToSegment(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
    val dx = bx - ax
    val dy = by - ay
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}

/** Water areas, to tell whether a straight line would run across a lake or a river. */
internal class Water(polygons: List<List<List<GeoPoint>>>, private val flat: Flat) {
    private class Poly(val rings: List<DoubleArray>, val minX: Double, val maxX: Double, val minY: Double, val maxY: Double)

    private val polys: List<Poly> = polygons.mapNotNull { rings ->
        val flatRings = rings.filter { it.size >= 3 }.map { ring ->
            DoubleArray(ring.size * 2).also { arr -> ring.forEachIndexed { i, p -> val (x, y) = flat.xy(p.lat, p.lon); arr[2 * i] = x; arr[2 * i + 1] = y } }
        }
        val outer = flatRings.firstOrNull() ?: return@mapNotNull null
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (i in 0 until outer.size / 2) {
            minX = min(minX, outer[2 * i]); maxX = max(maxX, outer[2 * i])
            minY = min(minY, outer[2 * i + 1]); maxY = max(maxY, outer[2 * i + 1])
        }
        Poly(flatRings, minX, maxX, minY, maxY)
    }

    fun isEmpty() = polys.isEmpty()

    /** Whether more than [WET_METERS] of the straight line from [a] to [b] is over water. */
    fun crosses(a: GeoPoint, b: GeoPoint): Boolean {
        if (polys.isEmpty()) return false
        val (ax, ay) = flat.xy(a.lat, a.lon)
        val (bx, by) = flat.xy(b.lat, b.lon)
        val near = polys.filter { p -> max(ax, bx) >= p.minX && min(ax, bx) <= p.maxX && max(ay, by) >= p.minY && min(ay, by) <= p.maxY }
        if (near.isEmpty()) return false
        val len = hypot(bx - ax, by - ay)
        val steps = max(2, (len / SAMPLE_METERS).toInt())
        var wet = 0.0
        for (s in 0..steps) {
            val t = s.toDouble() / steps
            val x = ax + (bx - ax) * t
            val y = ay + (by - ay) * t
            if (near.any { inside(it, x, y) }) wet += len / steps
            if (wet > WET_METERS) return true
        }
        return false
    }

    private fun inside(p: Poly, x: Double, y: Double): Boolean {
        if (x < p.minX || x > p.maxX || y < p.minY || y > p.maxY) return false
        var odd = false
        for (ring in p.rings) {
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = ring[2 * i]; val yi = ring[2 * i + 1]
                val xj = ring[2 * j]; val yj = ring[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) odd = !odd
                j = i
            }
        }
        return odd
    }

    private companion object {
        const val SAMPLE_METERS = 10.0
        const val WET_METERS = 40.0
    }
}

/**
 * The shortest way along [roads] between two points, on this phone (Dijkstra over the road shapes
 * from the tiles on screen). Roads meet where their shapes share a point, give or take a couple of
 * metres. One-way streets and turn rules aren't known, so it's a good guess, not directions.
 */
internal object RoadRoute {
    fun find(from: GeoPoint, to: GeoPoint, roads: List<List<GeoPoint>>, attachMeters: Double, maxMeters: Double): List<GeoPoint>? =
        if (roads.isEmpty()) null else RoadGraph(roads, Flat(from), listOf(from, to), attachMeters).route(from, to, attachMeters, maxMeters)
}

/**
 * The roads on screen as a network, built once and asked for many routes: nodes are road points,
 * merged when within [JOIN_METERS] of each other (where roads meet), edges the road between them.
 *
 * Routes start and end near [path] (within [reach] metres of the box around it), so only the pieces
 * of road there are kept in the lookup grid; a route between them can still use any road. Zoomed out,
 * the map's roads run for hundreds of kilometres, and a grid of all of them filled the phone's memory.
 */
internal class RoadGraph(roads: List<List<GeoPoint>>, private val flat: Flat, path: List<GeoPoint>, reach: Double = REACH_METERS) {
    private val nx = ArrayList<Double>()
    private val ny = ArrayList<Double>()
    private val edges = ArrayList<MutableList<Pair<Int, Double>>>()
    private val segA = ArrayList<Int>()
    private val segB = ArrayList<Int>()
    private val nodeGrid = HashMap<Long, MutableList<Int>>()
    /** Segments by [SEG_CELL] cell, so finding the road near a point doesn't look at every road. */
    private val segGrid = HashMap<Long, MutableList<Int>>()
    /** The cells routes can start or end in: the box around the path. */
    private val cellsX: LongRange
    private val cellsY: LongRange

    /** How many grid entries there are, for tests: it has to stay small however far out the map is. */
    internal val gridSize get() = segGrid.values.sumOf { it.size }

    init {
        val at = path.map { flat.xy(it.lat, it.lon) }
        cellsX = if (at.isEmpty()) LongRange.EMPTY else cellOf(at.minOf { it.first } - reach, SEG_CELL)..cellOf(at.maxOf { it.first } + reach, SEG_CELL)
        cellsY = if (at.isEmpty()) LongRange.EMPTY else cellOf(at.minOf { it.second } - reach, SEG_CELL)..cellOf(at.maxOf { it.second } + reach, SEG_CELL)
        for (road in roads) {
            var prev = -1
            for (p in road) {
                val (x, y) = flat.xy(p.lat, p.lon)
                val n = node(x, y)
                if (prev >= 0 && prev != n) addSegment(prev, n)
                prev = n
            }
        }
    }

    fun isEmpty() = segA.isEmpty()

    private fun key(cx: Long, cy: Long) = (cx shl 32) xor (cy and 0xffffffffL)
    private fun cellOf(v: Double, size: Double) = kotlin.math.floor(v / size).toLong()

    private fun node(x: Double, y: Double): Int {
        val cx = cellOf(x, JOIN_METERS); val cy = cellOf(y, JOIN_METERS)
        for (dx in -1L..1L) for (dy in -1L..1L) {
            nodeGrid[key(cx + dx, cy + dy)]?.forEach { n -> if (hypot(nx[n] - x, ny[n] - y) <= JOIN_METERS) return n }
        }
        nx += x; ny += y
        edges += mutableListOf<Pair<Int, Double>>()
        val n = nx.size - 1
        nodeGrid.getOrPut(key(cx, cy)) { mutableListOf() } += n
        return n
    }

    private fun addSegment(a: Int, b: Int) {
        val w = hypot(nx[a] - nx[b], ny[a] - ny[b])
        edges[a] += b to w
        edges[b] += a to w
        val s = segA.size
        segA += a; segB += b
        // Only the cells the segment runs through, column by column, not its whole bounding box: a long
        // diagonal piece of motorway 50 km each way has a million cells in its box.
        val (l, r) = if (nx[a] <= nx[b]) a to b else b to a
        val slope = if (nx[r] > nx[l]) (ny[r] - ny[l]) / (nx[r] - nx[l]) else 0.0
        val x0 = max(cellOf(nx[l], SEG_CELL), cellsX.first); val x1 = min(cellOf(nx[r], SEG_CELL), cellsX.last)
        for (cx in x0..x1) {
            // Where the segment enters and leaves this column (a vertical one is all in one column).
            val enters = if (cx * SEG_CELL <= nx[l]) ny[l] else ny[l] + slope * (cx * SEG_CELL - nx[l])
            val leaves = if ((cx + 1) * SEG_CELL >= nx[r]) ny[r] else ny[l] + slope * ((cx + 1) * SEG_CELL - nx[l])
            val y0 = max(cellOf(min(enters, leaves) - EDGE_METERS, SEG_CELL), cellsY.first)
            val y1 = min(cellOf(max(enters, leaves) + EDGE_METERS, SEG_CELL), cellsY.last)
            for (cy in y0..y1) segGrid.getOrPut(key(cx, cy)) { mutableListOf() } += s
        }
    }

    private class Attach(val a: Int, val b: Int, val x: Double, val y: Double, val dist: Double)

    private fun attach(px: Double, py: Double, within: Double): Attach? {
        var best: Attach? = null
        val x0 = cellOf(px - within, SEG_CELL); val x1 = cellOf(px + within, SEG_CELL)
        val y0 = cellOf(py - within, SEG_CELL); val y1 = cellOf(py + within, SEG_CELL)
        val seen = HashSet<Int>()
        for (cx in x0..x1) for (cy in y0..y1) for (s in segGrid[key(cx, cy)].orEmpty()) {
            if (!seen.add(s)) continue
            val ax = nx[segA[s]]; val ay = ny[segA[s]]; val bx = nx[segB[s]]; val by = ny[segB[s]]
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
            val qx = ax + t * dx; val qy = ay + t * dy
            val d = hypot(px - qx, py - qy)
            if (d <= within && (best == null || d < best.dist)) best = Attach(segA[s], segB[s], qx, qy, d)
        }
        return best
    }

    /**
     * The shortest way along the roads from [from] to [to], each within [attachMeters] of a road,
     * if it's at most [maxMeters] long. Starts and ends at [from] and [to] themselves.
     */
    fun route(from: GeoPoint, to: GeoPoint, attachMeters: Double, maxMeters: Double): List<GeoPoint>? {
        if (isEmpty()) return null
        val (fx, fy) = flat.xy(from.lat, from.lon)
        val (tx, ty) = flat.xy(to.lat, to.lon)
        val start = attach(fx, fy, attachMeters) ?: return null
        val end = attach(tx, ty, attachMeters) ?: return null

        fun line(nodes: List<Int>): List<GeoPoint> {
            val out = ArrayList<GeoPoint>()
            out += from
            out += flat.geo(start.x, start.y)
            nodes.forEach { out += flat.geo(nx[it], ny[it]) }
            out += flat.geo(end.x, end.y)
            out += to
            return out.filterIndexed { i, p -> i == 0 || p != out[i - 1] }
        }
        // Both ends on the same piece of road.
        if ((start.a == end.a && start.b == end.b) || (start.a == end.b && start.b == end.a)) return line(emptyList())

        // A* from the start's two nodes to the end's two nodes, only as far as maxMeters.
        val dist = HashMap<Int, Double>()
        val prev = HashMap<Int, Int>()
        val heap = MinHeap()
        fun h(i: Int) = hypot(nx[i] - end.x, ny[i] - end.y)
        for (s in intArrayOf(start.a, start.b)) {
            val d = hypot(nx[s] - start.x, ny[s] - start.y)
            if (d < (dist[s] ?: Double.MAX_VALUE)) { dist[s] = d; heap.push(s, d + h(s)) }
        }
        val goal = mapOf(end.a to hypot(nx[end.a] - end.x, ny[end.a] - end.y), end.b to hypot(nx[end.b] - end.x, ny[end.b] - end.y))
        var bestEnd = -1
        var bestCost = Double.MAX_VALUE
        while (heap.isNotEmpty()) {
            val (u, f) = heap.pop()
            if (f >= bestCost || f > maxMeters) break
            val du = dist[u] ?: continue
            if (f - h(u) > du + 1e-9) continue
            goal[u]?.let { extra -> if (du + extra < bestCost) { bestCost = du + extra; bestEnd = u } }
            for ((v, w) in edges[u]) {
                val d = du + w
                if (d < (dist[v] ?: Double.MAX_VALUE)) { dist[v] = d; prev[v] = u; heap.push(v, d + h(v)) }
            }
        }
        if (bestEnd < 0 || bestCost > maxMeters) return null
        val nodes = ArrayList<Int>()
        var c: Int? = bestEnd
        while (c != null) { nodes += c; c = prev[c] }
        nodes.reverse()
        return line(nodes)
    }

    private companion object {
        const val JOIN_METERS = 3.0
        const val SEG_CELL = 50.0
        /** Further than any route's ends are from the recorded path: snapping and attaching, with room. */
        const val REACH_METERS = 200.0
        /** Float error allowed for where a segment crosses from one cell to the next. */
        const val EDGE_METERS = 0.01
    }

    /** A binary heap of (node, priority): Kotlin's common library has no priority queue. */
    private class MinHeap {
        private var nodes = IntArray(64)
        private var keys = DoubleArray(64)
        private var size = 0
        fun isNotEmpty() = size > 0
        fun push(node: Int, key: Double) {
            if (size == nodes.size) { nodes = nodes.copyOf(size * 2); keys = keys.copyOf(size * 2) }
            var i = size++
            nodes[i] = node; keys[i] = key
            while (i > 0) {
                val p = (i - 1) / 2
                if (keys[p] <= keys[i]) break
                swap(i, p); i = p
            }
        }
        fun pop(): Pair<Int, Double> {
            val top = nodes[0] to keys[0]
            size--
            nodes[0] = nodes[size]; keys[0] = keys[size]
            var i = 0
            while (true) {
                val l = 2 * i + 1; val r = l + 1
                var m = i
                if (l < size && keys[l] < keys[m]) m = l
                if (r < size && keys[r] < keys[m]) m = r
                if (m == i) break
                swap(i, m); i = m
            }
            return top
        }
        private fun swap(a: Int, b: Int) {
            val tn = nodes[a]; nodes[a] = nodes[b]; nodes[b] = tn
            val tk = keys[a]; keys[a] = keys[b]; keys[b] = tk
        }
    }
}
