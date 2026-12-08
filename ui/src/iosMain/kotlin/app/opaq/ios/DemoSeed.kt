package app.opaq.ios

import app.opaq.core.StoredState
import app.opaq.core.crypto.KeyPair
import app.opaq.core.model.Activity
import app.opaq.core.model.AppState
import app.opaq.core.model.Member
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.MemberProfile
import app.opaq.ui.epochSeconds
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform

/**
 * Debug builds only: adds made-up people (all in San Francisco, some close together) to the first
 * circle of the saved state, to check grouping and long lists in the simulator:
 *   xcrun simctl spawn booted defaults write me.opaq.app opaqSeedDemo 1
 * It runs once, at the next launch, and removes the setting. Nothing real, nothing sent.
 */
@OptIn(ExperimentalNativeApi::class)
internal object DemoSeed {
    private const val KEY = "opaqSeedDemo"

    fun runIfRequested(store: IosStateStore) {
        if (!Platform.isDebugBinary) return
        val defaults = NSUserDefaults.standardUserDefaults
        if (defaults.stringForKey(KEY) != "1") return
        defaults.removeObjectForKey(KEY)
        val data = (store.read() as? StoredState.Found)?.data ?: return
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val s = json.decodeFromString(AppState.serializer(), data)
        val circle = s.circles.firstOrNull() ?: return
        val now = epochSeconds()
        // name, lat, lon, activity, speed (m/s), seconds since last update, battery
        class P(val name: String, val lat: Double, val lon: Double, val activity: Activity, val speed: Float?, val ago: Long, val battery: Int)
        val people = listOf(
            P("Sam", 37.7690, -122.4220, Activity.DRIVING, 11.2f, 5, 72),
            P("Maya", 37.75215, -122.41850, Activity.STILL, null, 95, 64),
            P("Leo", 37.75232, -122.41828, Activity.WALKING, 1.3f, 8, 15),
            P("Ava", 37.75220, -122.41840, Activity.STILL, null, 120, 30),
            P("Ben", 37.75228, -122.41834, Activity.STILL, null, 400, 45),
            P("Zoe", 37.75210, -122.41846, Activity.STILL, null, 2_000, 88),
            P("Ivy", 37.7640, -122.4300, Activity.WALKING, 1.4f, 20, 52),
            P("Max", 37.7585, -122.4110, Activity.STILL, null, 600, 21),
            P("Ruth", 37.7745, -122.4180, Activity.STILL, null, 60, 77),
            P("Omar", 37.7480, -122.4390, Activity.STILL, null, 900, 40),
        ).map { Triple(KeyPair.generate().publicHex, it, it.name) }
        val locations = people.associate { (pk, p, _) ->
            pk to MemberLocation(p.lat, p.lon, 8f, speed = p.speed, activity = p.activity, battery = p.battery, time = now - p.ago)
        }
        val seeded = s.copy(
            circles = s.circles.map { c ->
                if (c.id == circle.id) c.copy(members = c.members + people.map { (pk, _, name) -> Member(pk, name) }) else c
            },
            profiles = s.profiles + people.mapIndexed { i, (pk, _, name) -> pk to MemberProfile(name, (i * 2 + 1) % 9, updated = now - 3_600) },
            locations = s.locations + (circle.id to ((s.locations[circle.id] ?: emptyMap()) + locations)),
        )
        store.save(json.encodeToString(AppState.serializer(), seeded))
    }
}
