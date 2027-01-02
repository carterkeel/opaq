package app.opaq.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Whether the sun is up where someone is, for drawing the map dark after sunset (Settings →
 * Appearance → Map → Automatic). Worked out on the phone from a place and the time with NOAA's
 * solar position equations (the ones behind its sunrise/sunset calculator, good to about a minute
 * between 1800 and 2100). No weather or sunset service is asked: nothing is sent anywhere.
 *
 * The sun counts as set when its centre is 0.833° below the horizon, the standard sunset (its
 * radius plus the air bending its light). Polar day and night need no special case: the sun just
 * never crosses that line.
 */
object Daylight {
    /** The sun's centre this far below the horizon is sunrise or sunset. */
    const val SUNSET_ELEVATION = -0.833

    /** True between sunset and sunrise at [lat], [lon] at [epochSeconds]. */
    fun isDark(lat: Double, lon: Double, epochSeconds: Long): Boolean =
        sunElevation(lat, lon, epochSeconds) < SUNSET_ELEVATION

    /**
     * Without a location: dark from 6 pm to 6 am by the sun at the middle of the phone's time zone
     * ([utcOffsetSeconds] east of UTC), as on the equator. Wrong by an hour or two at worst, the
     * same way in either hemisphere.
     */
    fun isDarkByTimeZone(utcOffsetSeconds: Int, epochSeconds: Long): Boolean =
        isDark(0.0, (utcOffsetSeconds / 3600.0 * 15.0).coerceIn(-180.0, 180.0), epochSeconds)

    /**
     * The next moment after [epochSeconds] (within two days) that [isDark] changes at [lat], [lon],
     * to within a minute, or null if it doesn't (polar day or night).
     */
    fun nextChange(lat: Double, lon: Double, epochSeconds: Long): Long? {
        val now = isDark(lat, lon, epochSeconds)
        var lo = epochSeconds
        var t = epochSeconds
        while (t < epochSeconds + 2 * DAY) {
            t += STEP
            if (isDark(lat, lon, t) != now) {
                var hi = t
                while (hi - lo > 30) {
                    val mid = (lo + hi) / 2
                    if (isDark(lat, lon, mid) == now) lo = mid else hi = mid
                }
                return hi
            }
            lo = t
        }
        return null
    }

    /** The sun's elevation above the horizon in degrees, not counting the air's bending. */
    fun sunElevation(lat: Double, lon: Double, epochSeconds: Long): Double {
        val jd = epochSeconds / 86_400.0 + 2_440_587.5
        val t = (jd - 2_451_545.0) / 36_525.0

        val l0 = norm(280.46646 + t * (36_000.76983 + t * 0.0003032))
        val m = 357.52911 + t * (35_999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val c = sin(rad(m)) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(rad(2 * m)) * (0.019993 - 0.000101 * t) +
            sin(rad(3 * m)) * 0.000289
        val omega = 125.04 - 1934.136 * t
        val lambda = l0 + c - 0.00569 - 0.00478 * sin(rad(omega))
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = eps0 + 0.00256 * cos(rad(omega))
        val decl = asin(sin(rad(eps)) * sin(rad(lambda)))

        // Equation of time, in minutes.
        val y = tan(rad(eps / 2)).let { it * it }
        val eqTime = 4 * deg(
            y * sin(2 * rad(l0)) - 2 * e * sin(rad(m)) + 4 * e * y * sin(rad(m)) * cos(2 * rad(l0)) -
                0.5 * y * y * sin(4 * rad(l0)) - 1.25 * e * e * sin(2 * rad(m)),
        )
        val minutesUtc = ((epochSeconds % DAY + DAY) % DAY) / 60.0
        val trueSolar = ((minutesUtc + eqTime + 4 * lon) % 1440.0 + 1440.0) % 1440.0
        val hourAngle = trueSolar / 4 - 180
        val phi = rad(lat.coerceIn(-90.0, 90.0))
        val cosZenith = (sin(phi) * sin(decl) + cos(phi) * cos(decl) * cos(rad(hourAngle))).coerceIn(-1.0, 1.0)
        return 90.0 - deg(kotlin.math.acos(cosZenith))
    }

    private const val DAY = 86_400L
    private const val STEP = 600L

    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI
    private fun norm(d: Double) = d - 360.0 * floor(d / 360.0)
}
