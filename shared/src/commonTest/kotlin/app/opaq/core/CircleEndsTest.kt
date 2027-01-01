package app.opaq.core

import app.opaq.core.model.Invite
import app.opaq.core.protocol.InviteLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What happens to invites, waiting joins and notifications when someone joins, or a circle ends for a phone. */
class CircleEndsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_002_500L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class MemoryStore(var data: String? = null) : StateStore {
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    private inner class Phone(name: String?, val store: MemoryStore = MemoryStore()) {
        lateinit var client: FakeRelayNetwork.Client
        val engine = Engine(store, scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } })
        val me get() = engine.myPubkey
        val state get() = engine.state.value
        val heard = mutableListOf<Notice>()

        init {
            kotlinx.coroutines.runBlocking {
                if (name != null) engine.setMyName(name)
                client.setRelays(listOf("wss://fake.relay"))
            }
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { engine.notices.collect { heard += it } }
        }

        fun titles() = heard.map { it.title }
    }

    private suspend fun sync(vararg phones: Phone) {
        repeat(3) {
            phones.forEach { it.engine.housekeeping() }
            net.flush()
        }
    }

    private suspend fun Phone.ask(link: String) = engine.acceptInvite(InviteLinks.decode(link)!!, scannedInPerson = true)

    private suspend fun join(inviter: Phone, joiner: Phone, circleId: String) {
        joiner.ask(inviter.engine.createInvite(circleId))
        sync(inviter, joiner)
        inviter.engine.approve(inviter.state.joinRequests.single { it.pubkey == joiner.me }.id)
        sync(inviter, joiner)
        joiner.engine.confirmCircle(circleId)
        sync(inviter, joiner)
    }

    // Invites to a circle that's gone --------------------------------------------------------------

    @Test
    fun leavingCancelsMyInvitesAndTellsWhoeverTriesThem() = runTest {
        val (admin, ben, cal, dee) = listOf("Admin", "Ben", "Cal", "Dee").map { Phone(it) }
        val circle = admin.engine.createCircle("Family")
        join(admin, ben, circle.id)
        val link = ben.engine.createInvite(circle.id, multiUse = true)
        val short = InviteLinks.decodeShort(ben.engine.shortLink(ben.state.invites.single())!!)!!
        sync(admin, ben)
        // Cal asked before Ben left, and Ben hadn't answered.
        cal.ask(link)
        sync(admin, ben, cal)
        assertEquals(1, ben.state.joinRequests.size)

        ben.engine.leaveCircle(circle.id)
        sync(admin, ben, cal)
        assertTrue(ben.state.circles.isEmpty())
        assertTrue(ben.state.invites.all { it.cancelled })
        assertTrue(cal.state.pendingJoins.isEmpty(), "someone already waiting isn't left waiting")
        assertEquals("cancelled", cal.state.joinRefusals.single().reason)

        // Dee opens the link afterwards: the short link says so at once, the long one after asking.
        assertIs<InviteLookup.Cancelled>(ben.engine.findInvite(short))
        dee.ask(link)
        sync(admin, ben, dee)
        assertTrue(dee.state.pendingJoins.isEmpty())
        assertEquals("cancelled", dee.state.joinRefusals.single().reason)
        assertTrue(ben.state.joinRequests.isEmpty())
        assertTrue(ben.titles().none { it.startsWith("You're no longer") }, "leaving is your own doing: no notification")
    }

    @Test
    fun deletingAndBeingRemovedCancelInvitesToo() = runTest {
        val (admin, ben, cal, dee) = listOf("Admin", "Ben", "Cal", "Dee").map { Phone(it) }
        val circle = admin.engine.createCircle("Family")
        join(admin, ben, circle.id)
        val fromBen = ben.engine.createInvite(circle.id)
        val fromAdmin = admin.engine.createInvite(circle.id)
        sync(admin, ben)

        admin.engine.removeMember(circle.id, ben.me)
        sync(admin, ben)
        assertTrue(ben.state.circles.isEmpty())
        cal.ask(fromBen)
        sync(admin, ben, cal)
        assertEquals("cancelled", cal.state.joinRefusals.single().reason)

        admin.engine.deleteCircle(circle.id)
        sync(admin)
        dee.ask(fromAdmin)
        sync(admin, dee)
        assertEquals("cancelled", dee.state.joinRefusals.single().reason)
    }

    @Test
    fun invitesLeftOverFromAnOlderVersionAreRefusedToo() = runTest {
        val admin = Phone("Admin")
        val ben = Phone("Ben")
        val circle = admin.engine.createCircle("Family")
        val link = admin.engine.createInvite(circle.id)
        // As saved by a version that left invites open when their circle went.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val saved = admin.state.copy(circles = emptyList(), invites = admin.state.invites.map { inv: Invite -> inv.copy(cancelled = false) })
        val again = Phone(null, MemoryStore(json.encodeToString(app.opaq.core.model.AppState.serializer(), saved)))
        assertEquals(admin.me, again.me)
        again.engine.housekeeping()
        ben.ask(link)
        sync(again, ben)
        assertEquals("cancelled", ben.state.joinRefusals.single().reason)
        assertTrue(again.state.joinRequests.isEmpty())
        assertTrue(again.heard.isEmpty(), "no notification about a request nobody can approve")
    }

    // Cancelling a join ----------------------------------------------------------------------------

    @Test
    fun aCancelledJoinIgnoresALateApprovalAndCanBeAskedAgain() = runTest {
        val admin = Phone("Admin")
        val ben = Phone("Ben")
        val circle = admin.engine.createCircle("Family")
        val link = admin.engine.createInvite(circle.id)
        ben.ask(link)
        sync(admin, ben)
        ben.engine.cancelJoin(circle.id)
        assertTrue(ben.state.pendingJoins.isEmpty())

        admin.engine.approve(admin.state.joinRequests.single().id)
        sync(admin, ben)
        assertTrue(ben.state.circles.isEmpty(), "approved after they stopped waiting: they don't join")
        assertTrue(ben.heard.isEmpty())

        // Changed their mind: the same link works again, without a second approval.
        clock += 700
        ben.ask(link)
        sync(admin, ben)
        assertEquals(listOf("Family"), ben.state.circles.map { it.name })
        assertTrue(!ben.state.circles.single().confirmed, "nothing is shared until they start sharing")
    }

    // Notifications --------------------------------------------------------------------------------

    @Test
    fun joiningAndBeingRemovedAreNotifiedOnce() = runTest {
        val admin = Phone("Admin")
        val ben = Phone("Ben\u202E\n")
        val circle = admin.engine.createCircle("Family")
        ben.ask(admin.engine.createInvite(circle.id))
        sync(admin, ben)
        assertEquals(listOf(Notice("Someone wants to join Family", "Ben is waiting for you to let them in.")), admin.heard)
        sync(admin, ben)
        assertEquals(1, admin.heard.size)

        admin.engine.approve(admin.state.joinRequests.single().id)
        sync(admin, ben)
        assertEquals(listOf("You're in Family"), ben.titles())

        ben.engine.confirmCircle(circle.id)
        clock += 60
        admin.engine.removeMember(circle.id, ben.me)
        sync(admin, ben)
        assertEquals(listOf("You're in Family", "You're no longer in Family"), ben.titles())

        // Started again, with the relays sending the week's messages once more: nothing new.
        val again = Phone(null, MemoryStore(ben.store.data))
        sync(admin, again)
        assertTrue(again.heard.isEmpty(), "${again.heard}")
    }

    @Test
    fun aDeletedCircleIsNotifiedToEveryoneElse() = runTest {
        val admin = Phone("Admin")
        val ben = Phone("Ben")
        val circle = admin.engine.createCircle("Family")
        join(admin, ben, circle.id)
        admin.heard.clear()
        admin.engine.deleteCircle(circle.id)
        sync(admin, ben)
        assertEquals("Family was deleted", ben.titles().last())
        assertEquals(1, ben.titles().count { it == "Family was deleted" })
        assertTrue(admin.heard.isEmpty(), "the admin did it, so they aren't told")
    }

    @Test
    fun joinRequestsCannotFloodSomeoneWithNotifications() = runTest {
        val admin = Phone("Admin")
        val circle = admin.engine.createCircle("Family")
        val links = (1..2).map { admin.engine.createInvite(circle.id, multiUse = true) }
        links.forEach { link ->
            // More people than either link lets in, each with a key of their own.
            repeat(12) { i ->
                val p = Phone("Person $i")
                p.ask(link)
                net.flush()
            }
        }
        sync(admin)
        assertEquals(20, admin.state.joinRequests.size, "every request the links allow is in the app")
        assertEquals(Engine.MAX_JOIN_NOTICES_PER_HOUR, admin.heard.size)
        assertEquals(1, admin.titles().toSet().size, "one title, so Android and iOS replace rather than stack them")
    }
}
