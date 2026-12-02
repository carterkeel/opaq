package app.opaq.core

import app.opaq.core.crypto.KeyPair
import app.opaq.core.crypto.PlatformCrypto
import app.opaq.core.crypto.hexToBytes
import app.opaq.core.crypto.toBase64Url
import app.opaq.core.crypto.toHex
import app.opaq.core.protocol.InviteData
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.ShortInvite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Short invite links (#195): the link format, the published details, and looking them up. */
class ShortInviteTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val network = FakeRelayNetwork { clock }
    private val clients = mutableMapOf<Engine, FakeRelayNetwork.Client>()

    private class MemoryStore : StateStore {
        var data: String? = null
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    private fun engine(): Engine {
        var client: FakeRelayNetwork.Client? = null
        val e = Engine(MemoryStore(), scope, { clock }, transport = { network.client(it).also { c -> client = c } })
        clients[e] = client!!
        return e
    }

    @AfterTest
    fun tearDown() = scope.cancel()

    /** Looks [short] up on [e], letting the relay deliver while it waits. */
    private suspend fun TestScope.lookUp(e: Engine, short: ShortInvite): InviteLookup {
        val r = async { e.findInvite(short) }
        while (!r.isCompleted) {
            testScheduler.runCurrent()
            network.flush()
            testScheduler.advanceTimeBy(200)
        }
        return r.await()
    }

    private fun randomSecret() = PlatformCrypto.randomBytes(16).toHex()

    // Link format ---------------------------------------------------------------------------------

    @Test
    fun aShortLinkIsShortAndFoundInAnyForm() {
        val inviter = KeyPair.generate()
        val secret = randomSecret()
        val app = InviteLinks.short(secret, inviter.publicHex)
        val web = InviteLinks.webLink(app)
        assertTrue(web.startsWith("https://opaq.me/j#"))
        assertTrue(web.length <= 60, "about 55 characters: ${web.length}")
        val expected = ShortInvite(secret, InviteLinks.fingerprint(inviter.publicHex))
        val payload = web.substringAfter('#')
        for (form in listOf(
            app,
            web,
            "Join my circle \"Family\" on Opaq. Tap the link, or copy this whole message into Opaq under Join a circle:\n\n$web",
            InviteLinks.shareText("Family", app),
            "opaq://j/$payload",
            payload,
            web.replace("#", "%23"),
        )) {
            assertEquals(expected, InviteLinks.decodeShort(form), form)
        }
        // A short link isn't a long one, and the other way round.
        assertNull(InviteLinks.decode(web))
        val long = InviteLinks.encode(
            InviteLinks.signed(inviter, InviteData(k = inviter.publicHex, n = "Mom", r = listOf("wss://nos.lol"), c = "c1", cn = "Family", s = secret, e = clock + 3600)),
        )
        assertNull(InviteLinks.decodeShort(long))
        assertNull(InviteLinks.decodeShort("Not an invite at all"))
        // The same characters with another version byte aren't a short link.
        val otherVersion = (byteArrayOf(2) + secret.hexToBytes() + InviteLinks.fingerprint(inviter.publicHex).hexToBytes()).toBase64Url()
        assertEquals(payload.length, otherVersion.length)
        assertNull(InviteLinks.decodeShort("https://opaq.me/j#$otherVersion"))
    }

    @Test
    fun detailsOpenOnlyForTheRightLinkAndInviter() {
        val inviter = KeyPair.generate()
        val secret = randomSecret()
        val invite = InviteLinks.signed(inviter, InviteData(k = inviter.publicHex, n = "Mom", r = listOf("wss://nos.lol"), c = "c1", cn = "Family", s = secret, e = clock + 3600))
        val event = InviteLinks.detailsEvent(inviter, invite, cancelled = false, now = clock)
        val short = ShortInvite(secret, InviteLinks.fingerprint(inviter.publicHex))
        assertTrue(event.isValid())
        assertTrue(event.pubkey != inviter.publicHex, "a throwaway key signs it, never the inviter's")
        assertEquals(InviteLinks.detailsTag(secret), event.tag("p"))
        assertEquals(invite, InviteLinks.openDetails(event, short)?.invite)

        // Another secret, or another inviter's fingerprint: nothing.
        assertNull(InviteLinks.openDetails(event, ShortInvite(randomSecret(), short.fingerprint)))
        assertNull(InviteLinks.openDetails(event, ShortInvite(secret, InviteLinks.fingerprint(KeyPair.generate().publicHex))))

        // Someone else who saw the link publishes their own details under the same secret: the
        // fingerprint doesn't match their key, so they're refused.
        val mallory = KeyPair.generate()
        val forged = InviteLinks.signed(mallory, invite.copy(k = mallory.publicHex, n = "Mom", x = null))
        assertNull(InviteLinks.openDetails(InviteLinks.detailsEvent(mallory, forged, cancelled = false, now = clock), short))

        // Padded, so names and relays don't show in the size.
        val other = InviteLinks.signed(inviter, invite.copy(n = "A much longer name, Grandma Josephine", cn = "Everyone at the lake house", x = null))
        assertEquals(event.content.length, InviteLinks.detailsEvent(inviter, other, cancelled = false, now = clock).content.length)
    }

    // Engine --------------------------------------------------------------------------------------

    @Test
    fun aShortLinkFindsTheInviteAndTheJoinGoesThrough() = runTest {
        val mom = engine()
        mom.setMyName("Mom")
        val circle = mom.createCircle("Family")
        mom.createInvite(circle.id)
        val invite = mom.state.value.invites.single()
        assertNotNull(invite.details, "default relays in use: the invite gets a short link")
        assertTrue(!invite.detailsOnRelay)
        network.flush()
        assertTrue(mom.state.value.invites.single().detailsOnRelay, "the relay has the details, so the link works")

        val link = InviteLinks.webLink(mom.shortLink(mom.state.value.invites.single())!!)
        val ben = engine()
        ben.setMyName("Ben")
        val found = assertIs<InviteLookup.Found>(lookUp(ben, InviteLinks.decodeShort(link)!!))
        assertEquals(mom.myPubkey, found.invite.k)
        assertEquals("Family", found.invite.cn)
        assertEquals("Mom", found.invite.n)

        // Mom gets a notification to let Ben in.
        val notice = async { mom.notices.first { it.kind == Notice.JOIN } }
        testScheduler.runCurrent()
        ben.acceptInvite(found.invite)
        network.flush()
        assertEquals(listOf(ben.myPubkey), mom.state.value.joinRequests.map { it.pubkey })
        assertEquals("Ben wants to join Family", notice.await().title)

        // The same link can be opened again later.
        assertIs<InviteLookup.Found>(lookUp(ben, InviteLinks.decodeShort(link)!!))
    }

    @Test
    fun opensYourOwnInviteWithoutTheRelays() = runTest {
        val mom = engine()
        val circle = mom.createCircle("Family")
        mom.createInvite(circle.id)
        val short = InviteLinks.decodeShort(mom.shortLink(mom.state.value.invites.single())!!)!!
        assertEquals(mom.myPubkey, assertIs<InviteLookup.Found>(mom.findInvite(short)).invite.k)
    }

    @Test
    fun aCancelledInviteSaysSoStraightAway() = runTest {
        val mom = engine()
        val circle = mom.createCircle("Family")
        mom.createInvite(circle.id)
        network.flush()
        val invite = mom.state.value.invites.single()
        val short = InviteLinks.decodeShort(mom.shortLink(invite)!!)!!
        mom.cancelInvite(invite.secret)
        network.flush()
        val ben = engine()
        assertIs<InviteLookup.Cancelled>(lookUp(ben, short))
    }

    @Test
    fun forgedDetailsUnderTheSameTagAreIgnored() = runTest {
        val mom = engine()
        val secret = randomSecret()
        // Mom never published (say her phone was off), but someone who saw the link did.
        val mallory = KeyPair.generate()
        val forged = InviteLinks.signed(mallory, InviteData(k = mallory.publicHex, n = "Mom", r = listOf("wss://evil.example"), c = "c1", cn = "Family", s = secret, e = clock + 3600))
        network.client { _, _ -> }.publish(InviteLinks.detailsEvent(mallory, forged, cancelled = false, now = clock))
        val ben = engine()
        assertIs<InviteLookup.NotFound>(lookUp(ben, ShortInvite(secret, InviteLinks.fingerprint(mom.myPubkey))))
    }

    @Test
    fun nothingThereAndNoConnectionAreTold() = runTest {
        val ben = engine()
        val short = ShortInvite(randomSecret(), InviteLinks.fingerprint(KeyPair.generate().publicHex))
        assertIs<InviteLookup.NotFound>(lookUp(ben, short))
        clients.getValue(ben).offline()
        assertIs<InviteLookup.Offline>(lookUp(ben, short))
    }

    @Test
    fun offlineWhenMadeTheDetailsGoOutOnceConnected() = runTest {
        val mom = engine()
        val circle = mom.createCircle("Family")
        clients.getValue(mom).offline()
        mom.createInvite(circle.id)
        network.flush()
        assertTrue(!mom.state.value.invites.single().detailsOnRelay, "no connection yet: the invite screen says it's waiting")
        clients.getValue(mom).reconnect()
        network.flush()
        assertTrue(mom.state.value.invites.single().detailsOnRelay)
    }

    @Test
    fun onlyYourOwnRelaysMeansALongLink() = runTest {
        val mom = engine()
        mom.setRelays(listOf("wss://relay.my-own.example"))
        val circle = mom.createCircle("Family")
        val long = mom.createInvite(circle.id)
        assertNotNull(InviteLinks.decode(long))
        val invite = mom.state.value.invites.single()
        assertNull(invite.details, "nothing is published to relays they didn't choose")
        assertNull(mom.shortLink(invite))
        assertTrue(network.published.none { it.tag("p") == InviteLinks.detailsTag(invite.secret) })
    }
}
