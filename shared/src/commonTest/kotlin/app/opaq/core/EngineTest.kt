package app.opaq.core

import app.opaq.core.crypto.toBase64
import app.opaq.core.crypto.toHex
import app.opaq.core.model.AppState
import app.opaq.core.model.MAP_AUTO
import app.opaq.core.model.MAP_DARK
import app.opaq.core.model.MAP_LIGHT
import app.opaq.core.model.Member
import app.opaq.core.model.MemberProfile
import app.opaq.core.model.mapModeOrDefault
import app.opaq.core.model.THEME_DARK
import app.opaq.core.model.THEME_MIDNIGHT
import app.opaq.core.model.THEME_SYSTEM
import app.opaq.core.protocol.Backups
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Engine behaviour that doesn't need relays (the engine is never started, so nothing connects). */
class EngineTest {
    private class MemoryStore : StateStore {
        var data: String? = null
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L

    private fun engine(store: StateStore = MemoryStore()) = Engine(store, scope, { clock })

    @AfterTest
    fun tearDown() = scope.cancel()

    @Test
    fun newInstallsShareBatteryAndFollowThePhonesTheme() = runTest {
        val e = engine()
        e.setMyName("Me")
        assertTrue(e.state.value.shareBattery)
        assertEquals(THEME_SYSTEM, e.state.value.themeMode)
        e.setThemeMode(THEME_DARK)
        assertEquals(THEME_DARK, e.state.value.themeMode)
        e.setThemeMode(THEME_MIDNIGHT)
        assertEquals(THEME_MIDNIGHT, e.state.value.themeMode)
        assertFailsWith<IllegalArgumentException> { e.setThemeMode("purple") }
        assertEquals(THEME_MIDNIGHT, e.state.value.themeMode)

        // Turned off and backed up: the restore keeps it off.
        e.setShareBattery(false)
        e.setPin("2468")
        val restored = engine()
        restored.importBackup(e.exportBackup("correct horse battery"), "correct horse battery")
        assertFalse(restored.state.value.shareBattery)
    }

    @Test
    fun mapGoesDarkAfterSunsetUnlessChosenOtherwise() = runTest {
        // New installs, and anyone who never turned on the old "Dark map" switch: automatic.
        assertEquals(MAP_AUTO, AppState(identitySecretHex = "").mapModeOrDefault)
        // Whoever had it on keeps a dark map all day.
        assertEquals(MAP_DARK, AppState(identitySecretHex = "", darkMap = true).mapModeOrDefault)
        // A value from a newer version reads as automatic.
        assertEquals(MAP_AUTO, AppState(identitySecretHex = "", mapMode = "sepia").mapModeOrDefault)

        val e = engine()
        e.setMyName("Me")
        e.setMapMode(MAP_LIGHT)
        assertEquals(MAP_LIGHT, e.state.value.mapModeOrDefault)
        assertFailsWith<IllegalArgumentException> { e.setMapMode("sepia") }
        assertEquals(MAP_LIGHT, e.state.value.mapModeOrDefault)
    }

    @Test
    fun backupRestoresIdentityCirclesAndSettings() = runTest {
        val a = engine()
        a.setMyName("Mom")
        a.setShowPhotos(false)
        val circle = a.createCircle("Family")
        val home = a.savePlace(app.opaq.core.model.Place("", "Home", 41.0, -87.6, radius = 60.0, circleId = circle.id, onLeave = true))
        a.setPin("2468")
        val backup = a.exportBackup("correct horse battery")
        assertTrue(backup.startsWith(Backups.HEADER))

        val b = engine()
        b.importBackup(backup, "correct horse battery")
        assertEquals(a.myPubkey, b.myPubkey)
        assertEquals("Mom", b.state.value.myName)
        assertEquals(listOf(circle.id), b.state.value.circles.map { it.id })
        assertEquals(circle.keyHex, b.state.value.circles.single().keyHex)
        assertFalse(b.state.value.showPhotos)
        assertFalse(b.state.value.sharing, "sharing starts paused after a restore")
        assertTrue(b.state.value.setupDone)
        assertEquals(listOf(home), b.state.value.places, "place alerts come back too (#151)")
    }

    @Test
    fun restoringABackupKeepsThisPhonesOwnPrivacySettings() = runTest {
        // A backup doesn't carry Tor, Hide in recent apps, history length or diagnostic logs, so a
        // restore keeps what this phone had rather than quietly turning Tor off and history on.
        val a = engine()
        a.setMyName("Mom")
        a.setPin("2468")
        val backup = a.exportBackup("correct horse battery")
        val here = app.opaq.core.model.AppState(
            identitySecretHex = app.opaq.core.crypto.KeyPair.generate().secret.toHex(),
            useTor = true, hideInRecents = true, historyDays = 0, keepDiagnostics = false, setupDone = true,
        )
        val b = engine(MemoryStore().apply { data = kotlinx.serialization.json.Json.encodeToString(app.opaq.core.model.AppState.serializer(), here) })
        b.importBackup(backup, "correct horse battery")
        assertEquals(a.myPubkey, b.myPubkey)
        val s = b.state.value
        assertTrue(s.useTor, "Tor stays on")
        assertTrue(s.hideInRecents, "Hide in recent apps stays on")
        assertEquals(0, s.historyDays, "history stays off")
        assertFalse(s.keepDiagnostics, "diagnostic logs stay off")
    }

    @Test
    fun backupRejectsWrongPassphraseAndShortOnes() = runTest {
        val a = engine()
        a.setPin("2468")
        val backup = a.exportBackup("correct horse battery")
        val b = engine()
        val before = b.myPubkey
        assertFailsWith<IllegalArgumentException> { b.importBackup(backup, "wrong passphrase") }
        assertEquals(before, b.myPubkey, "a failed import changes nothing")
        a.unlock("2468") // each backup needs the PIN entered just now
        assertFailsWith<IllegalArgumentException> { a.exportBackup("short") }
        assertFailsWith<IllegalArgumentException> { b.importBackup("not a backup", "whatever123") }
    }

    @Test
    fun savedStatesGetDefaultRelayChangesOnce() = runTest {
        val store = MemoryStore()
        val a = engine(store)
        val now = listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io")
        suspend fun savedAt(version: Int, relays: List<String>): Engine {
            a.setRelays(relays)
            store.data = store.data!!.replace(Regex("\"relayDefaultsVersion\":\\d+"), "\"relayDefaultsVersion\":$version")
            return engine(store)
        }
        // Saved before offchain.pub was a default: gets it, then loses it with damus and nostr.mom (#165),
        // bitcoiner.social is swapped for angor.io, angor.io for nos.social, and nos.social dropped.
        assertEquals(now, savedAt(0, listOf("wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net", "wss://nostr.mom")).state.value.relays)
        // Saved with the previous defaults, plus a relay the user added themselves, which stays.
        val b = savedAt(1, listOf("wss://relay.damus.io", "wss://nos.lol", "wss://relay.primal.net", "wss://offchain.pub", "wss://my.relay"))
        assertEquals(listOf("wss://nos.lol", "wss://relay.primal.net", "wss://my.relay", "wss://relay.snort.social", "wss://relay.coinos.io"), b.state.value.relays)
        // Saved with bitcoiner.social as a default: swapped for angor.io, then nos.social, then dropped.
        assertEquals(now, savedAt(2, listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io", "wss://nostr.bitcoiner.social")).state.value.relays)
        // Saved with angor.io as a default: swapped for nos.social and then without it, keeping a relay the user added.
        assertEquals(
            listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io", "wss://my.relay"),
            savedAt(3, listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io", "wss://relay.angor.io", "wss://my.relay")).state.value.relays,
        )
        // Changing the list afterwards sticks: nothing is added or removed on the next launch.
        b.setRelays(listOf("wss://relay.damus.io", "wss://nos.lol"))
        assertEquals(listOf("wss://relay.damus.io", "wss://nos.lol"), engine(store).state.value.relays)
        // Someone who kept only relays that were removed gets the new defaults in their place.
        assertEquals(listOf("wss://relay.snort.social", "wss://relay.coinos.io"), savedAt(1, listOf("wss://relay.damus.io")).state.value.relays)
        // Saved with nos.social as a default (it refused every update): dropped, a relay the user added kept.
        assertEquals(
            listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io", "wss://my.relay"),
            savedAt(4, listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.snort.social", "wss://relay.coinos.io", "wss://relay.nos.social", "wss://my.relay")).state.value.relays,
        )
        // New installs start with the current defaults, and removing one there sticks too.
        val freshStore = MemoryStore()
        val c = engine(freshStore)
        assertEquals(now, c.state.value.relays)
        c.setRelays(now.drop(1))
        assertEquals(now.drop(1), engine(freshStore).state.value.relays)
    }

    @Test
    fun stateSurvivesRestartWithNewFields() = runTest {
        val store = MemoryStore()
        val a = engine(store)
        val c = a.createCircle("Friends")
        a.setLastCircle(c.id)
        val reopened = engine(store)
        assertEquals(c.id, reopened.state.value.lastCircleId)
        assertEquals(a.myPubkey, reopened.myPubkey)
    }

    @Test
    fun adminMustHandOverBeforeLeaving() = runTest {
        val a = engine()
        val c = a.createCircle("Family")
        // Alone in the circle: leaving is fine.
        a.leaveCircle(c.id)
        assertTrue(a.state.value.circles.isEmpty())
        assertNull(a.state.value.lastCircleId)
    }

    @Test
    fun anyoneInTheCircleCanInvite() = runTest {
        val a = engine()
        val c = a.createCircle("Family")
        assertTrue(a.canInvite(c))
        assertTrue(a.createInvite(c.id).startsWith("opaq://join#"))
        // Not with a key this phone knows was replaced, and not for a circle it isn't in.
        assertFalse(a.canInvite(c.copy(stale = true)))
        assertFalse(a.canInvite(c.copy(members = listOf(Member("f".repeat(64), "Nobody")))))
    }

    @Test
    fun photosSavedBeforeThePhotoCheckAreDroppedOnStart() {
        val good = SamplePhotos.ios.toBase64()
        val bad = SamplePhotos.claiming(SamplePhotos.ios, 20_000, 20_000).toBase64()
        val saved = engine().state.value.copy(
            myPhoto = bad,
            profiles = mapOf(
                "a" to MemberProfile("Ana", photo = good, updated = clock),
                "b" to MemberProfile("Ben", photo = bad, updated = clock),
                "c" to MemberProfile("Cy", updated = clock),
            ),
        )
        val store = MemoryStore().apply { data = kotlinx.serialization.json.Json.encodeToString(AppState.serializer(), saved) }
        val s = engine(store).state.value
        assertEquals(good, s.profiles["a"]?.photo, "a photo that passes is kept")
        assertNull(s.profiles["b"]?.photo, "a saved photo claiming 20,000 px still reaches the decoder")
        assertEquals("Ben", s.profiles["b"]?.name, "the rest of the profile stays")
        assertEquals(saved.profiles["c"], s.profiles["c"])
        assertNull(s.myPhoto)
        assertEquals(saved.identitySecretHex, s.identitySecretHex, "check: the saved state was loaded")
    }

    @Test
    fun aBackupsPhotoIsCheckedToo() = runTest {
        val e = engine()
        e.setMyName("Me")
        // setAvatar only limits the length: the photo picker makes the JPEG.
        e.setAvatar(null, SamplePhotos.claiming(SamplePhotos.android, 20_000, 20_000).toBase64())
        e.setPin("2468")
        val restored = engine()
        restored.importBackup(e.exportBackup("correct horse battery"), "correct horse battery")
        assertEquals("Me", restored.state.value.myName, "check: the backup was restored")
        assertNull(restored.state.value.myPhoto)
    }
}
