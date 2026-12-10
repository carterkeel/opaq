package app.opaq.core

import app.opaq.core.crypto.KeyPair
import app.opaq.core.crypto.hexToBytes
import app.opaq.core.model.MemberLocation
import app.opaq.core.protocol.CircleCrypto
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.ProfileBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A phone that sends nothing for two weeks is removed from its circle by the admin's phone, with a
 * new key, so nothing the silent phone (or a modified app on it) does can keep it in.
 */
class OfflineRemovalTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class MemoryStore(var data: String? = null) : StateStore {
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    private inner class Phone(name: String) {
        lateinit var client: FakeRelayNetwork.Client
        val engine = Engine(MemoryStore(), scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } }, historyFiles = MemoryHistoryFiles())
        val me get() = engine.myPubkey

        init {
            kotlinx.coroutines.runBlocking { engine.setMyName(name) }
        }

        fun circle(id: String) = engine.state.value.circles.firstOrNull { it.id == id }
        fun memberIds(id: String) = circle(id)?.members?.map { it.pubkey }.orEmpty()
    }

    private suspend fun sync(vararg phones: Phone) {
        repeat(3) {
            phones.forEach { it.engine.housekeeping() }
            net.flush()
        }
    }

    /** Lets [hours] pass in 6-hour steps, with only [running] phones doing their periodic work. */
    private suspend fun pass(hours: Int, vararg running: Phone) {
        repeat(hours / 6) {
            clock += 6 * 3600
            sync(*running)
        }
    }

    private suspend fun circleWith(admin: Phone, vararg joiners: Phone): String {
        val c = admin.engine.createCircle("Family")
        sync(admin, *joiners)
        joiners.forEach { j ->
            val link = admin.engine.createInvite(c.id)
            j.engine.acceptInvite(InviteLinks.decode(link)!!, scannedInPerson = true)
            sync(admin, *joiners)
            val req = admin.engine.state.value.joinRequests.single { it.pubkey == j.me }
            admin.engine.approve(req.id)
            sync(admin, *joiners)
            j.engine.confirmCircle(c.id)
            sync(admin, *joiners)
        }
        return c.id
    }

    @Test
    fun aPhoneSilentForTwoWeeksIsRemovedAndLosesTheKey() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val c = Phone("Cal")
        val id = circleWith(a, b, c)
        c.client.offline()

        pass(13 * 24, a, b)
        assertTrue(c.me in a.memberIds(id), "still in after 13 days")

        pass(2 * 24, a, b)
        assertTrue(c.me !in a.memberIds(id), "out after 14 days")
        assertTrue(c.me !in b.memberIds(id), "everyone else hears about it")
        assertTrue(b.me in a.memberIds(id), "someone who kept checking in stays")
        assertNotEquals(a.circle(id)!!.keyHex, c.circle(id)!!.keyHex, "the silent phone never gets the new key")

        // When it comes back it's told it's out, whatever it does.
        c.client.reconnect()
        sync(a, b, c)
        pass(24, a, b, c)
        assertNull(c.circle(id))
        b.engine.publishLocation(MemberLocation(lat = 41.0, lon = -87.6, accuracy = 5f, time = clock))
        net.flush()
        assertNull(c.engine.state.value.locations[id]?.get(b.me))
    }

    @Test
    fun aPausedPhoneThatIsStillRunningStays() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        b.engine.publishLocation(MemberLocation(lat = 41.0, lon = -87.6, accuracy = 5f, time = clock))
        net.flush()
        b.engine.setSharing(false)
        net.flush()
        pass(20 * 24, a, b)
        assertTrue(b.me in a.memberIds(id), "pausing isn't the same as being offline")
        assertEquals(MemberLocation.PAUSED, a.engine.state.value.locations[id]?.get(b.me)?.status)
    }

    @Test
    fun anAdminWhosePhoneWasOffDoesntRemoveEveryoneOnReturn() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        a.client.offline()
        pass(16 * 24, b)
        a.client.reconnect()
        sync(a, b)
        pass(24, a, b)
        assertTrue(b.me in a.memberIds(id), "the admin being away doesn't count against Ben")
        assertNotNull(b.circle(id))
    }

    @Test
    fun aMemberLetBackInStartsAgain() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        b.client.offline()
        pass(15 * 24, a)
        assertTrue(b.me !in a.memberIds(id))
        b.client.reconnect()
        pass(24, a, b)
        assertNull(b.circle(id))

        val link = a.engine.createInvite(id)
        b.engine.acceptInvite(InviteLinks.decode(link)!!, scannedInPerson = true)
        sync(a, b)
        a.engine.approve(a.engine.state.value.joinRequests.single { it.pubkey == b.me }.id)
        sync(a, b)
        b.engine.confirmCircle(id)
        sync(a, b)
        pass(24, a, b)
        assertTrue(b.me in a.memberIds(id), "not thrown out again for the old silence")
    }

    @Test
    fun aModifiedAppCantStayInWithCheckInsDatedInTheFuture() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        // Before going dark, Ben's modified app publishes a profile dated a year ahead, which relays
        // would keep sending to the admin whenever it subscribes again.
        val secret = b.engine.state.value.identitySecretHex.hexToBytes()
        val circle = b.circle(id)!!
        val publisher = CircleCrypto.memberProfilePublisher(secret, id, circle.epoch)
        val body = ProfileBody(b.me, clock, "Ben", pub = publisher.publicHex)
        b.client.publish(CircleCrypto.sealProfileV2(KeyPair(secret), circle.ctlKeyHex!!.hexToBytes(), circle.epoch, body, publisher, clock + 365 * 24 * 3600), true, emptyList())
        net.flush()
        b.client.offline()
        pass(15 * 24, a)
        assertTrue(b.me !in a.memberIds(id), "a future date doesn't count as checking in")
    }
}
