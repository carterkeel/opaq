package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.MemberLocation
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A parked still update keeps someone shown for hours, not the usual 45 minutes. */
class ParkedTest {
    private val t0 = 1_800_000_000L
    private val still = MemberLocation(lat = 40.0, lon = -74.0, accuracy = 10f, activity = Activity.STILL, time = t0)
    private val parked = still.copy(status = MemberLocation.PARKED)

    @Test
    fun noLocationIsOffline() = assertTrue(Engine.isOffline(null, t0))

    @Test
    fun ordinaryUpdateGoesOfflineAfter45Minutes() {
        assertFalse(Engine.isOffline(still, t0 + Engine.OFFLINE_AFTER_SECONDS))
        assertTrue(Engine.isOffline(still, t0 + Engine.OFFLINE_AFTER_SECONDS + 1))
    }

    @Test
    fun parkedUpdateStaysOnlineForHours() {
        assertFalse(Engine.isOffline(parked, t0 + 3 * 3600))
        assertFalse(Engine.isOffline(parked, t0 + Engine.PARKED_OFFLINE_AFTER_SECONDS))
        assertTrue(Engine.isOffline(parked, t0 + Engine.PARKED_OFFLINE_AFTER_SECONDS + 1), "a phone that never came back isn't kept for ever")
    }

    @Test
    fun otherStatusesKeepTheUsualLimit() {
        val low = still.copy(status = "low battery")
        assertTrue(Engine.isOffline(low, t0 + Engine.OFFLINE_AFTER_SECONDS + 1))
        val paused = still.copy(status = MemberLocation.PAUSED)
        assertTrue(Engine.isOffline(paused, t0 + Engine.OFFLINE_AFTER_SECONDS + 1))
    }
}
