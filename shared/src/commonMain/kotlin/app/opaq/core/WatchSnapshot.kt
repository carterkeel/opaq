package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.AppState
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Precision
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the Apple Watch app is shown (iosApp/OpaqWatch). The iPhone builds this from what it already
 * holds and sends it over the paired watch link; the watch never has keys, never talks to relays and
 * never records a location.
 *
 * It holds no coordinates. Where someone is comes as a place name ("Home"), or how far and which way
 * they are from this phone's last shared position, and only for exact locations. Names are the ones
 * this phone shows. Pure, so it's tested on its own.
 */
object WatchSnapshots {
    const val VERSION = 1

    /** People beyond this many aren't sent: the watch screen is small and its link carries little. */
    const val MAX_PEOPLE = 30

    private val json = Json { encodeDefaults = true }

    @Serializable
    data class Circle(val id: String, val name: String, val paused: Boolean, val pausedUntil: Long = 0)

    /** state: "exact", "approximate", "offline", "paused" or "none". */
    @Serializable
    data class Person(
        val id: String,
        val name: String,
        val color: Int? = null,
        val state: String,
        /** "still", "walking", "driving" or "unknown". */
        val activity: String = "unknown",
        /** Metres per second, only while moving and fresh. */
        val speed: Float? = null,
        val battery: Int? = null,
        /** When the update was sent, unix seconds. */
        val time: Long = 0,
        /** After this time the watch shows the person as offline, even if no new snapshot arrives. */
        val offlineAt: Long = 0,
        /** Metres from this phone's last shared (exact) position, null if either side isn't exact. */
        val meters: Int? = null,
        /** Compass bearing from this phone to them, 0 to 359. */
        val bearing: Int? = null,
        /** The alert area they're inside, if any. */
        val place: String? = null,
    )

    @Serializable
    data class Snapshot(
        val v: Int = VERSION,
        val at: Long,
        val sharing: Boolean,
        val sharingResumeAt: Long = 0,
        val circles: List<Circle>,
        val people: List<Person>,
    )

    fun build(s: AppState, myPubkey: String, now: Long): Snapshot {
        val confirmed = s.circles.filter { it.confirmed }
        val mine = confirmed.mapNotNull { s.locations[it.id]?.get(myPubkey) }
            .filter { it.status != MemberLocation.PAUSED && exact(it) }
            .maxByOrNull { it.time }
        // Each person once, at their newest location from any circle, like the Everyone view.
        val newest = HashMap<String, Pair<String, MemberLocation?>>()
        confirmed.forEach { c ->
            c.members.filter { it.pubkey != myPubkey }.forEach { m ->
                val loc = s.locations[c.id]?.get(m.pubkey)
                val have = newest[m.pubkey]
                if (have == null || (loc != null && (have.second == null || loc.time > have.second!!.time))) newest[m.pubkey] = c.id to loc
            }
        }
        val people = newest.map { (pubkey, entry) ->
            val (circleId, loc) = entry
            val circle = confirmed.first { it.id == circleId }
            val name = s.contacts[pubkey]?.label ?: s.profiles[pubkey]?.name?.ifBlank { null }
                ?: circle.members.firstOrNull { it.pubkey == pubkey }?.name?.ifBlank { null } ?: "Someone"
            person(s, pubkey, name, circleId, loc, mine, now)
        }.sortedWith(compareBy({ it.state == "offline" || it.state == "none" }, { it.name.lowercase() })).take(MAX_PEOPLE)
        return Snapshot(
            at = now,
            sharing = s.sharing,
            sharingResumeAt = s.sharingResumeAt,
            circles = confirmed.map { Circle(it.id, it.name, it.paused, it.pausedUntil) },
            people = people,
        )
    }

    fun encode(snapshot: Snapshot): String = json.encodeToString(snapshot)

    private fun exact(loc: MemberLocation) = loc.precision == null || loc.precision == Precision.EXACT

    private fun person(s: AppState, pubkey: String, name: String, circleId: String, loc: MemberLocation?, mine: MemberLocation?, now: Long): Person {
        val color = s.profiles[pubkey]?.color
        if (loc == null) return Person(pubkey, name, color, state = "none")
        val offlineAt = loc.time + Engine.OFFLINE_AFTER_SECONDS
        val state = when {
            loc.status == MemberLocation.PAUSED -> "paused"
            now > offlineAt -> "offline"
            !exact(loc) -> "approximate"
            else -> "exact"
        }
        val fresh = state == "exact" || state == "approximate"
        val moving = fresh && now - loc.time <= 2 * MotionPolicy.MOVING_INTERVAL + 30
        val activity = when {
            !fresh -> "unknown"
            loc.activity == Activity.STILL -> "still"
            loc.activity == Activity.WALKING -> "walking"
            loc.activity == Activity.DRIVING || loc.activity == Activity.CYCLING -> "driving"
            else -> "unknown"
        }
        val shown = state == "exact"
        return Person(
            id = pubkey,
            name = name,
            color = color,
            state = state,
            activity = if (activity != "still" && activity != "unknown" && !moving) "unknown" else activity,
            speed = if (moving && activity != "still") loc.speed else null,
            battery = if (fresh) loc.battery else null,
            time = loc.time,
            offlineAt = offlineAt,
            meters = if (shown && mine != null) MotionPolicy.distanceMeters(mine.lat, mine.lon, loc.lat, loc.lon).toInt() else null,
            bearing = if (shown && mine != null) bearing(mine.lat, mine.lon, loc.lat, loc.lon) else null,
            place = if (shown) s.places.firstOrNull { p ->
                p.enabled && (p.circleId == null || p.circleId == circleId) && PlaceAlerts.isInside(p, loc)
            }?.name else null,
        )
    }

    /** Initial compass bearing from the first point to the second, whole degrees 0..359. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val r = kotlin.math.PI / 180
        val dLon = (lon2 - lon1) * r
        val y = sin(dLon) * cos(lat2 * r)
        val x = cos(lat1 * r) * sin(lat2 * r) - sin(lat1 * r) * cos(lat2 * r) * cos(dLon)
        return (((atan2(y, x) / r) + 360.0) % 360.0).toInt() % 360
    }
}
