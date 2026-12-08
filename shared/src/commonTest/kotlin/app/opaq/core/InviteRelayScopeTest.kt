package app.opaq.core

import app.opaq.core.model.DEFAULT_RELAYS
import app.opaq.core.model.MemberLocation
import app.opaq.core.nostr.Filter
import app.opaq.core.nostr.RelayScopes
import app.opaq.core.nostr.RelayUrls
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.ShortInvite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Relays that come from someone else (an invite) only get what that join needs, and looking up a
 * short link stays on the user's own relays.
 */
class InviteRelayScopeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class MemoryStore : StateStore {
        var data: String? = null
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    private inner class Phone(name: String) {
        lateinit var client: FakeRelayNetwork.Client
        val engine = Engine(MemoryStore(), scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } })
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

    private val inviterRelays = listOf("wss://inviter-one.example", "wss://inviter-two.example", "wss://192.168.1.20", "wss://printer.local")
    private val joinerRelays = listOf("wss://joiner.example")

    @Test
    fun inviteRelaysGetOnlyTheJoinRequestAndItsInbox() = runTest {
        val ana = Phone("Ana"); val ben = Phone("Ben"); val cal = Phone("Cal")
        ana.engine.setRelays(inviterRelays)
        ben.engine.setRelays(joinerRelays)
        // Ben already shares a circle with Cal, which the inviter's relays must never hear about.
        val other = cal.engine.createCircle("Work")
        cal.engine.setRelays(joinerRelays)
        sync(ana, ben, cal)
        ben.engine.acceptInvite(InviteLinks.decode(cal.engine.createInvite(other.id))!!, scannedInPerson = true)
        sync(ana, ben, cal)
        cal.engine.approve(cal.engine.state.value.joinRequests.single().id)
        sync(ana, ben, cal)
        ben.engine.confirmCircle(other.id)
        sync(ana, ben, cal)
        assertTrue(ben.client.limited.isEmpty(), "Cal's relays are Ben's own, so nothing is limited")

        val family = ana.engine.createCircle("Family")
        ben.engine.acceptInvite(InviteLinks.decode(ana.engine.createInvite(family.id))!!, scannedInPerson = true)

        // Only the inviter's public relays are used, each limited to one subscription.
        val limited = ben.client.limited
        assertEquals(setOf("wss://inviter-one.example", "wss://inviter-two.example"), limited.keys)
        assertEquals(joinerRelays, ben.client.relays)
        val subs = ben.client.subscriptionsFor("wss://inviter-one.example")
        assertEquals(1, subs.size, "only the join's own subscription: $subs")
        val filter: Filter = subs.values.single().single()
        assertEquals(1, filter.tagP.size, "only the join's inbox")
        assertTrue(filter.tagD.isEmpty())
        // The full subscription set (other circles' tags and inboxes) stays on Ben's own relays.
        assertTrue(ben.client.subs.size > 1)

        // The join request goes to the invite's relays; a location update for the other circle doesn't.
        assertEquals(1, ben.client.publishedTo("wss://inviter-one.example").size)
        ben.engine.publishLocation(MemberLocation(lat = 41.0, lon = -87.6, accuracy = 5f, time = clock))
        assertEquals(1, ben.client.publishedTo("wss://inviter-one.example").size)
        assertFalse("wss://192.168.1.20" in ben.client.everConnected)
        assertFalse("wss://printer.local" in ben.client.everConnected)

        // Once in, the invite's relays are dropped.
        sync(ana, ben, cal)
        ana.engine.approve(ana.engine.state.value.joinRequests.single().id)
        sync(ana, ben, cal)
        assertTrue(ben.client.limited.isEmpty())
    }

    @Test
    fun aShortLinkIsLookedUpOnlyOnYourOwnRelays() = runTest {
        val ben = Phone("Ben")
        ben.engine.setRelays(joinerRelays)
        val short = ShortInvite("ab".repeat(16), InviteLinks.fingerprint(Phone("Mom").me))
        val r = async { ben.engine.findInvite(short, waitMillis = 1_000) }
        while (!r.isCompleted) {
            testScheduler.runCurrent()
            net.flush()
            testScheduler.advanceTimeBy(200)
        }
        r.await()
        assertTrue(DEFAULT_RELAYS.none { it in ben.client.everConnected }, "default relays the user removed stay unused")
    }

    @Test
    fun onlyPublicRelayHostsCountAsPublic() {
        listOf("wss://nos.lol", "wss://relay.example.com/path", "wss://8.8.8.8", "wss://[2001:db8::1]").forEach { assertTrue(RelayUrls.isPublic(it), it) }
        listOf(
            "wss://localhost", "wss://127.0.0.1", "wss://10.0.0.5", "wss://172.16.3.4", "wss://192.168.1.1", "wss://169.254.1.1",
            "wss://100.64.0.1", "wss://0.0.0.0", "wss://[::1]", "wss://[fe80::1]", "wss://[fd00::1]", "wss://[::ffff:192.168.1.1]",
            "wss://router.local", "wss://nas.home.arpa", "wss://box.lan", "wss://intranet", "wss://2130706433", "wss://0x7f.1",
            "wss://0177.0.0.1", "ws://example.com",
        ).forEach { assertFalse(RelayUrls.isPublic(it), it) }
    }

    @Test
    fun limitedRelaysGetOnlyTheirSubscriptionsAndNamedEvents() {
        val subs = mapOf("a" to listOf(Filter(kinds = listOf(1))), "b" to listOf(Filter(kinds = listOf(2))))
        val full = setOf("wss://own.example")
        val limited = mapOf("wss://invite.example" to setOf("b"))
        assertEquals(subs, RelayScopes.subscriptionsFor("wss://own.example", subs, full, limited))
        assertEquals(setOf("b"), RelayScopes.subscriptionsFor("wss://invite.example", subs, full, limited).keys)
        assertTrue(RelayScopes.subscriptionsFor("wss://unknown.example", subs, full, limited).isEmpty())
        assertTrue(RelayScopes.publishesTo("wss://own.example", full, emptyList()))
        assertFalse(RelayScopes.publishesTo("wss://invite.example", full, emptyList()))
        assertTrue(RelayScopes.publishesTo("wss://invite.example", full, listOf("wss://invite.example")))
    }
}
