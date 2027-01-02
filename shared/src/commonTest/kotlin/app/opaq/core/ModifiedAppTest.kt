package app.opaq.core

import app.opaq.core.crypto.KeyPair
import app.opaq.core.crypto.hexToBytes
import app.opaq.core.crypto.toBase64
import app.opaq.core.crypto.toHex
import app.opaq.core.model.Circle
import app.opaq.core.model.Member
import app.opaq.core.model.MemberLocation
import app.opaq.core.model.Point
import app.opaq.core.nostr.Kinds
import app.opaq.core.protocol.Body
import app.opaq.core.protocol.CircleCrypto
import app.opaq.core.protocol.DirectMessages
import app.opaq.core.protocol.InviteData
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.LeftBody
import app.opaq.core.protocol.RosterBody
import app.opaq.core.protocol.JoinRequestBody
import app.opaq.core.protocol.LocationBody
import app.opaq.core.protocol.LocationRequestBody
import app.opaq.core.protocol.ProfileBody
import app.opaq.core.protocol.Roster2Body
import app.opaq.core.protocol.RosterAckBody
import app.opaq.core.protocol.RosterCircle
import app.opaq.core.protocol.RosterRequestBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What someone running a modified copy of the app can do to the rest of a circle. Each test sends
 * what a modified app could send (signed with that person's real keys, or with throwaway keys) and
 * states what the other phones should do about it. Each also checks that the forged message really
 * arrived, so a test can't pass just because nothing was delivered.
 */
class ModifiedAppTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class MemoryStore(var data: String? = null, var saves: Int = 0) : StateStore {
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) {
            this.data = data
            saves++
        }
    }

    private inner class Phone(name: String) {
        lateinit var client: FakeRelayNetwork.Client
        val store = MemoryStore()
        val engine = Engine(store, scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } }, historyFiles = MemoryHistoryFiles())
        val me get() = engine.myPubkey
        val keys get() = KeyPair(engine.state.value.identitySecretHex.hexToBytes())

        init {
            kotlinx.coroutines.runBlocking { engine.setMyName(name) }
        }

        fun circle(id: String) = engine.state.value.circles.firstOrNull { it.id == id }
        fun locationOf(circleId: String, pubkey: String) = engine.state.value.locations[circleId]?.get(pubkey)
        fun sealedSent() = client.published.count { it.kind == Kinds.SEALED_DIRECT }
    }

    private suspend fun sync(vararg phones: Phone) {
        repeat(3) {
            phones.forEach { it.engine.housekeeping() }
            net.flush()
        }
    }

    private fun loc(lat: Double) = MemberLocation(lat = lat, lon = -87.6, accuracy = 5f, time = clock)

    private suspend fun circleWith(admin: Phone, vararg joiners: Phone): String {
        val c = admin.engine.createCircle("Family")
        sync(admin, *joiners)
        joiners.forEach { j ->
            val link = admin.engine.createInvite(c.id)
            j.engine.acceptInvite(InviteLinks.decode(link)!!, scannedInPerson = true)
            sync(admin, *joiners)
            admin.engine.approve(admin.engine.state.value.joinRequests.single { it.pubkey == j.me }.id)
            sync(admin, *joiners)
            j.engine.confirmCircle(c.id)
            sync(admin, *joiners)
        }
        return c.id
    }

    /**
     * A sealed message from [from]'s modified app to [to]'s inbox in the circle, signed by [signer].
     * Returns the event's id.
     */
    private suspend fun deliver(from: Phone, to: Phone, circleId: String, body: Body, signer: KeyPair = from.keys): String {
        val ctl = from.circle(circleId)!!.ctlKeyHex!!.hexToBytes()
        val inbox = CircleCrypto.inbox(ctl, to.me, CircleCrypto.day(clock))
        val event = DirectMessages.seal(signer, to.me, body, clock, inbox)
        from.client.publish(event, true)
        net.flush()
        return event.id
    }

    /** A location update built by [p]'s modified app: any content, signed exactly as the real app signs. */
    private suspend fun publishAs(p: Phone, circleId: String, location: MemberLocation, seq: Long) {
        val c = p.circle(circleId)!!
        val keys = p.keys
        val dayKey = CircleCrypto.keyForDay(c.keyHex.hexToBytes(), c.keyDay, c.id, c.epoch, CircleCrypto.day(clock))!!
        val publisher = CircleCrypto.memberPublisher(keys.secret, c.id, c.epoch, CircleCrypto.slot(clock))
        val body = LocationBody(p.me, clock, c.id, c.epoch, location, pub = publisher.publicHex, seq = seq)
        p.client.publish(CircleCrypto.sealLocation(keys, dayKey, c.epoch, body, publisher, clock), true)
        net.flush()
    }

    /** A profile built by [p]'s modified app. */
    private suspend fun publishProfileAs(p: Phone, circleId: String, name: String, photo: String? = null) {
        val c = p.circle(circleId)!!
        val keys = p.keys
        val publisher = CircleCrypto.memberProfilePublisher(keys.secret, c.id, c.epoch)
        val body = ProfileBody(p.me, clock, name, null, photo, pub = publisher.publicHex)
        p.client.publish(CircleCrypto.sealProfileV2(keys, c.ctlKeyHex!!.hexToBytes(), c.epoch, body, publisher, clock), true)
        net.flush()
    }

    private fun rosterOf(c: Circle, day: Long = CircleCrypto.day(clock)) = RosterCircle(
        c.id, c.name, CircleCrypto.keyForDay(c.keyHex.hexToBytes(), c.keyDay, c.id, c.epoch, day)!!.toHex(), c.epoch,
        c.adminPubkey, c.members, v = 2, day = day, ctl = c.ctlKeyHex,
    )

    private fun fakeMembers(n: Int, tag: String) = List(n) { Member(KeyPair.generate().publicHex, "Fake $tag$it") }

    // ---------------------------------------------------------------------------------------------
    // Anyone holding an invite link
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aStrangerWithAnInviteLinkCanOnlyAskToJoin() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        val invite = InviteLinks.decode(a.engine.createInvite(id))!!
        sync(a)
        val x = net.client { _, _ -> }
        // Check: a join request sent this way does reach the admin.
        val joiner = KeyPair.generate()
        x.publish(DirectMessages.seal(joiner, invite.k, JoinRequestBody(joiner.publicHex, clock, id, invite.s, "Xan"), clock, InviteLinks.inbox(invite.s)))
        net.flush()
        assertTrue(a.engine.state.value.joinRequests.any { it.pubkey == joiner.publicHex }, "the invite inbox works")

        val before = a.sealedSent()
        repeat(30) {
            clock += 1
            val k = KeyPair.generate()
            x.publish(DirectMessages.seal(k, invite.k, RosterRequestBody(k.publicHex, clock, id, 0), clock, InviteLinks.inbox(invite.s)))
            net.flush()
        }
        // Nothing but a join request is read from an invite's inbox (#202).
        val replies = a.sealedSent() - before
        assertEquals(0, replies, "30 roster requests through the invite link made the admin's phone send $replies messages in 30 seconds")
    }

    // ---------------------------------------------------------------------------------------------
    // Any member (everyone can invite and approve)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aMemberCantPushTheCirclePastTheMemberLimit() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val c = Phone("Cal")
        val id = circleWith(a, b, c)
        // Each roster stays within the limit on its own; together they add 300 people.
        repeat(2) { round ->
            clock += 1
            val rc = rosterOf(b.circle(id)!!)
            val roster = rc.copy(members = rc.members + fakeMembers(150, "$round-"))
            deliver(b, a, id, Roster2Body(b.me, clock, roster))
            deliver(b, c, id, Roster2Body(b.me, clock, roster))
        }
        val size = a.circle(id)!!.members.size
        assertTrue(size > 3, "check: the member's rosters arrived")
        // The admin makes a change; everyone should follow it.
        clock += 1
        a.engine.transferAdmin(id, c.me)
        net.flush()
        assertEquals(
            c.me, c.circle(id)!!.adminPubkey,
            "the admin's member list grew to $size (limit ${Engine.MAX_MEMBERS}), and Cal's phone refused the admin's next roster",
        )
    }

    @Test
    fun aMemberCantRenameTheCircle() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val c = Phone("Cal")
        val id = circleWith(a, b, c)
        clock += 1
        val added = fakeMembers(1, "")
        val rc = rosterOf(b.circle(id)!!)
        deliver(b, c, id, Roster2Body(b.me, clock, rc.copy(name = "Renamed by Ben", members = rc.members + added)))
        assertTrue(c.circle(id)!!.members.any { it.pubkey == added.single().pubkey }, "check: the member's roster arrived")
        assertEquals("Family", c.circle(id)!!.name, "a member's roster renamed the circle on Cal's phone")
    }

    @Test
    fun aMembersRosterCanOnlyAddPeople() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val c = Phone("Cal")
        val id = circleWith(a, b, c)
        clock += 1
        val rc = rosterOf(b.circle(id)!!)
        // Drop Cal and make Ben the admin: neither sticks on Ana's phone.
        deliver(b, a, id, Roster2Body(b.me, clock, rc.copy(admin = b.me)))
        assertEquals(a.me, a.circle(id)!!.adminPubkey)
        deliver(b, a, id, Roster2Body(b.me, clock + 1, rc.copy(members = rc.members.filterNot { it.pubkey == c.me })))
        assertTrue(a.circle(id)!!.members.any { it.pubkey == c.me }, "a member can't remove anyone")
        // A new key from a member isn't taken either.
        deliver(b, a, id, Roster2Body(b.me, clock + 2, rc.copy(epoch = rc.epoch + 1, key = KeyPair.generate().secret.toHex(), ctl = KeyPair.generate().secret.toHex())))
        assertEquals(rc.epoch, a.circle(id)!!.epoch)
    }

    // ---------------------------------------------------------------------------------------------
    // A normal member
    // ---------------------------------------------------------------------------------------------

    @Test
    fun askingForTheRosterAndAcknowledgingItInTurnDoesntMakeTheAdminResendItEachTime() = runTest {
        val a = Phone("Ana"); val c = Phone("Cal")
        val id = circleWith(a, c)
        val epoch = c.circle(id)!!.epoch
        val before = a.sealedSent()
        repeat(10) {
            clock += 1
            deliver(c, a, id, RosterRequestBody(c.me, clock, id, epoch))
            deliver(c, a, id, RosterAckBody(c.me, clock, id, epoch))
        }
        val resent = a.sealedSent() - before
        assertTrue(resent >= 1, "check: the requests arrived")
        assertTrue(resent <= 2, "10 requests in 10 seconds, each followed by an acknowledgement, made the admin's phone resend the roster $resent times")
    }

    @Test
    fun aMemberUsingThrowawayKeysGetsAtMostTwentyRepliesAnHour() = runTest {
        val a = Phone("Ana"); val c = Phone("Cal")
        val id = circleWith(a, c)
        val before = a.sealedSent()
        repeat(30) {
            clock += 1
            val k = KeyPair.generate()
            deliver(c, a, id, RosterRequestBody(k.publicHex, clock, id, 0), signer = k)
        }
        val replies = a.sealedSent() - before
        assertTrue(replies >= 1, "check: the requests arrived")
        assertTrue(replies <= 20, "30 roster requests under throwaway keys made the admin's phone send $replies removal notices in 30 seconds")
    }

    @Test
    fun aLocationRequestFromAnOlderVersionIsIgnored() = runTest {
        // Asking for someone's location was removed. A request from an older version (or a modified
        // app) is read and dropped: the phone sends nothing because of it.
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        a.engine.publishLocation(loc(41.0))
        net.flush()
        clock += 10 * 60
        val before = a.client.published.size
        val request = deliver(b, a, id, LocationRequestBody(b.me, clock, id))
        assertTrue(request in a.engine.state.value.seenEventIds, "check: the request arrived")
        assertEquals(before, a.client.published.size, "Ana's phone sent something because of a location request")
    }

    @Test
    fun namesLoseControlAndTextDirectionCharacters() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        // Right-to-left override, zero-width space and a line break.
        publishProfileAs(b, id, "Ana‮​\nx")
        val name = a.engine.state.value.profiles[b.me]!!.name
        assertTrue(name.startsWith("Ana"), "check: the profile arrived")
        assertTrue(
            name.none { it.isISOControl() || it.category == CharCategory.FORMAT },
            "Ben's name was stored with hidden characters: ${name.map { it.code.toString(16) }}",
        )
    }

    @Test
    fun aStatusOnlyCarriesTheValuesTheAppSends() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        publishAs(b, id, loc(41.0).copy(status = "Call me on 555 0100 now"), seq = clock * 1000)
        val got = a.locationOf(id, b.me)
        assertEquals(41.0, got?.lat, "check: the update arrived")
        assertTrue(got!!.status in setOf(null, MemberLocation.PAUSED, "low battery"), "Ana's phone keeps the status \"${got.status}\" to show as Offline (…)")
    }

    @Test
    fun anUpdateLargerThanAnyRealOneIsDropped() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        val path = List(400) { Point(41.0 + it * 1e-4, -87.6, clock - it) }
        publishAs(b, id, loc(41.0).copy(points = path), seq = clock * 1000)
        val kept = a.locationOf(id, b.me)
        // Check: an ordinary update by the same route arrives.
        clock += 10
        publishAs(b, id, loc(42.0), seq = clock * 1000)
        assertEquals(42.0, a.locationOf(id, b.me)?.lat, "check: updates arrive")
        assertNull(kept, "Ana's phone kept an update with ${kept?.points?.size} path points")
    }

    @Test
    fun coordinatesOutsideTheWorldAreDropped() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        publishAs(b, id, MemberLocation(lat = 1000.0, lon = 5000.0, accuracy = -5f, speed = 1e30f, time = clock), seq = clock * 1000)
        val kept = a.locationOf(id, b.me)
        clock += 10
        publishAs(b, id, loc(42.0), seq = clock * 1000)
        assertEquals(42.0, a.locationOf(id, b.me)?.lat, "check: updates arrive")
        assertNull(kept, "Ana's phone kept lat ${kept?.lat}, lon ${kept?.lon}, accuracy ${kept?.accuracy}, speed ${kept?.speed}")
    }

    @Test
    fun aFloodOfUpdatesDoesntSaveTheWholeStateEachTime() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        val before = a.store.saves
        repeat(60) { i ->
            clock += 1
            publishAs(b, id, loc(41.0 + i * 1e-4), seq = clock * 1000)
        }
        assertNotNull(a.locationOf(id, b.me), "check: the updates arrived")
        val saves = a.store.saves - before
        assertTrue(saves <= 12, "60 updates in 60 seconds made Ana's phone save its whole state $saves times")
        // The newest location is still written once the wait is over (real time: the engine's own timer).
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(Engine.LOCATION_SAVE_MILLIS + 1_000) }
        assertTrue(a.store.saves > before, "the received locations were never saved")
        val saved = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(app.opaq.core.model.AppState.serializer(), a.store.data!!)
        assertEquals(a.locationOf(id, b.me), saved.locations[id]?.get(b.me))
    }

    @Test
    fun cleaningKeepsEmojiAndHonestUpdates() {
        // Names: emoji sequences keep their joiners; a joiner on its own between letters goes.
        assertEquals("👩‍👩‍👧 Mom", cleanName("👩‍👩‍👧 Mom"))
        assertEquals("❤️‍🔥", cleanName("❤️‍🔥"))
        assertEquals("AnaB", cleanName("Ana‍B"))
        assertEquals("Ana", cleanName("  Ana\n"))
        // Updates: what the apps send is kept as it is...
        val real = MemberLocation(41.0, -87.6, 12f, speed = 13.4f, heading = 359.5f, activity = app.opaq.core.model.Activity.DRIVING,
            battery = 4, time = clock, points = List(6) { Point(41.0, -87.6 + it * 1e-4, clock - it) }, status = MemberLocation.LOW_BATTERY)
        assertEquals(real, plausibleLocation(real))
        val city = app.opaq.core.model.LocationPrecision.apply(real, app.opaq.core.model.Precision.CITY)
        assertEquals(city, plausibleLocation(city))
        // ...and an impossible speed is left out without losing the position.
        assertEquals(real.copy(speed = null), plausibleLocation(real.copy(speed = 1e30f)))
    }

    @Test
    fun aPhotoClaimingAHugePictureIsDropped() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        publishProfileAs(b, id, "Ben", photo = SamplePhotos.ios.toBase64())
        assertEquals(SamplePhotos.ios.toBase64(), a.engine.state.value.profiles[b.me]?.photo, "check: a real photo is kept")
        clock += 10
        // A few hundred bytes that say 20,000 px square: the decoder would set aside 1.6 GB for it.
        publishProfileAs(b, id, "Ben2", photo = SamplePhotos.claiming(SamplePhotos.ios, 20_000, 20_000).toBase64())
        val profile = a.engine.state.value.profiles[b.me]!!
        assertEquals("Ben2", profile.name, "check: the profile arrived")
        assertNull(profile.photo, "Ana's phone kept a photo that claims to be 20,000 px square")
    }

    @Test
    fun aPhotoThatIsntAJpegIsDropped() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        clock += 10
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(2000) { (it * 31).toByte() }
        publishProfileAs(b, id, "Ben2", photo = png.toBase64())
        val profile = a.engine.state.value.profiles[b.me]!!
        assertEquals("Ben2", profile.name, "check: the profile arrived")
        assertNull(profile.photo, "Ana's phone kept a photo that isn't a JPEG and will hand it to the image decoder")
    }

    // ---------------------------------------------------------------------------------------------
    // Protocol versions, joining rosters and leave notices
    // ---------------------------------------------------------------------------------------------

    /** Mallory's invite, accepted by [joiner]; returns the invite. */
    private suspend fun malloryInvite(mallory: KeyPair, joiner: Phone, circleId: String): InviteData {
        val invite = InviteLinks.signed(mallory, InviteData(k = mallory.publicHex, n = "Mallory", r = emptyList(), c = circleId, cn = "Trap", s = "ab".repeat(16), e = clock + 3600))
        joiner.engine.acceptInvite(invite, codesMatch = true)
        net.flush()
        return invite
    }

    private suspend fun sendToJoin(mallory: KeyPair, joiner: Phone, invite: InviteData, body: Body) {
        net.client { _, _ -> }.publish(DirectMessages.seal(mallory, joiner.me, body, clock, InviteLinks.inbox(invite.s)))
        net.flush()
    }

    @Test
    fun anInviterCantStartACircleOnV1OrMakeTheJoinerItsAdmin() = runTest {
        val ben = Phone("Ben")
        val mallory = KeyPair.generate()
        val id = "c".repeat(32)
        val invite = malloryInvite(mallory, ben, id)
        val members = listOf(Member(mallory.publicHex, "Mallory"), Member(ben.me, "Ben"))
        val key = KeyPair.generate().secret.toHex()
        val ctl = KeyPair.generate().secret.toHex()
        val day = CircleCrypto.day(clock)

        clock += 1
        sendToJoin(mallory, ben, invite, RosterBody(mallory.publicHex, clock, RosterCircle(id, "Trap", key, 1, mallory.publicHex, members)))
        assertNull(ben.circle(id), "a v1 roster doesn't start a circle")

        clock += 1
        sendToJoin(mallory, ben, invite, Roster2Body(mallory.publicHex, clock, RosterCircle(id, "Trap", key, 1, ben.me, members, v = 2, day = day, ctl = ctl)))
        assertNull(ben.circle(id), "a joining roster can't make the joiner the admin")

        // Check: a proper roster from the inviter is taken.
        clock += 1
        sendToJoin(mallory, ben, invite, Roster2Body(mallory.publicHex, clock, RosterCircle(id, "Trap", key, 1, mallory.publicHex, members, v = 2, day = day, ctl = ctl)))
        assertNotNull(ben.circle(id))
        assertEquals(mallory.publicHex, ben.circle(id)!!.adminPubkey)
    }

    @Test
    fun anAdminCantTakeAV2CircleBackToV1() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        val c = a.circle(id)!!
        clock += 1
        val v1 = RosterCircle(c.id, c.name, KeyPair.generate().secret.toHex(), c.epoch + 1, a.me, c.members)
        deliver(a, b, id, RosterBody(a.me, clock, v1))
        assertEquals(2, b.circle(id)!!.version)
        assertEquals(c.epoch, b.circle(id)!!.epoch, "the v1 roster was ignored")
    }

    @Test
    fun anOldOrUnaddressedLeaveNoticeDoesNotRemoveAnyone() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        val epoch = a.circle(id)!!.epoch
        clock += 60
        deliver(b, a, id, LeftBody(b.me, clock, id))
        assertTrue(a.circle(id)!!.members.any { it.pubkey == b.me }, "a notice naming no recipient or key is ignored")
        deliver(b, a, id, LeftBody(b.me, clock, id, to = a.me, epoch = epoch - 1))
        assertTrue(a.circle(id)!!.members.any { it.pubkey == b.me }, "a notice for an older key is ignored")
        deliver(b, a, id, LeftBody(b.me, clock, id, to = a.me, epoch = epoch))
        assertTrue(a.circle(id)!!.members.none { it.pubkey == b.me }, "check: a current one removes them")
    }
}
