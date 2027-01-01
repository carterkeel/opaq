package app.opaq.core.model

import kotlinx.serialization.Serializable

val DEFAULT_RELAYS = listOf(
    "wss://nos.lol",
    "wss://relay.primal.net",
    "wss://relay.snort.social",
    "wss://relay.coinos.io",
)

/** One change to [DEFAULT_RELAYS] after release. */
class RelayDefaultsChange(val add: List<String> = emptyList(), val remove: List<String> = emptyList())

/**
 * Changes to [DEFAULT_RELAYS] after release, oldest first. Saved states get each one once
 * ([AppState.relayDefaultsVersion] counts how many they've had), so a relay someone removes stays removed
 * and one they add stays added. Keep at least one relay from the old defaults in the new ones, so phones
 * that haven't updated still share a relay with those that have.
 * Read sealed DMs (joins, rosters) need a relay that serves them without NIP-42 sign-in, which Opaq doesn't do.
 */
val RELAY_DEFAULTS_CHANGES = listOf(
    RelayDefaultsChange(add = listOf("wss://offchain.pub")),
    // #165: damus refuses connections (503), wants sign-in for sealed DMs and rate-limits while driving;
    // offchain.pub refuses updates (web of trust); nostr.mom had no answer from some networks. Each
    // failing relay costs battery in retries. The three added accept and serve both kinds without sign-in.
    RelayDefaultsChange(
        add = listOf("wss://relay.snort.social", "wss://relay.coinos.io", "wss://nostr.bitcoiner.social"),
        remove = listOf("wss://relay.damus.io", "wss://offchain.pub", "wss://nostr.mom"),
    ),
    // nostr.bitcoiner.social refuses a burst of updates from keys it doesn't know ("not in our web of trust"),
    // and every Opaq publisher key is new to it. relay.angor.io takes bursts and serves sealed DMs without sign-in.
    RelayDefaultsChange(add = listOf("wss://relay.angor.io"), remove = listOf("wss://nostr.bitcoiner.social")),
    // relay.angor.io dropped the connection about 10 times an hour on an iPhone (177 times in 18 hours, often
    // -1011 bad responses, against 32 to 63 for the others), and each reconnect costs battery.
    RelayDefaultsChange(add = listOf("wss://relay.nos.social"), remove = listOf("wss://relay.angor.io")),
    // relay.nos.social connected and served subscriptions but refused every update with a lasting refusal
    // (an iPhone log, Dec 9 to 14: 40 times, held off 30 min each), so it carried nothing Opaq sent.
    RelayDefaultsChange(remove = listOf("wss://relay.nos.social")),
)

/** [this] with any changes to the default relays made since it was saved. */
fun AppState.withNewDefaultRelays(): AppState {
    if (relayDefaultsVersion >= RELAY_DEFAULTS_CHANGES.size) return this
    var list = relays
    RELAY_DEFAULTS_CHANGES.drop(relayDefaultsVersion).forEach { c ->
        val kept = list.filter { it !in c.remove }
        // Never leave nothing: someone who only kept removed relays keeps them.
        list = (kept + c.add.filter { it !in kept }).ifEmpty { list }
    }
    return copy(relays = list, relayDefaultsVersion = RELAY_DEFAULTS_CHANGES.size)
}

/** Values of [AppState.themeMode]. */
const val THEME_SYSTEM = "system"
const val THEME_LIGHT = "light"
const val THEME_DARK = "dark"
/** Dark, with a pure black background instead of Ink (OLED screens, night). */
const val THEME_MIDNIGHT = "midnight"

/** Values of [AppState.mapMode]: dark after sunset and light after sunrise (the default), or always light or dark. */
const val MAP_AUTO = "auto"
const val MAP_LIGHT = "light"
const val MAP_DARK = "dark"

/** Everything the app persists. Stored encrypted on the device. */
@Serializable
data class AppState(
    val identitySecretHex: String,
    /**
     * This phone's ML-KEM-768 private key, as its 64-byte seed (hex). Null where ML-KEM isn't
     * available (iOS before 26) and until the engine first starts; made then, and kept in backups.
     */
    val kemSeedHex: String? = null,
    /**
     * Other people's ML-KEM-768 public keys (base64url) by identity public key, from their signed
     * profiles and join requests. Sealed DMs to anyone listed here use the hybrid seal.
     */
    val kemKeys: Map<String, String> = emptyMap(),
    val myName: String = "",
    val relays: List<String> = DEFAULT_RELAYS,
    /** How many of [RELAY_DEFAULTS_CHANGES] this state has already been given. */
    val relayDefaultsVersion: Int = 0,
    val sharing: Boolean = true,
    /** When a timed "pause all sharing" ends (unix seconds), turning [sharing] back on; 0 = no timer. */
    val sharingResumeAt: Long = 0,
    /** Include battery level in location updates. On for new installs; saved states keep their choice. */
    val shareBattery: Boolean = true,
    /** Avatar color index for the default initial avatar; null means derived from the public key. */
    val myColor: Int? = null,
    /** Profile photo as a small JPEG, base64. Shared only with circle members, encrypted. */
    val myPhoto: String? = null,
    /** When the profile (name, color, photo) last changed or was last published, unix seconds. */
    val profileChangedAt: Long = 0,
    val profilePublishedAt: Long = 0,
    /**
     * When housekeeping last ran on this phone, unix seconds. A longer gap means this phone was off,
     * and the admin doesn't count that time against members' silence ([Circle.lastHeard]).
     */
    val awakeAt: Long = 0,
    /** Profiles other members published to their circles. */
    val profiles: Map<String, MemberProfile> = emptyMap(),
    /** Show other people's profile photos; off shows everyone's initial avatar instead. */
    val showPhotos: Boolean = true,
    /** The old "Dark map" switch, from before [mapMode]. Only read to carry its choice over: on becomes [MAP_DARK]. */
    val darkMap: Boolean = false,
    /**
     * The map's colours: [MAP_AUTO] (dark between sunset and sunrise where you are, worked out on
     * this phone), [MAP_LIGHT] or [MAP_DARK]. Null until chosen: see [mapModeOrDefault]. A string,
     * so a value from a newer version can't make saved state unreadable; anything unknown is [MAP_AUTO].
     */
    val mapMode: String? = null,
    /** The app's colours: [THEME_SYSTEM] (follow the phone), [THEME_LIGHT], [THEME_DARK] or [THEME_MIDNIGHT]. A string, so
     *  a value from a newer version can't make saved state unreadable; anything unknown follows the phone. */
    val themeMode: String = THEME_SYSTEM,
    /** Landscape only: the people panel at the side of the map is slid away. */
    val peoplePanelHidden: Boolean = false,
    /** The circle shown when the app opens. */
    val lastCircleId: String? = null,
    /** First-run setup finished (or skipped). */
    val setupDone: Boolean = false,
    val circles: List<Circle> = emptyList(),
    val contacts: Map<String, Contact> = emptyMap(),
    val invites: List<Invite> = emptyList(),
    val joinRequests: List<JoinRequest> = emptyList(),
    val pendingJoins: List<PendingJoin> = emptyList(),
    /** Joins the inviter turned away (link used up, expired, cancelled or denied), until dismissed. */
    val joinRefusals: List<JoinRefusal> = emptyList(),
    /** circleId -> member pubkey -> latest location */
    val locations: Map<String, Map<String, MemberLocation>> = emptyMap(),
    val seenEventIds: List<String> = emptyList(),
    /** Optional PIN that guards sensitive actions (never opening the app or seeing locations). */
    val pin: PinLock? = null,
    /** Security-relevant things that happened on this phone (backups made, PIN changes...). */
    val securityLog: List<SecurityEvent> = emptyList(),
    /** Hide the app's screen in recent apps and screenshots (Android). */
    val hideInRecents: Boolean = false,
    /** Connect to relays through Tor (Orbot's SOCKS proxy on this phone). Never falls back to direct. */
    val useTor: Boolean = false,
    /** When the user last confirmed they want to keep sharing (monthly reminder). 0 = not yet set. */
    val consentAt: Long = 0,
    /** The sequence number of our last location update (v2 replay protection). */
    val lastSeq: Long = 0,
    /** Newest sequence number accepted from each member, keyed "circleId|pubkey". */
    val memberSeqs: Map<String, Long> = emptyMap(),
    /** How many days of location history this phone keeps (0 = none). See LocationHistory. */
    val historyDays: Int = 7,
    /** Key for the history files. Never in backups: a restored phone starts its history afresh. */
    val historyKeyHex: String? = null,
    /** Keep a diagnostic log on this phone (#154). Events only; never sent unless exported. */
    val keepDiagnostics: Boolean = true,
    /**
     * iPhone only (#170): sleep while still, for battery. Off by default, because a sleeping phone
     * records others' locations only about once an hour until it wakes.
     */
    val sleepWhileStill: Boolean = false,
    /** Alert areas drawn on this phone's map (#151). Never sent anywhere; included in backups. */
    val places: List<Place> = emptyList(),
    /** Who's inside each place right now, by place id, so a restart doesn't announce them again. */
    val placeInside: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class Member(val pubkey: String, val name: String)

/** What a member chose to show the circle: their name, avatar color and optional photo. */
@Serializable
data class MemberProfile(
    val name: String,
    val color: Int? = null,
    /** Small JPEG, base64. */
    val photo: String? = null,
    val updated: Long,
)

/** Everyone in a circle can invite people, unless their phone knows the circle's key was replaced. */
fun Circle.canInvite(pubkey: String): Boolean = !stale && members.any { it.pubkey == pubkey }

@Serializable
data class Circle(
    val id: String,
    val name: String,
    val keyHex: String,
    val epoch: Int,
    val adminPubkey: String,
    val members: List<Member>,
    /** Previous key, accepted for a short overlap after a rotation. */
    val previousKeyHex: String? = null,
    val previousEpoch: Int? = null,
    val previousValidUntil: Long? = null,
    /** Circle protocol version: 1 (one static key per epoch) or 2 (see CircleCrypto). */
    val version: Int = 1,
    /** Timestamp of the newest admin roster accepted for this epoch; older ones are replays. */
    val adminRosterTs: Long = 0,
    /**
     * After an identity reset, the old identity's secret, kept only to sign the hand-over (roster
     * resends and closed notices) for members who missed it, until they confirm or [handoverUntil].
     */
    val handoverSecretHex: String? = null,
    val handoverUntil: Long = 0,
    /** v2: UTC day that [keyHex] belongs to. Keys for earlier days are deleted. */
    val keyDay: Long = 0,
    val previousKeyDay: Long? = null,
    /** v2: this epoch's control key. */
    val ctlKeyHex: String? = null,
    /** v2: control keys of recent epochs, kept a while so stragglers can still be reached. */
    val oldControls: List<OldControl> = emptyList(),
    /** v2 admin: when a fresh key was last made (removal, weekly rotation, or creation). */
    val rotatedAt: Long = 0,
    /**
     * Admin: this epoch's key may have reached someone without the post-quantum (hybrid) seal: a
     * member had no known ML-KEM key when a roster went out, or someone joined whose key we didn't
     * know. Once everyone's key is known, the admin rotates, so the next epoch is quantum-safe.
     * True for circles from before ML-KEM.
     */
    val classicalKeyOut: Boolean = true,
    /** v2 admin: when the last heartbeat for this epoch was published. */
    val heartbeatPublishedAt: Long = 0,
    /** v2 member: time of the newest valid admin heartbeat (or roster) for the current epoch. */
    val heartbeatAt: Long = 0,
    /** v2 member: the admin said this epoch is over, or a newer one exists. Publishing stops. */
    val stale: Boolean = false,
    val rosterRequestedAt: Long = 0,
    /** v2, whoever sent the newest roster: members who haven't confirmed it yet. */
    val pendingAcks: List<PendingAck> = emptyList(),
    /** Who joined and left, and when; newest last. Kept on this phone only. */
    val history: List<MembershipEvent> = emptyList(),
    /** How precisely this phone shares its location with this circle. */
    val precision: Precision = Precision.EXACT,
    /** Send the last few points (the path) with each update. */
    val shareTrail: Boolean = true,
    /**
     * A circle we just joined starts unconfirmed: nothing is shared with it until the user has
     * seen who is in it and tapped Start sharing.
     */
    val confirmed: Boolean = true,
    /** This phone has paused sharing its location with this circle. Everyone in it still shows on the map. */
    val paused: Boolean = false,
    /** When a timed pause ends (unix seconds); 0 = until resumed by hand. */
    val pausedUntil: Long = 0,
    /**
     * When this phone last heard from each member (pubkey to unix seconds): a location update, a
     * profile or a roster reply, by the time it was sent, never later than this phone's clock. The
     * admin removes anyone silent for [app.opaq.core.Engine.OFFLINE_REMOVE_AFTER_SECONDS]. Kept on
     * every phone, so a new admin starts with what it already knew.
     */
    val lastHeard: Map<String, Long> = emptyMap(),
)

@Serializable
enum class Precision { EXACT, NEIGHBORHOOD, CITY }

@Serializable
enum class MembershipChange { CREATED, JOINED, LEFT, NEW_ADMIN }

@Serializable
data class MembershipEvent(
    val change: MembershipChange,
    val pubkey: String,
    val name: String,
    /** Who approved the join, or removed them, when known. */
    val by: String? = null,
    val at: Long,
)

/** A PIN, stored only as a slow salted hash, with attempt limiting. */
@Serializable
data class PinLock(
    val hashHex: String,
    val saltHex: String,
    val iterations: Int,
    val failedAttempts: Int = 0,
    /** Wall-clock end of the lockout, for display only. */
    val lockedUntil: Long = 0,
    /**
     * The lockout as measured by the phone's monotonic clock (seconds since boot), which changing
     * the date and time can't move. A reboot restarts the wait.
     */
    val lockStartElapsed: Long = 0,
    val lockUntilElapsed: Long = 0,
    /**
     * Face ID, Touch ID or a fingerprint can stand in for typing the PIN. Only possible with a PIN
     * set (removing the PIN turns it off), and the PIN always works too.
     */
    val biometrics: Boolean = false,
)

@Serializable
enum class SecurityEventType { BACKUP_EXPORTED, BACKUP_RESTORED, PIN_SET, PIN_CHANGED, PIN_REMOVED, PIN_LOCKED, IDENTITY_RESET, BIOMETRICS_ON, BIOMETRICS_OFF }

@Serializable
data class SecurityEvent(val type: SecurityEventType, val at: Long, val device: String? = null)

/** A replaced epoch's control key, kept until [until] to answer and close out stragglers. */
@Serializable
data class OldControl(val epoch: Int, val ctlKeyHex: String, val until: Long, val closedPublishedDay: Long = -1)

/** A roster we sent that the member hasn't acknowledged yet. */
@Serializable
data class PendingAck(
    val pubkey: String,
    val epoch: Int,
    val firstSentAt: Long,
    val lastSentAt: Long,
    val attempts: Int,
    /** Inboxes beyond the circle's own, e.g. a joiner's invite inbox. */
    val extraInboxes: List<String> = emptyList(),
)

/** Local-only knowledge about another person. */
@Serializable
data class Contact(
    val label: String? = null,
    val verified: Boolean = false,
)

/** An invite link this device created (we are the circle admin). */
@Serializable
data class Invite(
    val secret: String,
    val circleId: String,
    val expiresAt: Long,
    /** No uses left: [maxUses] people have asked to join with it. */
    val used: Boolean = false,
    /** 2: signed link, join request arrives on the invite's own inbox. */
    val v: Int = 1,
    /** How many people can use the link: 1, or up to [MAX_USES] for a link meant for several. */
    val maxUses: Int = 1,
    /** Everyone who has asked to join with it, in order. */
    val usedBy: List<String> = emptyList(),
    /** Cancelled early by whoever made it. */
    val cancelled: Boolean = false,
    /**
     * The published details behind this invite's short link (#195), as event JSON, resent until a
     * relay has them. Null when the invite only has a long link (no default relay in use).
     */
    val details: String? = null,
    /** A relay has the [details]: the short link works. */
    val detailsOnRelay: Boolean = false,
) {
    companion object {
        const val MAX_USES = 10
    }
}

/** Someone opened our invite link and is waiting for approval. */
@Serializable
data class JoinRequest(
    val id: String,
    val circleId: String,
    val pubkey: String,
    val name: String,
    val receivedAt: Long,
    /** v2: the invite secret, so the approval can reach the joiner's invite inbox. */
    val secret: String? = null,
    /** The joiner's ML-KEM-768 public key (base64url), from their signed request. */
    val kem: String? = null,
)

/** Our join request was turned away. [reason] is a [app.opaq.core.protocol.JoinRefusedBody] reason. */
@Serializable
data class JoinRefusal(
    val circleId: String,
    val circleName: String,
    val inviterName: String,
    val reason: String,
    val at: Long,
) {
    /** What to tell the person who wanted to join. */
    val message: String
        get() = when (reason) {
            "used" -> "This invite was already used. Ask for a new one."
            "expired" -> "This invite has expired."
            "cancelled" -> "This invite was cancelled. Ask for a new one."
            "denied" -> "${inviterName.ifBlank { "The inviter" }} didn't let you in."
            else -> "${inviterName.ifBlank { "The inviter" }} couldn't let you in."
        }
}

/** We opened someone's invite link and are waiting for them to approve. */
@Serializable
data class PendingJoin(
    val circleId: String,
    val circleName: String,
    val inviterPubkey: String,
    val inviterName: String,
    val sentAt: Long,
    /** v2: the invite inbox we listen on until we're let in. Null for a v1 invite (our public key). */
    val inbox: String? = null,
    /** Relays the invite asked for, used only until the join completes (unless the user kept them). */
    val relays: List<String> = emptyList(),
)

@Serializable
data class Point(val lat: Double, val lon: Double, val t: Long)

/**
 * An alert area (#151): a circle on the map that tells this phone when people arrive or leave.
 * Only its maker sees it; it's worked out on this phone from updates it already receives.
 */
@Serializable
data class Place(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    /** Metres. */
    val radius: Double = 150.0,
    /** The circle whose members it watches, or null for every circle. */
    val circleId: String? = null,
    val onArrive: Boolean = true,
    val onLeave: Boolean = false,
    val enabled: Boolean = true,
)

@Serializable
data class MemberLocation(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    val speed: Float? = null,
    val heading: Float? = null,
    val activity: Activity = Activity.UNKNOWN,
    val battery: Int? = null,
    val time: Long,
    val points: List<Point> = emptyList(),
    val status: String? = null,
    /** Set when the sender shares an approximate location; null means exact. */
    val precision: Precision? = null,
    /**
     * Set by a phone that has stopped sending updates while it stays still (iOS, #170): when it came
     * to rest. Viewers show "here for 3 h" instead of treating the silence as the phone going offline
     * after 45 minutes. A dead phone looks the same, so it shows offline after
     * [Engine.RESTING_OFFLINE_AFTER_SECONDS] at the latest. Null on every other update.
     */
    val restingSince: Long? = null,
) {
    companion object {
        /**
         * [status] of the last update someone sends before pausing, so the circle shows "Sharing paused"
         * instead of them slowly going offline. Older versions show it as "Offline (paused)".
         */
        const val PAUSED = "paused"

        /** [status] while the sender's battery is at 5% or less. Receivers drop any other status (#209). */
        const val LOW_BATTERY = "low battery"
    }
}

@Serializable
enum class Activity { STILL, WALKING, CYCLING, DRIVING, UNKNOWN }

/**
 * Turns an exact fix into what a circle should see. Approximate modes snap to the centre of a fixed
 * grid cell (about 2 km for a neighbourhood, 20 km for a city) instead of adding random noise,
 * which repeated updates would average away: every update from inside one cell is identical. Speed,
 * heading and the recent path are left out, since they would narrow the position down again.
 */
object LocationPrecision {
    private const val NEIGHBORHOOD_DEGREES = 0.02
    private const val CITY_DEGREES = 0.2
    private const val METERS_PER_DEGREE = 111_320.0

    fun apply(loc: MemberLocation, precision: Precision, trail: Boolean = true): MemberLocation {
        val base = if (trail) loc else loc.copy(points = emptyList())
        val step = when (precision) {
            Precision.EXACT -> return base
            Precision.NEIGHBORHOOD -> NEIGHBORHOOD_DEGREES
            Precision.CITY -> CITY_DEGREES
        }
        val latCell = kotlin.math.floor(loc.lat / step)
        val lat = ((latCell + 0.5) * step).coerceIn(-89.999, 89.999)
        // Cells stay roughly square: longitude steps widen towards the poles.
        val lonStep = step / kotlin.math.cos(lat * kotlin.math.PI / 180).coerceAtLeast(0.05)
        val lon = ((kotlin.math.floor((loc.lon + 180) / lonStep) + 0.5) * lonStep - 180).coerceIn(-180.0, 180.0)
        return MemberLocation(
            lat = lat,
            lon = lon,
            accuracy = (step * METERS_PER_DEGREE * 0.71).toFloat(),
            activity = loc.activity,
            battery = loc.battery,
            time = loc.time,
            status = loc.status,
            precision = precision,
        )
    }
}

/** A location fix from the platform. */
data class LocationSample(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    val speed: Float?,
    val heading: Float?,
    val time: Long,
)

/** The map setting in effect: the one chosen, else dark for whoever had the old "Dark map" switch on, else automatic. */
val AppState.mapModeOrDefault: String
    get() = when (val chosen = mapMode ?: if (darkMap) MAP_DARK else MAP_AUTO) {
        MAP_LIGHT, MAP_DARK -> chosen
        else -> MAP_AUTO
    }

/**
 * The circles this phone's location goes to: confirmed ("Start sharing") and not paused, and none at
 * all while sharing with everyone is paused.
 */
fun AppState.sharingCircles(): List<Circle> = if (sharing) circles.filter { it.confirmed && !it.paused } else emptyList()

/** How many other people see this phone's location, each counted once. [me] is this phone's public key. */
fun AppState.sharingWithCount(me: String): Int =
    sharingCircles().flatMap { c -> c.members.map { it.pubkey } }.toSet().count { it != me }

/** What the sharing button on the map says, and what a tap on it does. Only [ON] is blue. */
enum class SharingButton {
    /** Sharing. A tap pauses everything. */
    ON,

    /** Everything is paused. A tap starts it again. */
    PAUSED,

    /** Every circle was paused one by one. A tap resumes them all. */
    CIRCLES_PAUSED,

    /** The circle on the map is paused, others aren't. A tap resumes it. */
    THIS_CIRCLE_PAUSED,

    /** The circle on the map was just joined and nothing is shared with it until "Start sharing". */
    NOT_STARTED,

    /** Sharing is on, but Opaq may not use location. A tap asks for it. */
    NO_LOCATION,

    /** Sharing is on, but the phone is stopping it (Android: the sharing notification is off). A tap fixes that. */
    BLOCKED,
}

/** The sharing button while [shown] is on the map (null for Everyone). */
fun AppState.sharingButton(shown: Circle?, hasLocation: Boolean, blocked: Boolean): SharingButton {
    val started = circles.filter { it.confirmed }
    return when {
        !sharing -> SharingButton.PAUSED
        started.isNotEmpty() && started.all { it.paused } -> SharingButton.CIRCLES_PAUSED
        !hasLocation -> SharingButton.NO_LOCATION
        blocked -> SharingButton.BLOCKED
        shown != null && !shown.confirmed -> SharingButton.NOT_STARTED
        shown != null && shown.paused -> SharingButton.THIS_CIRCLE_PAUSED
        else -> SharingButton.ON
    }
}
