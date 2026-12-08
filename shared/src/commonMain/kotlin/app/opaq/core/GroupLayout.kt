package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How a group of people close together is drawn on the map: one face per person, each on the side
 * of the group that matches where they really are, sized by how recently they moved, packed tightly
 * with no overlaps, above one pointer whose tip is the group's middle. Display only.
 *
 * Everything here is in screen dp with y growing downwards, worked out from where people really are
 * on screen. A layout depends only on the directions between people, not on how far apart they are,
 * so it holds still while the map zooms and only changes when someone joins or leaves the group.
 */
object GroupLayout {
    /** A face's centre ([x], [y]) and [radius], in dp. */
    data class Circle(val x: Double, val y: Double, val radius: Double)

    /**
     * Packs faces of [radii] round their group's middle, keeping each on the side of the group that
     * [spots] (where people really are, any scale) puts them, [gap] dp apart. Returns each face's
     * centre in dp, relative to the middle of [spots] (not yet lifted above the pointer: see [lift]).
     *
     * Each face starts out in its own direction from the middle, then the faces are pulled together
     * until they touch, which keeps the order (the person furthest north-west stays top-left) while
     * leaving no empty space. People in the same spot are fanned out in a steady order.
     */
    fun pack(spots: List<Pair<Double, Double>>, radii: List<Double>, gap: Double): List<Pair<Double, Double>> {
        val n = spots.size
        require(radii.size == n)
        if (n == 0) return emptyList()
        if (n == 1) return listOf(0.0 to 0.0)
        val cx = spots.sumOf { it.first } / n
        val cy = spots.sumOf { it.second } / n
        val rel = spots.map { (x, y) -> (x - cx) to (y - cy) }
        val spread = rel.maxOf { (x, y) -> hypot(x, y) }
        // The rough size of the packed group: the radius of a disc with the faces' total area.
        val size = sqrt(radii.sumOf { (it + gap / 2) * (it + gap / 2) })
        // Directions from the middle, scaled to the packed size. People (nearly) on the same spot get
        // a small, steady fan so they can be told apart.
        val dir = rel.mapIndexed { i, (x, y) ->
            val fan = GOLDEN * i
            if (spread < 1e-9) (cos(fan) * size * 0.5) to (sin(fan) * size * 0.5)
            else (x / spread * size + cos(fan) * 1e-3) to (y / spread * size + sin(fan) * 1e-3)
        }
        val px = DoubleArray(n) { dir[it].first }
        val py = DoubleArray(n) { dir[it].second }
        val steps = 160
        for (step in 0 until steps) {
            // Pull each face towards its own direction, shrunk towards the middle: early on the
            // direction matters most, later the squeeze, so the faces end up touching in order.
            val squeeze = 0.85 - 0.6 * step / steps
            for (i in 0 until n) {
                px[i] += (dir[i].first * squeeze - px[i]) * 0.12
                py[i] += (dir[i].second * squeeze - py[i]) * 0.12
            }
            separate(px, py, radii, gap, 3)
        }
        // No overlaps at all once done.
        separate(px, py, radii, gap, 40)
        // Centred on the middle, weighted by size, so the pointer sits under the bulk of the group.
        val w = radii.sumOf { it * it }
        val mx = (0 until n).sumOf { px[it] * radii[it] * radii[it] } / w
        val my = (0 until n).sumOf { py[it] * radii[it] * radii[it] } / w
        return (0 until n).map { (px[it] - mx) to (py[it] - my) }
    }

    /** Pushes overlapping faces apart, [passes] times over. Smaller faces move more than larger ones. */
    private fun separate(px: DoubleArray, py: DoubleArray, radii: List<Double>, gap: Double, passes: Int) {
        val n = px.size
        repeat(passes) {
            var moved = false
            for (i in 0 until n) for (j in i + 1 until n) {
                var dx = px[j] - px[i]
                var dy = py[j] - py[i]
                var d = hypot(dx, dy)
                val need = radii[i] + radii[j] + gap
                if (d >= need - 1e-6) continue
                if (d < 1e-9) {
                    val a = GOLDEN * (i + j)
                    dx = cos(a); dy = sin(a); d = 1.0
                }
                val push = need - d
                val share = radii[i] / (radii[i] + radii[j])
                px[i] -= dx / d * push * (1 - share); py[i] -= dy / d * push * (1 - share)
                px[j] += dx / d * push * share; py[j] += dy / d * push * share
                moved = true
            }
            if (!moved) return
        }
    }

    /**
     * Where the outline of [circles] (each grown by [margin]) is lowest along the vertical line at
     * [x]: the y of the bottom edge there, or null when no circle reaches that line.
     */
    fun bottomAt(x: Double, circles: List<Circle>, margin: Double): Double? {
        var best: Double? = null
        for (c in circles) {
            val r = c.radius + margin
            val dx = abs(x - c.x)
            if (dx > r) continue
            val y = c.y + sqrt(r * r - dx * dx)
            if (best == null || y > best) best = y
        }
        return best
    }

    /**
     * How far to move [circles] (centred round the pointer's tip, as [pack] gives them) up, so the
     * outline (grown by [margin]) ends [tail] dp above the tip, straight above it.
     */
    fun lift(circles: List<Circle>, margin: Double, tail: Double): Double {
        val bottom = bottomAt(0.0, circles, margin)
            ?: circles.maxOf { it.y + it.radius + margin }
        return bottom + tail
    }

    /** Three faces whose pocket between them is filled, with how solidly ([alpha], 0 to 1). */
    class Pocket(val a: Int, val b: Int, val c: Int, val alpha: Float)

    /**
     * The pockets between faces that the white backdrop fills, so no map shows through between
     * them. [x], [y] are face centres and [r] the backdrop's radius round each (face plus margin);
     * only faces with [r] over zero count. A pocket is three faces close enough together that the
     * circle through their centres is small, meaning the space between them is closed in. As faces
     * move apart, the pocket fades out rather than vanishing, so the backdrop morphs smoothly.
     */
    fun pockets(x: FloatArray, y: FloatArray, r: FloatArray, n: Int = x.size): List<Pocket> {
        val out = ArrayList<Pocket>()
        if (n < 3) return out
        // Neighbours: faces whose backdrops nearly touch.
        val near = Array(n) { ArrayList<Int>(6) }
        for (i in 0 until n) {
            if (r[i] <= 0f) continue
            for (j in i + 1 until n) {
                if (r[j] <= 0f) continue
                val d = hypot((x[j] - x[i]).toDouble(), (y[j] - y[i]).toDouble())
                if (d < (r[i] + r[j]) * NEAR) { near[i].add(j) }
            }
        }
        for (i in 0 until n) for (jj in near[i].indices) {
            val j = near[i][jj]
            for (kk in jj + 1 until near[i].size) {
                val k = near[i][kk]
                val jk = if (j < k) near[j].contains(k) else near[k].contains(j)
                if (!jk) continue
                val cr = circumradius(x[i], y[i], x[j], y[j], x[k], y[k]) ?: continue
                val limit = (r[i] + r[j] + r[k]) / 3 * POCKET_LIMIT
                val a = ((limit + POCKET_FADE - cr) / POCKET_FADE).coerceIn(0.0, 1.0)
                if (a > 0.0) out.add(Pocket(i, j, k, (a * a * (3 - 2 * a)).toFloat()))
            }
        }
        return out
    }

    private fun circumradius(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Double? {
        val a = hypot((bx - cx).toDouble(), (by - cy).toDouble())
        val b = hypot((ax - cx).toDouble(), (ay - cy).toDouble())
        val c = hypot((ax - bx).toDouble(), (ay - by).toDouble())
        val area2 = abs((bx - ax).toDouble() * (cy - ay) - (cx - ax).toDouble() * (by - ay))
        if (area2 < 1e-6) return null
        return a * b * c / (2 * area2)
    }

    /**
     * Each face's radius in a group of people whose [ages] (seconds since each last moved) are
     * given, by how recently each moved compared with the others: whoever moved most recently is
     * the one largest face ([large]), the quarter who moved longest ago (at least one, in groups of
     * three or more) are small ([small]), and everyone between is medium, from [mediumHigh] down to
     * [mediumLow] in order. Ties go to whoever comes first. One person on their own gets [single].
     */
    fun radii(ages: List<Double>, small: Double, mediumLow: Double, mediumHigh: Double, large: Double, single: Double): List<Double> {
        val n = ages.size
        if (n == 0) return emptyList()
        if (n == 1) return listOf(single)
        val order = ages.indices.sortedWith(compareBy({ ages[it] }, { it }))
        val smallCount = if (n < 3) 0 else maxOf(1, n / 4)
        val mediums = n - 1 - smallCount
        val out = DoubleArray(n)
        order.forEachIndexed { rank, i ->
            out[i] = when {
                rank == 0 -> large
                rank > mediums -> small
                mediums <= 1 -> mediumHigh
                else -> mediumHigh + (mediumLow - mediumHigh) * (rank - 1) / (mediums - 1)
            }
        }
        return out.toList()
    }

    /**
     * When the person behind [loc] last moved, in seconds since the epoch, as far as this phone can
     * tell: now-ish if they're moving, else the newest point of their recent path away from where
     * they are, else a little before their update (they were already still then).
     */
    fun lastMoved(loc: MemberLocation?): Double {
        if (loc == null) return 0.0
        val moving = loc.activity == Activity.WALKING || loc.activity == Activity.DRIVING ||
            loc.activity == Activity.CYCLING || (loc.speed ?: 0f) > 0.5f
        if (moving && loc.status != MemberLocation.PAUSED) return loc.time.toDouble()
        val away = loc.points.filter { metres(it.lat, it.lon, loc.lat, loc.lon) > STILL_METRES }.maxOfOrNull { it.t }
        return (away ?: (loc.time - STILL_GUESS_SECONDS)).toDouble()
    }

    /**
     * Groups that would be drawn over each other. [groups] are indices of people; [box] gives the
     * area a group covers when drawn ([left], [top], [right], [bottom] in dp). Any two groups whose
     * areas come within [pad] dp of each other are joined, the earlier one keeping its place, until
     * none touch. Members stay in the order given.
     */
    fun mergeOverlapping(groups: List<List<Int>>, pad: Double, box: (List<Int>) -> DoubleArray): List<List<Int>> {
        val out = groups.map { it.toMutableList() }.toMutableList()
        val boxes = out.map { box(it) }.toMutableList()
        var guard = out.size * out.size + 4
        while (guard-- > 0) {
            var hit: Pair<Int, Int>? = null
            loop@ for (i in out.indices) for (j in i + 1 until out.size) {
                val a = boxes[i]; val b = boxes[j]
                if (a[0] < b[2] + pad && b[0] < a[2] + pad && a[1] < b[3] + pad && b[1] < a[3] + pad) { hit = i to j; break@loop }
            }
            val (i, j) = hit ?: break
            out[i].addAll(out[j]); out[i].sort()
            out.removeAt(j); boxes.removeAt(j)
            boxes[i] = box(out[i])
        }
        return out
    }

    private fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val k = PI / 180
        val x = (lon2 - lon1) * k * cos((lat1 + lat2) / 2 * k)
        val y = (lat2 - lat1) * k
        return hypot(x, y) * 6_371_000.0
    }

    /** The golden angle, for fanning out people in the same place evenly. */
    private const val GOLDEN = 2.399963229728653

    /** Faces count as neighbours while their backdrops are within this share of touching. */
    private const val NEAR = 1.35f

    /** A pocket is filled while the circle through its three faces is at most this many backdrop radii... */
    private const val POCKET_LIMIT = 1.3

    /** ...and fades out over this many dp past that. */
    private const val POCKET_FADE = 8.0

    private const val STILL_METRES = 30.0
    private const val STILL_GUESS_SECONDS = 600L
}
