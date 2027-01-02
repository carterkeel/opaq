package app.opaq.core

import app.opaq.core.crypto.KeyPair
import app.opaq.core.model.MemberLocation
import app.opaq.core.protocol.DirectMessages
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.RosterAckBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What relays and other phones can learn or cause: timestamps, battery, saves. */
class PrivacyFixesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class CountingStore : StateStore {
        var data: String? = null
        var saves = 0
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) {
            this.data = data
            saves++
        }
    }

    private inner class Phone(name: String) {
        val store = CountingStore()
        lateinit var client: FakeRelayNetwork.Client
        val engine = Engine(store, scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } })
        val me get() = engine.myPubkey

        init {
            kotlinx.coroutines.runBlocking { engine.setMyName(name) }
        }
    }

    private suspend fun sync(vararg phones: Phone) {
        repeat(3) {
            phones.forEach { it.engine.housekeeping() }
            net.flush()
        }
    }

    private suspend fun circleWith(admin: Phone, joiner: Phone): String {
        val c = admin.engine.createCircle("Family")
        sync(admin, joiner)
        joiner.engine.acceptInvite(InviteLinks.decode(admin.engine.createInvite(c.id))!!, scannedInPerson = true)
        sync(admin, joiner)
        admin.engine.approve(admin.engine.state.value.joinRequests.single().id)
        sync(admin, joiner)
        joiner.engine.confirmCircle(c.id)
        sync(admin, joiner)
        return c.id
    }

    @Test
    fun aSealedMessagesExpiryDoesNotGiveAwayWhenItWasSent() {
        val now = 1_763_000_000L
        repeat(20) {
            val e = DirectMessages.seal(KeyPair.generate(), KeyPair.generate().publicHex, RosterAckBody("a".repeat(64), now, "c", 1), now)
            assertEquals(7 * 24 * 3600L, e.tag("expiration")!!.toLong() - e.createdAt)
            assertTrue(e.createdAt in (now - 900)..now)
        }
    }

    @Test
    fun withBatterySharingOffNoLowBatteryStatusGoesOut() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        b.engine.setShareBattery(false)
        b.engine.publishLocation(MemberLocation(lat = 41.0, lon = -87.6, accuracy = 5f, time = clock, battery = 4, status = MemberLocation.LOW_BATTERY))
        net.flush()
        val seen = a.engine.state.value.locations[id]!![b.me]!!
        assertNull(seen.battery)
        assertNull(seen.status)

        // With it on, the warning still goes out.
        b.engine.setShareBattery(true)
        clock += 30
        b.engine.publishLocation(MemberLocation(lat = 41.0, lon = -87.6, accuracy = 5f, time = clock, battery = 4, status = MemberLocation.LOW_BATTERY))
        net.flush()
        assertEquals(MemberLocation.LOW_BATTERY, a.engine.state.value.locations[id]!![b.me]!!.status)
    }

    @Test
    fun messagesSentToAnInviteDoNotEachRewriteTheSavedState() = runTest {
        val a = Phone("Ana")
        val c = a.engine.createCircle("Family")
        a.engine.createInvite(c.id)
        sync(a)
        val inbox = InviteLinks.inbox(a.engine.state.value.invites.single().secret)
        val before = a.store.saves
        // Anyone holding the link can write to its inbox; these are all ignored there.
        repeat(50) {
            val sender = KeyPair.generate()
            net.client { _, _ -> }.publish(DirectMessages.seal(sender, a.me, RosterAckBody(sender.publicHex, clock, c.id, 1), clock, inbox))
        }
        net.flush()
        assertTrue(a.store.saves - before < 5, "saves: ${a.store.saves - before}")
    }
}
