package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.LocationSample
import app.opaq.core.model.MemberLocation
import app.opaq.core.nostr.RelayReplies
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Battery and relay behaviour while nothing is happening: fewer wake-ups, no repeated requests. */
class QuietRunningTest {
    private val now = 1_800_000_000L

    private fun still(t: Long) = LocationSample(41.0, -87.0, 5f, 0f, null, t)

    @Test
    fun stillPhoneWaitsUntilTheNextUpdateIsDue() {
        val p = MotionPolicy()
        p.add(still(now))
        p.markPublished(now)
        assertEquals(30_000L, p.nextCheckMillis(now + 1), "still and nothing due: wait the longest")

        // The wait never runs past the moment the next still update is due, so its timing doesn't change.
        val due = (now..now + 400).first { p.shouldPublish(it) }
        for (t in due - 29..due - 1) {
            assertEquals((due - t) * 1000, p.nextCheckMillis(t), "at ${t - now} s")
        }
        assertEquals(1_000L, p.nextCheckMillis(due), "overdue: check again soon")
    }

    @Test
    fun movingOrAboutToMoveChecksOften() {
        val p = MotionPolicy()
        assertEquals(MotionPolicy.FAST_CHECK_MILLIS, p.nextCheckMillis(now), "no fix yet")
        p.add(still(now))
        assertEquals(MotionPolicy.FAST_CHECK_MILLIS, p.nextCheckMillis(now), "nothing published yet")
        p.markPublished(now)
        p.motionHint(now + 5)
        assertEquals(MotionPolicy.FAST_CHECK_MILLIS, p.nextCheckMillis(now + 5), "motion hint: GPS on")
        p.publishSoon()
        assertEquals(MotionPolicy.FAST_CHECK_MILLIS, p.nextCheckMillis(now + 6), "an update asked for")

        // Driving, then the fixes stop: checks stay quick until the stop has been published.
        val d = MotionPolicy()
        d.add(LocationSample(41.0, -87.0, 5f, 15f, null, now))
        d.add(LocationSample(41.001, -87.0, 5f, 16f, null, now + 5))
        d.markPublished(now + 5)
        assertTrue(d.isMoving(now + 5))
        // A stop is held as driving for a while (a red light, #155), then counts.
        d.refresh(now + 70)
        val parked = now + 70 + MotionPolicy.STOP_TAKEOVER_SECONDS
        d.refresh(parked)
        assertEquals(MotionPolicy.FAST_CHECK_MILLIS, d.nextCheckMillis(parked), "the stop isn't out yet")
        d.markPublished(parked)
        assertEquals(30_000L, d.nextCheckMillis(parked + 1), "stop published: back to waiting")
    }

    @Test
    fun directMessageFilterOnlyChangesOnTheHour() {
        val hourStart = now - now.mod(3600L)
        val first = Engine.directSince(hourStart)
        for (t in hourStart until hourStart + 3600 step 60) assertEquals(first, Engine.directSince(t))
        assertEquals(first + 3600, Engine.directSince(hourStart + 3600))
        assertTrue(first <= hourStart - 7 * 24 * 3600, "still covers the whole week")
        assertEquals(0L, first.mod(3600L))
    }

    @Test
    fun relayRefusalsAreNotRepeatedStraightAway() {
        assertEquals(RelayReplies.LONG_HOLD_MILLIS, RelayReplies.subscriptionHoldMillis("auth-required: requested filter requires authentication"))
        assertEquals(RelayReplies.LONG_HOLD_MILLIS, RelayReplies.subscriptionHoldMillis("restricted: not allowed"))
        assertEquals(RelayReplies.SHORT_HOLD_MILLIS, RelayReplies.subscriptionHoldMillis("rate-limited: slow down"))
        assertEquals(RelayReplies.SHORT_HOLD_MILLIS, RelayReplies.subscriptionHoldMillis(""))

        assertEquals(RelayReplies.LONG_HOLD_MILLIS, RelayReplies.publishHoldMillis("banned: too many rate-limit violations, try again later"))
        assertEquals(RelayReplies.LONG_HOLD_MILLIS, RelayReplies.publishHoldMillis("blocked: you are not allowed"))
        assertEquals(RelayReplies.SHORT_HOLD_MILLIS, RelayReplies.publishHoldMillis("rate-limited: slow down"))
        // A relay that only takes people it knows never takes Opaq's hourly keys: seen in a diagnostic log.
        assertEquals(RelayReplies.LONG_HOLD_MILLIS, RelayReplies.publishHoldMillis("Policy violated and pubkey is not in our web of trust."))
        assertNull(RelayReplies.publishHoldMillis("duplicate: already have this event"))
        assertNull(RelayReplies.publishHoldMillis("invalid: bad signature"))
    }

    @Test
    fun relayRefusalReasonsKeepOnlyTheStandardPrefix() {
        assertEquals("blocked", RelayReplies.reason("blocked: pubkey 3bf0c63f is not allowed here"))
        assertEquals("rate-limited", RelayReplies.reason("rate-limited: slow down"))
        assertEquals("restricted", RelayReplies.reason("Restricted: members only"))
        assertEquals("error, ban", RelayReplies.reason("error: banned for spam"))
        assertEquals("web of trust or similar", RelayReplies.reason("Policy violated and pubkey is not in our web of trust."))
        assertEquals("other reason", RelayReplies.reason("something about wss://x.example and 41.0,-87.0"))
        assertEquals("no reason given", RelayReplies.reason(""))
    }

    @Test
    fun stillPhoneSleepsAfterTwoMinutesAndSaysSince() {
        val p = MotionPolicy()
        p.add(still(now))
        p.markPublished(now)
        assertEquals(false, p.shouldSleep(now + MotionPolicy.SLEEP_AFTER_SECONDS - 1), "not yet")
        assertEquals(true, p.shouldSleep(now + MotionPolicy.SLEEP_AFTER_SECONDS))
        val last = p.snapshot(80, null, now + 120, resting = true)
        assertEquals(now, last?.restingSince, "says since when it came to rest")
        assertNull(p.snapshot(80, null, now + 120)?.restingSince, "ordinary updates don't")

        // A motion hint (or the locate button) wants fresh fixes, not sleep.
        p.motionHint(now + 130)
        assertEquals(false, p.shouldSleep(now + 140))
    }

    @Test
    fun relaunchedPhoneCanSleepSooner() {
        val p = MotionPolicy()
        p.add(still(now))
        p.markPublished(now)
        val soon = now + MotionPolicy.RELAUNCH_SLEEP_AFTER_SECONDS
        assertEquals(false, p.shouldSleep(soon - 1, MotionPolicy.RELAUNCH_SLEEP_AFTER_SECONDS))
        assertEquals(true, p.shouldSleep(soon, MotionPolicy.RELAUNCH_SLEEP_AFTER_SECONDS))
        assertEquals(false, p.shouldSleep(soon), "the usual wait is still two minutes")
    }

    @Test
    fun phoneWithoutAWorkingSessionSleepsAsSoonAsItStops() {
        // iOS refused the background session (started while Opaq was off screen): it suspends Opaq 10 to
        // 25 s after the phone stops, so the update saying it stopped has to be the resting one.
        val p = MotionPolicy()
        // Walking (a drive would be held through the stop for minutes, #155), last update sent while moving.
        p.add(LocationSample(41.0, -87.0, 5f, 1.5f, null, now))
        p.add(LocationSample(41.00005, -87.0, 5f, 1.5f, null, now + 5))
        p.markPublished(now + 5)
        assertEquals(false, p.shouldSleep(now + 6, after = 0, stillUpdateFirst = false), "moving")
        p.add(still(now + 40))
        p.add(still(now + 45))
        assertEquals(Activity.STILL, p.snapshot(80, null, now + 45)?.activity)
        assertEquals(false, p.shouldSleep(now + 45), "the usual rule waits for a still update and two minutes")
        assertEquals(true, p.shouldSleep(now + 45, after = 0, stillUpdateFirst = false))
        assertNotNull(p.snapshot(80, null, now + 45, resting = true)?.restingSince, "says since when")
        // A motion hint still wants fresh fixes first.
        p.motionHint(now + 46)
        assertEquals(false, p.shouldSleep(now + 47, after = 0, stillUpdateFirst = false))
    }

    @Test
    fun phoneWithoutAWorkingSessionSleepsSoonAfterADriveStops() {
        // A drive is held through stops for minutes (#155), longer than iOS lets a phone without a
        // working session run, so a standstill counts after a few seconds.
        val p = MotionPolicy()
        p.add(LocationSample(41.0, -87.0, 5f, 15f, null, now))
        p.add(LocationSample(41.001, -87.0, 5f, 15f, null, now + 5))
        p.markPublished(now + 5)
        p.add(still(now + 40))
        p.add(still(now + 42))
        assertEquals(Activity.DRIVING, p.snapshot(80, null, now + 42)?.activity, "held through the stop")
        assertEquals(false, p.shouldSleep(now + 42, after = 0, stillUpdateFirst = false), "not yet")
        assertEquals(false, p.shouldSleep(now + 600), "the usual rule waits for still")
        val parked = now + 40 + MotionPolicy.STOPPED_DRIVE_SECONDS
        assertEquals(true, p.shouldSleep(parked, after = 0, stillUpdateFirst = false))
        p.endStoppedDrive(parked)
        val last = p.snapshot(80, null, parked, resting = true)
        assertEquals(Activity.STILL, last?.activity)
        assertEquals(now + 40, last?.restingSince, "since it stopped")
    }

    @Test
    fun crawlingDriveDoesntCountAsStopped() {
        val p = MotionPolicy()
        p.add(LocationSample(41.0, -87.0, 5f, 15f, null, now))
        p.add(LocationSample(41.001, -87.0, 5f, 15f, null, now + 5))
        p.add(LocationSample(41.0011, -87.0, 5f, 2f, null, now + 10))
        p.add(LocationSample(41.0012, -87.0, 5f, 2f, null, now + 12))
        assertEquals(false, p.shouldSleep(now + 60, after = 0, stillUpdateFirst = false))
        p.endStoppedDrive(now + 60)
        assertEquals(Activity.DRIVING, p.snapshot(80, null, now + 60)?.activity)
    }

    @Test
    fun movingPhoneNeverSleeps() {
        val p = MotionPolicy()
        p.add(LocationSample(41.0, -87.0, 5f, 15f, null, now))
        p.add(LocationSample(41.001, -87.0, 5f, 15f, null, now + 5))
        p.markPublished(now + 5)
        assertEquals(false, p.shouldSleep(now + 600))
        assertNull(p.snapshot(80, null, now + 600, resting = true)?.restingSince)
    }

    @Test
    fun restingClaimIsOnlyKeptOnAStillUpdateThatIsntFromTheFuture() {
        val loc = MemberLocation(41.0, -87.0, 5f, activity = Activity.STILL, time = now, restingSince = now - 3600)
        assertEquals(loc, plausibleLocation(loc))
        assertNull(plausibleLocation(loc.copy(restingSince = now + 5))?.restingSince)
        assertNull(plausibleLocation(loc.copy(activity = Activity.DRIVING))?.restingSince)
    }
}
