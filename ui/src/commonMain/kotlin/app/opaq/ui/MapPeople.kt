package app.opaq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.opaq.core.GroupLayout
import app.opaq.core.Grouping
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.maplibre.compose.overlay.MapOverlayScope
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * A pin on the map (#146): one person on their own, or a group of people whose pins would overlap.
 * [offsets] gives each face's centre in dp from the pointer's tip, which is the middle of where the
 * members really are, and [radii] each face's radius. Both hold still while the map zooms.
 */
internal class PinGroup(val members: List<MapMarker>, val offsets: List<Offset>, val radii: List<Float>) {
    val grouped: Boolean get() = members.size > 1
    val key: String = members.joinToString(",") { it.id }
    val ids: List<String> get() = members.map { it.id }
}

/**
 * Works out who is grouped with whom at a zoom level, and how each group's faces are packed
 * ([GroupLayout.pack]): each on the side of the group where they really are, sized by how recently
 * they moved. Layouts are remembered, so a group's faces stay put while its people move a little.
 */
internal class PinArranger {
    private class Laid(val dirs: List<Offset>, val radii: List<Float>, val offsets: List<Offset>)

    private val laid = HashMap<String, Laid>()

    fun arrange(shown: List<MapMarker>, zoom: Double, nowSeconds: Double): List<PinGroup> {
        // You first, then people online, so your group keeps its place as others come and go.
        val ordered = shown.distinctBy { it.id }.sortedWith(compareBy({ it.kind.ordinal }, { it.id }))
        if (ordered.isEmpty()) return emptyList()
        val world = 512.0 * exp(zoom * ln(2.0))
        // In dp from the first person, so a Float stays exact even zoomed right in.
        val (ox, oy) = mercatorOf(ordered[0].lat, ordered[0].lon)
        val xy = ordered.map { m -> mercatorOf(m.lat, m.lon).let { (x, y) -> Offset(((x - ox) * world).toFloat(), ((y - oy) * world).toFloat()) } }
        val built = HashMap<List<Int>, PinGroup>()
        fun pin(g: List<Int>) = built.getOrPut(g) { build(g.map { ordered[it] }, g.map { xy[it] }, nowSeconds) }
        // Pins that would still be drawn over each other once laid out (a big group is wider than
        // the people in it are apart) are joined into one group.
        val groups = GroupLayout.mergeOverlapping(Grouping.group(ordered.map { it.lat to it.lon }, zoom), 0.0) { g ->
            val p = pin(g)
            val tip = g.fold(Offset.Zero) { a, i -> a + xy[i] } / g.size.toFloat()
            val margin = if (p.grouped) MapPins.MARGIN else 0f
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE
            p.offsets.forEachIndexed { k, o ->
                val rad = p.radii[k] + margin
                l = minOf(l, o.x - rad); r = maxOf(r, o.x + rad); t = minOf(t, o.y - rad)
            }
            doubleArrayOf((tip.x + l).toDouble(), (tip.y + t).toDouble(), (tip.x + r).toDouble(), tip.y.toDouble())
        }
        val out = groups.map { pin(it) }
        laid.keys.retainAll(out.map { it.key }.toSet())
        return out
    }

    private fun build(members: List<MapMarker>, xy: List<Offset>, now: Double): PinGroup {
        if (members.size == 1) {
            return PinGroup(members, listOf(Offset(0f, -(MapPins.SINGLE_FACE / 2 + MapPins.SINGLE_TAIL))), listOf(MapPins.SINGLE_FACE / 2))
        }
        val key = members.joinToString(",") { it.id }
        val ages = members.map { now - GroupLayout.lastMoved(it.location) }
        val radii = GroupLayout.radii(ages, MapPins.MIN_FACE / 2.0, MapPins.MAX_FACE / 2.0, MapPins.SINGLE_FACE / 2.0).map { it.toFloat() }
        val middle = xy.fold(Offset.Zero) { a, o -> a + o } / xy.size.toFloat()
        val spread = xy.maxOf { (it - middle).getDistance() }.coerceAtLeast(1e-3f)
        val dirs = xy.map { (it - middle) / spread }
        // Kept while nobody has moved round the group much and the sizes are about the same.
        laid[key]?.let { old ->
            val same = old.radii.indices.all { abs(old.radii[it] - radii[it]) < RESIZE_DP } &&
                old.dirs.indices.all { (old.dirs[it] - dirs[it]).getDistance() < REARRANGE }
            if (same) return PinGroup(members, old.offsets, old.radii)
        }
        val centres = GroupLayout.pack(xy.map { it.x.toDouble() to it.y.toDouble() }, radii.map { it.toDouble() }, MapPins.GAP.toDouble())
        val circles = centres.mapIndexed { i, (x, y) -> GroupLayout.Circle(x, y, radii[i].toDouble()) }
        val lift = GroupLayout.lift(circles, MapPins.MARGIN.toDouble(), MapPins.GROUP_TAIL.toDouble())
        val offsets = centres.map { (x, y) -> Offset(x.toFloat(), (y - lift).toFloat()) }
        laid[key] = Laid(dirs, radii, offsets)
        return PinGroup(members, offsets, radii)
    }

    private companion object {
        /** A face's size changes once it's off by this many dp, and the faces rearrange once someone's direction moves this far (as a share of the group's spread). */
        const val RESIZE_DP = 1.5f
        const val REARRANGE = 0.35f
    }
}

// The values each person's pin animates, all in screen dp: face centre, pointer tip, face radius,
// backdrop margin round the face, pointer width.
private const val FX = 0
private const val FY = 1
private const val TX = 2
private const val TY = 3
private const val RADIUS = 4
private const val MARGIN = 5
private const val ARROW = 6
private const val VALUES = 7

/** Critically damped, so a glide never overshoots; settles in about [MapPins.SETTLE_MILLIS]. */
private const val OMEGA = 5.8f * 1000f / MapPins.SETTLE_MILLIS

/** How long someone takes to pop onto or off the map, and the gap between one person and the next. */
private const val POP_MILLIS = 280L
private const val POP_STAGGER_MILLIS = 45L

/**
 * Moves everyone's pin smoothly as groups form and split (#146).
 *
 * Each value is drawn as its target plus an offset that springs to zero. A target follows the map
 * exactly (it's worked out from where people are on screen in every frame), so a pinch or fling
 * never makes a face lag behind its spot. When a target jumps (someone joins or leaves a group,
 * the faces are rearranged), the offset takes up the difference, so what's drawn carries on from
 * exactly where it was, at the speed it was going, and glides to its new place: nothing teleports,
 * even when a glide is interrupted by another. All of this runs while drawing, not composing.
 */
internal class PeopleAnimator {
    class Person(var group: PinGroup, var index: Int, var born: Long) {
        val e = FloatArray(VALUES)
        val v = FloatArray(VALUES)
        var leftAt = -1L

        /** Where the shape above the pointer's tip ends, in dp above the tip (smoothed). */
        var attach = Float.NaN

        // As drawn in the last frame, in dp.
        val now = FloatArray(VALUES)
        var scale = 0f
        var alpha = 0f
        var shown = false
        var order = 0
    }

    val people = LinkedHashMap<String, Person>()
    private var seen: List<PinGroup>? = null
    private var lastMs = -1L
    private var moving = false
    private val tips = HashMap<PinGroup, Offset?>()

    /** Advances to [nowMs] for [groups]; [project] puts a person's spot on screen (dp). Returns whether anything is still moving. */
    fun frame(groups: List<PinGroup>, project: (MapMarker) -> Offset?, nowMs: Long): Boolean {
        tips.clear()
        fun tip(g: PinGroup): Offset? = tips.getOrPut(g) {
            var x = 0f; var y = 0f
            for (m in g.members) { val p = project(m) ?: return@getOrPut null; x += p.x; y += p.y }
            Offset(x / g.members.size, y / g.members.size)
        }
        fun target(g: PinGroup, i: Int, out: FloatArray): Boolean {
            val t = tip(g) ?: return false
            out[FX] = t.x + g.offsets[i].x; out[FY] = t.y + g.offsets[i].y
            out[TX] = t.x; out[TY] = t.y
            out[RADIUS] = g.radii[i]
            out[MARGIN] = if (g.grouped) MapPins.MARGIN else 0f
            out[ARROW] = if (g.grouped) MapPins.GROUP_ARROW else MapPins.SINGLE_ARROW
            return true
        }
        // After a rest (only the camera moved, if anything), a new glide starts from its first frame.
        val dt = if (lastMs < 0 || !moving) 0f else ((nowMs - lastMs).coerceIn(0L, 100L)) / 1000f
        lastMs = nowMs
        if (groups !== seen) sync(groups, nowMs, ::target)
        var busy = false
        val goal = FloatArray(VALUES)
        val decay = exp(-OMEGA * dt)
        val done = ArrayList<String>()
        for ((id, p) in people) {
            if (!target(p.group, p.index, goal)) { p.shown = false; continue }
            for (k in 0 until VALUES) {
                // Exact step of a critically damped spring, stable for any frame time.
                val e = p.e[k]; val v = p.v[k]
                val c = v + OMEGA * e
                p.e[k] = (e + c * dt) * decay
                p.v[k] = (v - OMEGA * c * dt) * decay
                if (abs(p.e[k]) < 0.05f && abs(p.v[k]) < 0.5f) { p.e[k] = 0f; p.v[k] = 0f } else busy = true
                p.now[k] = goal[k] + p.e[k]
            }
            if (p.leftAt >= 0) {
                val f = ((nowMs - p.leftAt).toFloat() / POP_MILLIS).coerceIn(0f, 1f)
                p.scale = 1 - f * f * (3 - 2 * f)
                p.alpha = p.scale
                if (f >= 1f) done += id else busy = true
            } else {
                val f = ((nowMs - p.born).toFloat() / POP_MILLIS).coerceIn(0f, 1f)
                p.scale = popScale(f)
                p.alpha = (f * 2.5f).coerceIn(0f, 1f)
                if (f < 1f) busy = true
            }
            p.shown = p.scale > 0.001f
        }
        done.forEach { people.remove(it) }
        // Where each pointer joins the shape above it: the lowest edge straight above its tip, so it
        // stays attached while faces glide past.
        val list = people.values.filter { it.shown }
        val k = 1 - exp(-dt / 0.06f)
        for (p in list) {
            val tx = p.now[TX]; val ty = p.now[TY]
            var best = Float.NaN
            for (q in list) {
                val r = (q.now[RADIUS] + q.now[MARGIN]) * q.scale
                val dx = abs(tx - q.now[FX])
                if (dx >= r) continue
                val bottom = q.now[FY] + sqrt(r * r - dx * dx)
                if (bottom < ty - 1f && (best.isNaN() || bottom > best)) best = bottom
            }
            val raw = (if (best.isNaN()) p.now[FY] + p.now[RADIUS] * p.scale else best) - ty
            if (p.attach.isNaN() || dt == 0f) p.attach = raw else p.attach += (raw - p.attach) * k
            if (abs(raw - p.attach) > 0.2f) busy = true
        }
        moving = busy
        return busy
    }

    private fun sync(groups: List<PinGroup>, nowMs: Long, target: (PinGroup, Int, FloatArray) -> Boolean) {
        seen = groups
        val old = FloatArray(VALUES)
        val new = FloatArray(VALUES)
        val present = HashSet<String>()
        val arriving = ArrayList<Triple<String, PinGroup, Int>>()
        var order = 0
        // Your group drawn last, on top.
        groups.sortedBy { g -> if (g.members.any { it.kind == MapMarker.Kind.ME }) 1 else 0 }.forEach { g ->
            g.members.forEachIndexed { i, m ->
                present += m.id
                val p = people[m.id]
                if (p == null) { arriving += Triple(m.id, g, i); return@forEachIndexed }
                p.order = order++
                val moved = p.group.key != g.key || p.group.offsets[p.index] != g.offsets[i] || p.group.radii[p.index] != g.radii[i] ||
                    p.group.grouped != g.grouped
                if (moved && target(p.group, p.index, old) && target(g, i, new)) {
                    for (k in 0 until VALUES) p.e[k] += old[k] - new[k]
                }
                if (p.leftAt >= 0) {
                    // Back before it had gone: grow again from the size it had shrunk to.
                    p.born = nowMs - (p.scale * POP_MILLIS).toLong()
                    p.leftAt = -1
                }
                p.group = g; p.index = i
            }
        }
        // People new to the map pop in one after another, west to east.
        arriving.sortedBy { (_, g, i) -> g.members[i].lon }.forEachIndexed { k, (id, g, i) ->
            people[id] = Person(g, i, nowMs + k * POP_STAGGER_MILLIS).also { it.order = order++ }
        }
        // People who left the map shrink away where they were, the same way.
        people.filter { (id, p) -> id !in present && p.leftAt < 0 }.values
            .sortedBy { it.group.members[it.index].lon }
            .forEachIndexed { k, p -> p.leftAt = nowMs + k * POP_STAGGER_MILLIS; p.order = -1 }
    }

    /** Draws the pins as they are now: one shadow, the white backdrops and pointers, then the faces. */
    fun DrawScope.drawPins(painters: Map<String, Painter>, keyOf: (MapMarker) -> String, hits: FaceHits) {
        val u = density
        val list = people.values.filter { it.shown }.sortedBy { it.order }
        if (list.isEmpty()) { hits.faces = emptyList(); return }
        val n = list.size
        val xs = FloatArray(n) { list[it].now[FX] }
        val ys = FloatArray(n) { list[it].now[FY] }
        val back = FloatArray(n) { (list[it].now[RADIUS] + list[it].now[MARGIN]) * list[it].scale }
        // Pockets only between faces in groups (singles have no backdrop of their own beyond their face).
        val grouped = FloatArray(n) { if (list[it].now[MARGIN] > 0.5f) back[it] else 0f }
        val pockets = GroupLayout.pockets(xs, ys, grouped)
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        list.forEachIndexed { i, p ->
            l = minOf(l, xs[i] - back[i], p.now[TX] - p.now[ARROW]); r = maxOf(r, xs[i] + back[i], p.now[TX] + p.now[ARROW])
            t = minOf(t, ys[i] - back[i]); b = maxOf(b, ys[i] + back[i], p.now[TY])
        }
        // Only as large as the screen needs, however far off it people are.
        val area = Rect(maxOf(l - 12, -40f) * u, maxOf(t - 12, -40f) * u, minOf(r * u + 12 * u, size.width + 40 * u), minOf(b * u + 12 * u, size.height + 40 * u))
        if (area.width <= 0f || area.height <= 0f) { hits.faces = emptyList(); return }
        fun shape(grow: Float, color: Color) {
            pockets.forEach { k ->
                drawPath(
                    Path().apply { moveTo(xs[k.a] * u, ys[k.a] * u); lineTo(xs[k.b] * u, ys[k.b] * u); lineTo(xs[k.c] * u, ys[k.c] * u); close() },
                    color.copy(alpha = k.alpha * minOf(list[k.a].alpha, list[k.b].alpha, list[k.c].alpha)),
                )
            }
            list.forEachIndexed { i, p ->
                val a = p.alpha
                if (a <= 0f) return@forEachIndexed
                // The pointer: its base reaches up inside the shape above its tip, so they join.
                val w = p.now[ARROW] * p.scale / 2
                val tipX = p.now[TX] * u; val tipY = p.now[TY] * u
                val baseY = tipY + (p.attach - MapPins.ARROW_INSET * p.scale) * u
                // Shrinking away, the pointer shrinks towards the shape rather than off its tip.
                val tipNow = baseY + (tipY - baseY) * p.scale
                if (p.attach < 0f) {
                    drawPath(
                        Path().apply { moveTo(tipX - w * u - grow, baseY - grow); lineTo(tipX + w * u + grow, baseY - grow); lineTo(tipX, tipNow + grow); close() },
                        color.copy(alpha = a),
                    )
                }
                drawCircle(color.copy(alpha = a), back[i] * u + grow, Offset(xs[i] * u, ys[i] * u))
            }
        }
        // One soft shadow under everything: each layer drawn solid, then faded as a whole, so overlaps don't darken.
        for (spread in floatArrayOf(3.5f, 2f, 0.8f)) {
            drawContext.canvas.saveLayer(area, Paint().apply { alpha = 0.07f })
            translate(0f, 1.5f * u) { shape(spread * u, Color.Black) }
            drawContext.canvas.restore()
        }
        shape(0f, Color.White)
        val faces = ArrayList<FaceHits.Face>(n)
        list.forEachIndexed { i, p ->
            val m = p.group.members[p.index]
            val painter = painters[keyOf(m)]
            val radius = p.now[RADIUS] * p.scale
            if (painter != null && radius > 0f) {
                val side = radius * 2 * u
                translate(xs[i] * u - side / 2, ys[i] * u - side / 2) { with(painter) { draw(Size(side, side), alpha = p.alpha) } }
            }
            if (p.leftAt < 0) {
                faces += FaceHits.Face(xs[i], ys[i], radius, back[i], m.id, if (p.group.grouped) p.group.ids else null, p.now[TX], p.now[TY], p.now[ARROW] / 2, p.attach)
            }
        }
        hits.faces = faces
    }
}

/** A face's size as it pops in, [f] from 0 to 1: grows quickly, a little past full size, and settles. */
private fun popScale(f: Float): Float {
    if (f <= 0f) return 0f
    val c = 1.2f
    val t = f - 1
    return 1 + (c + 1) * t * t * t + c * t * t
}

/**
 * The people on the map (#146), drawn in one canvas over it. Faces take no touches, so a pinch or
 * drag that starts on one still moves the map; [hits] keeps where each is drawn for the map's own
 * tap to be matched to it. Moving and zooming the map only redraws this, never recomposes it.
 */
@Composable
internal fun PeopleLayer(
    groups: List<PinGroup>,
    painters: Map<String, Painter>,
    keyOf: (MapMarker) -> String,
    camera: () -> Any?,
    project: (MapMarker) -> DpOffset?,
    hits: FaceHits,
    modifier: Modifier = Modifier,
) {
    val animator = remember { PeopleAnimator() }
    val clock = remember { kotlin.time.TimeSource.Monotonic.markNow() }
    val frames = remember { mutableLongStateOf(0L) }
    val awake = remember { MutableStateFlow(false) }
    // Frames are only asked for while something animates; otherwise the canvas redraws when the
    // camera moves or the pins change.
    LaunchedEffect(animator) {
        while (true) {
            awake.first { it }
            while (awake.value) withFrameNanos { frames.longValue = it }
        }
    }
    Canvas(modifier) {
        frames.longValue
        camera()
        val busy = animator.frame(groups, { m -> project(m)?.let { Offset(it.x.value, it.y.value) } }, clock.elapsedNow().inWholeMilliseconds)
        with(animator) { drawPins(painters, keyOf, hits) }
        awake.value = busy
    }
}

/**
 * Says how many people each group holds, for screen readers (and the UI tests), over its pointer.
 * Only changes when the groups do.
 */
@Composable
internal fun MapOverlayScope.PinLabels(groups: List<PinGroup>) {
    groups.filter { it.grouped }.forEach { g ->
        key(g.key) {
            val (x, y) = g.members.fold(0.0 to 0.0) { (ax, ay), m -> mercatorOf(m.lat, m.lon).let { (mx, my) -> ax + mx to ay + my } }
                .let { (ax, ay) -> ax / g.members.size to ay / g.members.size }
            val lon = x * 360.0 - 180.0
            val lat = kotlin.math.atan(kotlin.math.sinh(kotlin.math.PI * (1 - 2 * y))) * 180.0 / kotlin.math.PI
            Box(
                Modifier
                    .placedAt(org.maplibre.spatialk.geojson.Position(lon, lat), Alignment.BottomCenter)
                    .size(MapPins.GROUP_ARROW.dp, MapPins.GROUP_TAIL.dp)
                    .semantics { contentDescription = "${g.members.size} people here" },
            )
        }
    }
}

/** Where the faces are drawn, front last, so a tap on the map can be matched to one. */
internal class FaceHits {
    /**
     * A face as drawn, in screen dp: its centre and [radius], its backdrop's radius, who it is,
     * its group's people (null on their own), and its pointer's tip, half width and top.
     */
    class Face(
        val x: Float, val y: Float, val radius: Float, val backdrop: Float, val id: String, val group: List<String>?,
        val tipX: Float, val tipY: Float, val halfArrow: Float, val attach: Float,
    )

    sealed class Hit {
        class Person(val id: String) : Hit()

        /** A group's backdrop or pointer, with the area its faces cover. */
        class Group(val ids: List<String>, val faces: DpRect) : Hit()
    }

    var faces: List<Face> = emptyList()

    /** What's under [at] (screen dp): the front face there, else a group's backdrop or pointer. */
    fun at(at: DpOffset): Hit? {
        val x = at.x.value; val y = at.y.value
        val list = faces
        list.asReversed().firstOrNull { hypot(it.x - x, it.y - y) <= it.radius + TOUCH_SLOP }?.let { return Hit.Person(it.id) }
        val behind = list.asReversed().firstOrNull { f ->
            f.group != null && (hypot(f.x - x, f.y - y) <= f.backdrop + TOUCH_SLOP ||
                (abs(x - f.tipX) <= f.halfArrow + TOUCH_SLOP && y <= f.tipY + TOUCH_SLOP && y >= f.tipY + f.attach - TOUCH_SLOP))
        } ?: return null
        val ids = behind.group ?: return null
        val members = list.filter { it.group == ids }
        val area = DpRect(
            members.minOf { it.x - it.radius }.dp, members.minOf { it.y - it.radius }.dp,
            members.maxOf { it.x + it.radius }.dp, members.maxOf { it.y + it.radius }.dp,
        )
        return Hit.Group(ids, area)
    }

    private companion object {
        const val TOUCH_SLOP = 4f
    }
}
