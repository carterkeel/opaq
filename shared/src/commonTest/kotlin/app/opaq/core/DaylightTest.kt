package app.opaq.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The dark map after sunset: sunrise and sunset worked out on the phone, checked against NOAA's published times. */
class DaylightTest {
    private val minute = 60L

    private fun assertChangesAt(lat: Double, lon: Double, expected: Long, toDark: Boolean) {
        // Two minutes either side: published times are rounded to the minute.
        assertEquals(!toDark, Daylight.isDark(lat, lon, expected - 2 * minute), "before")
        assertEquals(toDark, Daylight.isDark(lat, lon, expected + 2 * minute), "after")
        val next = assertNotNull(Daylight.nextChange(lat, lon, expected - 3 * 60 * minute))
        assertTrue(abs(next - expected) <= 2 * minute, "next change ${next - expected} s off")
    }

    @Test
    fun newYorkMidsummerSunset() {
        // 8:31 pm EDT on 21 June 2026 is 00:31 UTC on the 22nd.
        assertChangesAt(40.7128, -74.006, 1_782_088_260L, toDark = true)
    }

    @Test
    fun londonMidwinter() {
        // 8:04 am and 3:53 pm GMT on 21 December 2026.
        assertChangesAt(51.5074, -0.1278, 1_797_840_240L, toDark = false)
        assertChangesAt(51.5074, -0.1278, 1_797_868_380L, toDark = true)
    }

    @Test
    fun southernHemisphere() {
        // Sydney, 7:57 pm AEDT on 8 December 2026 (08:57 UTC), long summer evenings.
        assertChangesAt(-33.8688, 151.2093, 1_796_720_220L, toDark = true)
    }

    @Test
    fun polarNightAndMidnightSun() {
        val tromso = 69.6492 to 18.9553
        // Noon on the winter solstice is still night, and nothing changes for days.
        assertTrue(Daylight.isDark(tromso.first, tromso.second, 1_797_850_800L))
        assertNull(Daylight.nextChange(tromso.first, tromso.second, 1_797_850_800L))
        // Midnight in June is still day.
        assertFalse(Daylight.isDark(tromso.first, tromso.second, 1_782_079_200L))
        assertNull(Daylight.nextChange(tromso.first, tromso.second, 1_782_079_200L))
    }

    @Test
    fun timeZoneFallbackIsDarkAtNightOnly() {
        // UTC−6 (US Central, winter): noon and midnight local time on 8 December 2026.
        val offset = -6 * 3600
        val localNoon = 1_796_752_800L // 18:00 UTC
        assertFalse(Daylight.isDarkByTimeZone(offset, localNoon))
        assertTrue(Daylight.isDarkByTimeZone(offset, localNoon + 12 * 3600))
    }
}
