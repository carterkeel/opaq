package app.opaq.core

import app.opaq.core.model.Activity
import app.opaq.core.model.AppState
import app.opaq.core.model.Circle
import app.opaq.core.model.Member
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Place
import app.opaq.core.model.Precision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Apple Watch is sent: names, status and rough position, never coordinates or keys. */
class WatchSnapshotTest {
    private val now = 1_763_000_000L
    private val me = "me"

    private fun loc(lat: Double, lon: Double = -87.0, age: Long = 5, precision: Precision? = null, activity: Activity = Activity.STILL) =
        MemberLocation(lat = lat, lon = lon, accuracy = 8f, activity = activity, battery = 80, time = now - age, precision = precision)

    private fun state(vararg locations: Pair<String, MemberLocation>, places: List<Place> = emptyList()) = AppState(
        identitySecretHex = "00",
        circles = listOf(
            Circle(
                id = "c1", name = "Family", keyHex = "", epoch = 1, adminPubkey = me,
                members = listOf(Member(me, "Me"), Member("sam", "Sam"), Member("kim", "Kim")), confirmed = true,
            ),
        ),
        locations = mapOf("c1" to locations.toMap()),
        places = places,
    )

    @Test
    fun exactPersonGetsDistanceAndBearing() {
        // 0.01° of latitude is about 1.1 km, due north.
        val p = WatchSnapshots.build(state(me to loc(30.0), "sam" to loc(30.01)), me, now).people.first { it.id == "sam" }
        assertEquals("exact", p.state)
        assertTrue(p.meters!! in 1100..1120)
        assertEquals(0, p.bearing)
        assertEquals(80, p.battery)
    }

    @Test
    fun approximateAndOfflineHideDistanceAndPlace() {
        val home = Place("p", "Home", 30.0, -87.0, radius = 5000.0)
        val s = WatchSnapshots.build(
            state(me to loc(30.0), "sam" to loc(30.0, precision = Precision.CITY), "kim" to loc(30.0, age = 3600), places = listOf(home)),
            me, now,
        )
        val sam = s.people.first { it.id == "sam" }
        assertEquals("approximate", sam.state)
        assertNull(sam.meters); assertNull(sam.place)
        val kim = s.people.first { it.id == "kim" }
        assertEquals("offline", kim.state)
        assertNull(kim.battery)
    }

    @Test
    fun namesAPlaceAndLeavesYouOut() {
        val home = Place("p", "Home", 30.0, -87.0, radius = 100.0)
        val s = WatchSnapshots.build(state(me to loc(30.0), "sam" to loc(30.0), places = listOf(home)), me, now)
        assertFalse(s.people.any { it.id == me })
        assertEquals("Home", s.people.single { it.id == "sam" }.place)
    }

    @Test
    fun nothingInTheEncodingIsACoordinate() {
        val json = WatchSnapshots.encode(WatchSnapshots.build(state(me to loc(30.123456), "sam" to loc(30.2, -87.654321)), me, now))
        assertNotNull(json)
        assertFalse("30.123456" in json || "87.654321" in json || "\"lat\"" in json || "\"lon\"" in json)
    }

    @Test
    fun bearingPointsTheRightWay() {
        assertEquals(90, WatchSnapshots.bearing(0.0, 0.0, 0.0, 1.0))
        assertEquals(180, WatchSnapshots.bearing(1.0, 0.0, 0.0, 0.0))
        assertEquals(270, WatchSnapshots.bearing(0.0, 1.0, 0.0, 0.0))
    }
}
