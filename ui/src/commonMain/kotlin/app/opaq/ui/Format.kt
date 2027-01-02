package app.opaq.ui

import app.opaq.core.Engine
import app.opaq.core.MotionPolicy
import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Precision
import kotlin.math.round

object Format {
    private val usesMiles = regionUsesMiles()

    fun ago(seconds: Long): String = when {
        seconds < 60 -> "just now"
        seconds < 3600 -> "${seconds / 60} min ago"
        seconds < 86_400 -> "${seconds / 3600} h ago"
        else -> "${seconds / 86_400} d ago"
    }

    fun isOffline(loc: MemberLocation?, now: Long): Boolean =
        loc == null || now - loc.time > if (loc.restingSince != null) Engine.RESTING_OFFLINE_AFTER_SECONDS else Engine.OFFLINE_AFTER_SECONDS

    /**
     * What the ring round someone's picture says: exact, approximate (neighbourhood or city), or
     * offline (also paused, or no location yet).
     */
    fun ring(loc: MemberLocation?, now: Long, paused: Boolean = false): Ring = when {
        paused || loc == null || loc.status == MemberLocation.PAUSED || isOffline(loc, now) -> Ring.OFFLINE
        loc.precision == Precision.NEIGHBORHOOD || loc.precision == Precision.CITY -> Ring.APPROXIMATE
        else -> Ring.EXACT
    }

    enum class Ring { EXACT, APPROXIMATE, OFFLINE }

    /** The battery to show beside someone's status, if they share it and are online. */
    fun battery(loc: MemberLocation?, now: Long): Int? =
        loc?.battery?.takeIf { loc.status != MemberLocation.PAUSED && !isOffline(loc, now) }

    fun speed(mps: Float): String =
        if (usesMiles) "${(mps * 2.23694f).toInt()} mph" else "${(mps * 3.6f).toInt()} km/h"

    /** "3.2 mi" or "5.1 km" (one decimal under 10, whole numbers above). */
    fun distance(meters: Double): String {
        val v = if (usesMiles) meters / 1609.344 else meters / 1000
        val unit = if (usesMiles) "mi" else "km"
        val text = if (v < 10) "${round(v * 10) / 10}" else "${round(v).toLong()}"
        return "$text $unit"
    }

    /** The size of an alert area (#151): "100 ft", "0.5 mi", "30 m" or "1.2 km". */
    fun radius(meters: Double): String = when {
        usesMiles && meters < 400 -> "${(round(meters * 3.28084 / 10) * 10).toLong()} ft"
        usesMiles -> "${round(meters / 1609.344 * 10) / 10} mi"
        meters < 1000 -> "${(round(meters / 5) * 5).toLong()} m"
        else -> "${round(meters / 100) / 10} km"
    }

    /** How far off a shared position can be for what a circle is set to see: "about 30 ft", "about 1 mi". */
    fun precisionSize(p: Precision): String = "about " + when (p) {
        Precision.EXACT -> if (usesMiles) "30 ft" else "10 m"
        Precision.NEIGHBORHOOD -> if (usesMiles) "1 mi" else "2 km"
        Precision.CITY -> if (usesMiles) "10 mi" else "20 km"
    }

    /** "25 min", "3 h 10 min". */
    fun duration(seconds: Long): String {
        val m = (seconds + 30) / 60
        return when {
            m < 1 -> "under a minute"
            m < 60 -> "$m min"
            m % 60 == 0L -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }

    /** How long history is kept, for Settings and the history screen. */
    fun historyDays(days: Int): String = when (days) {
        0 -> "Off"
        1 -> "1 day"
        7 -> "1 week"
        30 -> "1 month"
        90 -> "3 months"
        else -> "$days days"
    }

    fun activity(a: Activity): String = when (a) {
        Activity.STILL -> "Still"
        Activity.WALKING -> "Walking"
        // Older versions reported cycling; it's shown as driving now.
        Activity.CYCLING -> "Driving"
        Activity.DRIVING -> "Driving"
        Activity.UNKNOWN -> "Moving"
    }

    private fun isMovingActivity(a: Activity) = a == Activity.WALKING || a == Activity.CYCLING || a == Activity.DRIVING

    /**
     * "Driving · 42 mph · just now", "Still · 3 min ago", or "Offline · last seen 2 h ago". The battery
     * is drawn beside it as a [BatteryBadge] ([battery]); [showBattery] puts it in the text instead.
     *
     * A moving update older than about two send intervals is shown as "Was driving" without a
     * speed, since the person may well have stopped since.
     */
    fun status(loc: MemberLocation?, now: Long, showBattery: Boolean = false): String {
        if (loc == null) return "No location yet"
        val age = (now - loc.time).coerceAtLeast(0)
        if (loc.status == MemberLocation.PAUSED) return "Sharing paused · ${ago(age)}"
        if (isOffline(loc, now)) {
            val why = loc.status?.let { " ($it)" } ?: ""
            return "Offline$why · last seen ${ago(age)}"
        }
        val stale = isMovingActivity(loc.activity) && age > 2 * MotionPolicy.MOVING_INTERVAL + 30
        val parts = mutableListOf<String>()
        if (stale) {
            parts += "Was ${activity(loc.activity).lowercase()}"
        } else {
            // UNKNOWN means the sender's phone hadn't worked out a speed yet (often its first fix),
            // so say nothing rather than guess "Moving".
            if (loc.activity != Activity.UNKNOWN) parts += activity(loc.activity)
            val s = loc.speed
            // A drive held through a stop at lights (#155) says so rather than "0 mph".
            if (s != null && (loc.activity == Activity.DRIVING || loc.activity == Activity.CYCLING)) parts += if (s < 1f) "stopped" else speed(s)
        }
        // An iPhone that has gone to sleep while still sends nothing more until it moves (#170).
        val resting = loc.restingSince?.takeIf { !stale && loc.activity == Activity.STILL }
        if (resting != null) parts += "here for ${duration((now - resting).coerceAtLeast(0))}"
        if (showBattery) loc.battery?.let { parts += "$it%" }
        // Shared roughly (#157): say so, with how far off it could be.
        approximate(loc)?.let { parts += it }
        if (resting == null) parts += ago(age)
        return parts.joinToString(" · ")
    }

    /**
     * "Approximate" when [loc] was shared as a neighbourhood or city only, so nobody
     * takes the dot for where the person really is (#157). Null for an exact location.
     */
    fun approximate(loc: MemberLocation): String? = when (loc.precision) {
        Precision.NEIGHBORHOOD, Precision.CITY -> "Approximate"
        else -> null
    }

    fun initial(name: String): String = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
}
