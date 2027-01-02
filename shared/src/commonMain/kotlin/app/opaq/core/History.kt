package app.opaq.core

import app.opaq.core.crypto.Nip44
import app.opaq.core.crypto.PlatformCrypto
import app.opaq.core.crypto.toHex
import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Precision
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Where location history is kept on the phone: small text files that only grow by appending.
 * Android keeps them in the app's private files, iOS in Application Support (not backed up).
 */
interface HistoryFiles {
    fun list(): List<String>
    fun append(name: String, line: String)
    fun read(name: String): List<String>
    fun delete(name: String)
}

/** One remembered position, with what the person was doing (still, walking, driving...). */
@Serializable
data class HistoryPoint(
    val t: Long,
    val lat: Double,
    val lon: Double,
    val a: Activity = Activity.UNKNOWN,
    val acc: Float? = null,
    /** Speed in m/s, kept while driving. Missing in older files. */
    val v: Float? = null,
    /** Sharing was paused here (#156): the person's last update before a pause. */
    val p: Boolean = false,
)

/**
 * Location history (#58), kept only on this phone, never sent anywhere.
 *
 * - One file per person per UTC day, named from a hash of their key (not the key itself). Each
 *   line is a batch of points encrypted with NIP-44 under a key kept in the (Keystore- or
 *   Keychain-protected) app state, so the files are unreadable without it.
 * - Points are thinned as they arrive: while moving, about one every 15 m or 2 minutes; while
 *   still, one every 15 minutes or after a real move. A change of activity is always kept.
 * - Approximate (area or city only) updates aren't recorded.
 */
class LocationHistory(private val files: HistoryFiles) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val points = ListSerializer(HistoryPoint.serializer())
    private val lastKept = HashMap<String, HistoryPoint?>()

    suspend fun record(key: ByteArray, pubkey: String, loc: MemberLocation) = mutex.withLock {
        if (loc.precision != null && loc.precision != Precision.EXACT) return@withLock
        val prefix = prefix(pubkey)
        var last = lastKept.getOrPut(pubkey) { latestStored(key, prefix) }
        // Sharing paused (#156): one marker point, so history shows how long the pause lasted.
        if (loc.status == MemberLocation.PAUSED) {
            val pause = HistoryPoint(loc.time, loc.lat, loc.lon, Activity.STILL, loc.accuracy, p = true)
            if (last?.p == true || (last != null && pause.t <= last.t)) return@withLock
            lastKept[pubkey] = pause
            files.append("$prefix${day(pause.t)}", Nip44.encrypt(json.encodeToString(points, listOf(pause)), conversationKey(key)))
            return@withLock
        }
        val activity = drivingIfCycling(loc.activity)
        val sorted = (loc.points.map { HistoryPoint(it.t, it.lat, it.lon, activity) } +
            HistoryPoint(loc.time, loc.lat, loc.lon, activity, loc.accuracy, loc.speed)).sortedBy { it.t }
        // While driving, keep the speed: the reported one for the newest point, and for the recent
        // path the distance along it to the newest point over the time that took. Not point to
        // point: fixes come about a second apart and their times are whole seconds, so one step
        // could make 1.9 s look like 1 and the speed nearly double (a 70 mph drive showed 130).
        val candidates = if (activity != Activity.DRIVING) sorted.map { it.copy(v = null) } else sorted.mapIndexed { i, p ->
            if (p.v != null) return@mapIndexed p
            val last = sorted.last()
            val dt = last.t - p.t
            if (dt < MIN_PATH_SPEED_SECONDS) return@mapIndexed p
            val meters = (i until sorted.size - 1).sumOf { k ->
                MotionPolicy.distanceMeters(sorted[k].lat, sorted[k].lon, sorted[k + 1].lat, sorted[k + 1].lon)
            }
            p.copy(v = (meters / dt).toFloat().takeIf { it < 90f })
        }
        val kept = mutableListOf<HistoryPoint>()
        for (p in candidates) {
            if (keep(last, p)) {
                kept += p
                last = p
            }
        }
        if (kept.isEmpty()) return@withLock
        lastKept[pubkey] = last
        kept.groupBy { day(it.t) }.forEach { (d, ps) ->
            files.append("$prefix$d", Nip44.encrypt(json.encodeToString(points, ps), conversationKey(key)))
        }
    }

    /** Points for [pubkey] between [from] and [to] (seconds), oldest first. */
    suspend fun read(key: ByteArray, pubkey: String, from: Long, to: Long): List<HistoryPoint> = mutex.withLock {
        val prefix = prefix(pubkey)
        (day(from)..day(to)).flatMap { d -> readFile(key, "$prefix$d") }
            .filter { it.t in from until to }
            .distinctBy { it.t }
            .sortedBy { it.t }
    }

    /**
     * Deletes days older than [keepDays] and everything about people no longer in [keepPubkeys]
     * (they left your circles, so you stop keeping their history). [keepDays] 0 deletes it all.
     */
    suspend fun prune(now: Long, keepDays: Int, keepPubkeys: Set<String>) = mutex.withLock {
        val oldest = oldestKept(now, keepDays)
        val prefixes = keepPubkeys.map { prefix(it) }.toSet()
        files.list().filter { it.startsWith("h-") }.forEach { name ->
            val prefix = name.substringBeforeLast('-') + "-"
            val d = name.substringAfterLast('-').toLongOrNull()
            if (d == null || d < oldest || prefix !in prefixes) files.delete(name)
        }
        // Forget points whose file is gone too: after history is turned off and on again, someone who
        // stayed put would otherwise be thinned against a point that no longer exists.
        lastKept.entries.removeAll { (pubkey, last) -> pubkey !in keepPubkeys || (last != null && day(last.t) < oldest) }
    }

    /** The first day kept when keeping [keepDays]; 0 keeps none. */
    private fun oldestKept(now: Long, keepDays: Int): Long = if (keepDays <= 0) Long.MAX_VALUE else day(now) - keepDays + 1

    /** How many different days [prune] with [keepDays] would delete for being too old. */
    suspend fun daysBefore(now: Long, keepDays: Int): Int = mutex.withLock {
        val oldest = oldestKept(now, keepDays)
        files.list().filter { it.startsWith("h-") }.mapNotNull { it.substringAfterLast('-').toLongOrNull() }.filter { it < oldest }.distinct().size
    }

    /** Deletes all history, e.g. when its key is replaced. */
    suspend fun clear() = mutex.withLock {
        files.list().filter { it.startsWith("h-") }.forEach { files.delete(it) }
        lastKept.clear()
    }

    private fun keep(last: HistoryPoint?, p: HistoryPoint): Boolean {
        if (last == null) return true
        if (p.t <= last.t) return false
        if (p.a != last.a || p.p != last.p) return true
        val moved = MotionPolicy.distanceMeters(last.lat, last.lon, p.lat, p.lon)
        val dt = p.t - last.t
        return if (moving(p.a)) moved >= MOVING_STEP_METERS || dt >= MOVING_EVERY_SECONDS
        else moved >= maxOf(STILL_STEP_METERS, 2.0 * (p.acc ?: 0f)) || dt >= STILL_EVERY_SECONDS
    }

    private fun latestStored(key: ByteArray, prefix: String): HistoryPoint? {
        val names = files.list().filter { it.startsWith(prefix) }.sortedBy { it.substringAfterLast('-').toLongOrNull() ?: 0 }
        return names.lastOrNull()?.let { readFile(key, it).maxByOrNull { p -> p.t } }
    }

    private fun readFile(key: ByteArray, name: String): List<HistoryPoint> {
        // Worked out once per file, not once per line: a busy day is thousands of lines (#271).
        val conversation = conversationKey(key)
        return files.read(name).flatMap { line ->
            // A line from an older key, or cut short by a crash mid-write, is skipped.
            runCatching { json.decodeFromString(points, Nip44.decrypt(line, conversation)) }.getOrDefault(emptyList())
        }
    }

    private fun conversationKey(key: ByteArray) = Nip44.conversationKeyFromSecret(key, "qm-history")

    companion object {
        const val MAX_DAYS = 90
        const val DEFAULT_DAYS = 7
        private const val MOVING_STEP_METERS = 15.0
        private const val MOVING_EVERY_SECONDS = 120L
        private const val STILL_STEP_METERS = 50.0
        private const val STILL_EVERY_SECONDS = 15 * 60L

        /** A path point's speed is worked out over at least this long, so whole-second times can't inflate it. */
        private const val MIN_PATH_SPEED_SECONDS = 5L

        fun prefix(pubkey: String) = "h-" + PlatformCrypto.sha256(("qm-history|$pubkey").encodeToByteArray()).copyOf(8).toHex() + "-"
        fun day(t: Long): Long = t.floorDiv(86_400L)
        fun moving(a: Activity) = a == Activity.WALKING || a == Activity.CYCLING || a == Activity.DRIVING

        /** Cycling isn't reported any more; older updates and files that say so count as driving. */
        fun drivingIfCycling(a: Activity) = if (a == Activity.CYCLING) Activity.DRIVING else a
    }
}

/** A stretch of history with one activity: "Driving 8:02–8:25", "Still 8:25–12:10". */
data class HistorySegment(val activity: Activity, val start: Long, val end: Long, val meters: Double, val points: List<HistoryPoint>) {
    /** Sharing was paused for this stretch (#156); it ends when the next update came. */
    val paused: Boolean get() = points.firstOrNull()?.p == true

    /** Fastest speed kept for a drive, in m/s ([HistorySegments.topSpeed]). */
    val topSpeed: Float? get() = if (activity == Activity.DRIVING) HistorySegments.topSpeed(points) else null

    /**
     * Distance over time for a drive, in m/s, counting only real travel ([HistorySegments.travelled]):
     * a GPS jump or a rough network fix used to make it 140 mph next to a 60 mph top speed. Never
     * more than the top speed, and nothing for less than half a minute of driving.
     */
    val averageSpeed: Float? get() {
        if (activity != Activity.DRIVING) return null
        val top = topSpeed
        val (meters, seconds) = HistorySegments.travelled(points, HistorySegments.stepLimit(top))
        if (seconds < 30 || meters <= 0) return null
        val average = (meters / seconds).toFloat()
        return if (top != null) minOf(average, top) else average
    }
}

object HistorySegments {
    /** Moves or stops shorter than this are folded into what came before (GPS blips, traffic lights). */
    private const val MIN_SECONDS = 120L

    /** Faster than this between two points (about 155 mph) is a GPS jump, not travel. The drawn path splits there too. */
    const val MAX_STEP_SPEED = 70f

    /** A point less accurate than this (a rough network fix) is left out of distances and speeds. */
    const val MAX_ACCURACY_METERS = 50f

    /**
     * The fastest believable step: half as fast again as the top speed the phone reported (GPS
     * speeds are steady even when positions jump), at least 15 m/s, and never over [MAX_STEP_SPEED].
     */
    /**
     * The fastest speed in [points], in m/s. The speeds the phone reported with its updates (the
     * points that have an accuracy) are the ones to go by: GPS measures them directly. Speeds
     * worked out from a path's points count only when no update reported one (older files kept
     * them point to point, which whole-second times could nearly double). A speed worked out
     * across a GPS jump never counts.
     */
    fun topSpeed(points: List<HistoryPoint>): Float? {
        val reported = points.filter { it.acc != null }.mapNotNull { it.v }.filter { it <= MAX_STEP_SPEED }
        return (reported.ifEmpty { points.mapNotNull { it.v }.filter { it <= MAX_STEP_SPEED } }).maxOrNull()
    }

    fun stepLimit(top: Float?): Float = if (top == null) MAX_STEP_SPEED else (top * 1.5f).coerceIn(15f, MAX_STEP_SPEED)

    /**
     * Metres and seconds actually travelled through [points]: from one accurate point to the next,
     * leaving out any step faster than [limit] (a jump to a wrong position and back would
     * otherwise count twice, in seconds). Points without an accuracy (a path's recent points) count.
     */
    fun travelled(points: List<HistoryPoint>, limit: Float = MAX_STEP_SPEED): Pair<Double, Long> {
        val good = points.filter { !it.p && (it.acc ?: 0f) <= MAX_ACCURACY_METERS }
        var meters = 0.0
        var seconds = 0L
        for (i in 1 until good.size) {
            val a = good[i - 1]
            val b = good[i]
            val dt = b.t - a.t
            if (dt <= 0) continue
            val d = MotionPolicy.distanceMeters(a.lat, a.lon, b.lat, b.lon)
            if (d / dt > limit) continue
            meters += d
            seconds += dt
        }
        return meters to seconds
    }

    fun build(all: List<HistoryPoint>): List<HistorySegment> {
        if (all.isEmpty()) return emptyList()
        val points = all.map { if (it.a == Activity.CYCLING) it.copy(a = Activity.DRIVING) else it }
        val runs = mutableListOf<MutableList<HistoryPoint>>()
        for (p in points) {
            val run = runs.lastOrNull()
            if (run != null && key(run.first()) == key(p)) run += p else runs += mutableListOf(p)
        }
        // A short stop inside a drive (a red light), or a short move inside a stay (GPS drift), is
        // folded into what surrounds it, so it doesn't split the stretch in three.
        // Shortest first (then fewest points), so a red light goes before the drive around it.
        while (true) {
            val candidates = (1 until runs.size - 1).filter { k ->
                // A pause is never folded away, and never swallows what's around it.
                !runs[k].first().p && !runs[k - 1].first().p &&
                    runs[k + 1].first().t - runs[k].first().t < MIN_SECONDS && key(runs[k - 1].first()) == key(runs[k + 1].first())
            }
            val k = candidates.minWithOrNull(compareBy({ runs[it + 1].first().t - runs[it].first().t }, { runs[it].size })) ?: break
            runs[k - 1] += runs[k] + runs[k + 1]
            runs.removeAt(k + 1)
            runs.removeAt(k)
        }
        return runs.mapIndexed { i, run ->
            // A segment ends where the next begins, so the list has no gaps.
            val end = runs.getOrNull(i + 1)?.first()?.t ?: run.last().t
            val activity = run.groupingBy { it.a }.eachCount().maxByOrNull { it.value }!!.key
            // Only real travel counts towards the distance: not GPS jumps or rough network fixes.
            val top = if (activity == Activity.DRIVING) topSpeed(run) else null
            val meters = travelled(run, stepLimit(top)).first
            HistorySegment(activity, run.first().t, end, if (LocationHistory.moving(activity)) meters else 0.0, run)
        }
    }

    /** Still and unknown count as one "staying put" group; each way of moving is its own; a pause is its own. */
    private fun group(a: Activity) = if (LocationHistory.moving(a)) a else Activity.STILL

    private fun key(p: HistoryPoint): String = if (p.p) "paused" else group(p.a).name
}
