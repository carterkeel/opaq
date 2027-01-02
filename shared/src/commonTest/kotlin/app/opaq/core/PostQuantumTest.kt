package app.opaq.core

import app.opaq.core.crypto.KeyPair
import app.opaq.core.crypto.MlKem
import app.opaq.core.crypto.MlKemSizes
import app.opaq.core.crypto.PlatformCrypto
import app.opaq.core.crypto.fromBase64Url
import app.opaq.core.crypto.hexToBytes
import app.opaq.core.crypto.toBase64Url
import app.opaq.core.crypto.toHex
import app.opaq.core.model.MemberLocation
import app.opaq.core.nostr.Event
import app.opaq.core.nostr.Kinds
import app.opaq.core.protocol.Backups
import app.opaq.core.protocol.DirectMessages
import app.opaq.core.protocol.InviteLinks
import app.opaq.core.protocol.JoinRequestBody
import app.opaq.core.protocol.LeftBody
import app.opaq.core.protocol.ProfileBody
import app.opaq.core.protocol.Roster2Body
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Post-quantum sealed DMs: ML-KEM-768 itself, the hybrid seal, and circles moving onto it, including
 * phones that can't use ML-KEM (iOS before 26) and a recorded-traffic attacker who later breaks secp256k1.
 */
class PostQuantumTest {
    // ---------------------------------------------------------------------------------------------
    // ML-KEM-768
    // ---------------------------------------------------------------------------------------------

    private val seed = ByteArray(MlKemSizes.SEED) { it.toByte() }

    @Test
    fun mlKemMatchesAnotherFips203Implementation() {
        // Made with Go's crypto/mlkem (FIPS 203) from the seed 00 01 02 … 3f (d || z).
        val pub = MlKem.publicKey(seed)
        assertEquals(MlKemSizes.PUBLIC_KEY, pub.size)
        assertEquals("0b7934c83125c788995e2ba6bd761e33046b3e40571be53e023309a29f398cc9", PlatformCrypto.sha256(pub).toHex())
        val ct = "b0c89275c79b8675a39e1171e58219b4a9a7fc5815b68d1949d548518138d777deef041dc5b367af03ba7e5fdbbd252c4755bfe2156756eccf1e51d40d48910cb253f44d855177b338114fde9cf2117de3221acf3810022738ca78a772365b386ff63a914276617e0b1366e70a1d597a9fb9016d5e0c096f75f033eaf784bd3bf91fe2b9ae1de3348cc82e602133200ab00f4acdcec162c87f981f4ad354bc3907c9deb34c3df096eebdc4d6188cab8cadaab7b593c967ec1212b22d5168ffcd33213ed4a58d8e9a20004c4f86d9b0e7169ac2efaf65b17ef40280616f4fcf56e5139249b0d4e901d9e1c777dea8f1e0fc9e87e4cf4f88919217ae83095b860a60534c5e00ed1960d0577d6ca377304c6b840bcdc14ba67b35bcd46b5b836da0687c2082e4382ba74de755fbe1aca043fab3b40bbb7e7c66d95c557ab432b5c2d1a6a747cc08cabfb5d790200261f3937ef283e9b6e22b4d326277d8c1b682c2e15a11a4b77e915ea2dae414590c15916d1846872787a2798417845da5bba37dc1cfbe7f4e1cc16bf6ce78821f7b77797be80900d339efd584dd8663ca5a3f1283db57bcff8eef176d0a0c1d525de41eda964703b81880e4707cdc9a6b64e0d72f715f3a615b0b88fcc52d5a06fc158eaa12defc34e3a49794bd44b980c10deb51ca3ed97bc120da5ad26c43c4c4e50bc1b9554cd72534d4d6fdfdaa2308da2db430ece934766ffdc586a13756087d5d1e7cc45f0d713f4ee39694b68c871e797b564a5d34877990652e823056bfeb613dfeb3012dea9cd389323a7204612c04dd46d82f55402f345a4e8d01c30cdd00efb9d7e36b4a96dcbec37885f464915e78c1540d93497838b266c362ab8e388f238623de02b771dacc1c06979878bb84328c55e0c6719dab02e8b8cf8ee02b015e45d2b6a1a469498d712b574dcbac82ee4a8ea8473495a9bd18c1883f93113d6b96ee774f21d46ddad772b8105a44e622e514d4d13261676962b804ea3a78c81d1ae244ffe258d5688ff1cb70248a9fbcd46d349f45d9c315b51dbafb24d5c5402c80a9edb495eb0c14bd413130e73edc257c0d84e104f3baf0b9f7b4ca7d3e3c82ae8be0cbaec5b4deb316221b667edf6e2d387b45a20729692c1d2eba0c8822b2b504f2de4d3466f2375c0f2519506346b0c1d8ad2f76ec93db23c34caa6f1394440ac5ba7c3a9f571d52c0e1dabe0f5743f87ab1e7fe7a15759bc25cd5f8a76192556aa49e7d608b474a28f4694c1515339a87f3bb8b0ea85b01446cf8c38e0d6897d6d0ba5cb3c691f93d8ac011555e6e240d1c90f2604bc75a029d2a317ea13376ed5ea2b8b1fa0ec3a944b5a4d6a6cba8f1d562e3e7df2671c3c8d0e2a6e861aa0a6c917f1246a9dc447a9084ee3e5e4ce240ac553c283e37f1746f1316a5cd5898b917889e1451f13a998cd093e11cf965b2ec7e9c77dbb284cb7e564e0287cd867cbc57de6e97d5c14e9af58d1d60cfc196f306c673945be1a58eda7122247b6aeeebd59112ff993c249eee".hexToBytes()
        assertEquals("b2c6d0d76329ee5658e8328ac9aafd66c48520ce6a149f5b428d82d264e033e0", MlKem.decapsulate(seed, ct).toHex())
    }

    @Test
    fun mlKemRoundTrips() {
        val pub = MlKem.publicKey(seed)
        val out = MlKem.encapsulate(pub)
        assertEquals(MlKemSizes.CIPHERTEXT, out.ciphertext.size)
        assertContentEquals(out.sharedSecret, MlKem.decapsulate(seed, out.ciphertext))
        // Another key gets a different (implicitly rejected) secret.
        val other = ByteArray(MlKemSizes.SEED) { 7 }
        assertFalse(out.sharedSecret.contentEquals(MlKem.decapsulate(other, out.ciphertext)))
    }

    // ---------------------------------------------------------------------------------------------
    // The hybrid seal
    // ---------------------------------------------------------------------------------------------

    private val sender = KeyPair.generate()
    private val recipient = KeyPair.generate()
    private val body = LeftBody(sender.publicHex, 1_700_000_000, "circle")

    private fun flags(e: Event): Int = e.content.removePrefix("q3:").substringBefore(':').fromBase64Url()[0].toInt()

    @Test
    fun hybridSealOpensOnlyWithTheMlKemKey() {
        val e = DirectMessages.seal(sender, recipient.publicHex, body, 1_700_000_000, recipientKem = MlKem.publicKey(seed))
        assertTrue(e.content.startsWith("q3:"))
        assertEquals(1, flags(e))
        assertEquals(body, DirectMessages.open(recipient, e, kemSeed = seed))
        // Someone who later recovers the recipient's secp256k1 key (a quantum computer) still can't read it.
        assertNull(DirectMessages.open(recipient, e))
        assertNull(DirectMessages.open(recipient, e, kemSeed = ByteArray(MlKemSizes.SEED) { 9 }))
        // Nor can someone with the ML-KEM key but not the secp256k1 key: both are needed.
        assertNull(DirectMessages.open(KeyPair.generate(), e, kemSeed = seed))
    }

    @Test
    fun inviteSecretSealNeedsTheSecret() {
        val secret = PlatformCrypto.randomBytes(16)
        val e = DirectMessages.seal(sender, recipient.publicHex, body, 1_700_000_000, inviteSecret = secret)
        assertEquals(2, flags(e))
        assertEquals(body, DirectMessages.open(recipient, e, inviteSecret = secret))
        assertNull(DirectMessages.open(recipient, e))
        assertNull(DirectMessages.open(recipient, e, inviteSecret = PlatformCrypto.randomBytes(16)))
        val both = DirectMessages.seal(sender, recipient.publicHex, body, 1_700_000_000, recipientKem = MlKem.publicKey(seed), inviteSecret = secret)
        assertEquals(3, flags(both))
        assertEquals(body, DirectMessages.open(recipient, both, kemSeed = seed, inviteSecret = secret))
        assertNull(DirectMessages.open(recipient, both, kemSeed = seed))
    }

    @Test
    fun alteredHybridMessagesDontOpen() {
        val e = DirectMessages.seal(sender, recipient.publicHex, body, 1_700_000_000, recipientKem = MlKem.publicKey(seed))
        val header = e.content.removePrefix("q3:").substringBefore(':')
        // Claiming no ML-KEM (dropping the ciphertext) or changing a byte of it both fail.
        val downgraded = e.content.replace(header, "Ag")
        assertNull(DirectMessages.open(recipient, e.copy(content = downgraded), kemSeed = seed, inviteSecret = ByteArray(16)))
        val flipped = header.substring(0, 10) + (if (header[10] == 'A') 'B' else 'A') + header.substring(11)
        assertNull(DirectMessages.open(recipient, e.copy(content = e.content.replace(header, flipped)), kemSeed = seed))
    }

    @Test
    fun plainSealStillWorksForPhonesWithoutMlKem() {
        val e = DirectMessages.seal(sender, recipient.publicHex, body, 1_700_000_000)
        assertFalse(e.content.startsWith("q3:"))
        assertEquals(body, DirectMessages.open(recipient, e, kemSeed = seed))
    }

    // ---------------------------------------------------------------------------------------------
    // Circles on the hybrid seal
    // ---------------------------------------------------------------------------------------------

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var clock = 1_763_000_000L
    private val net = FakeRelayNetwork { clock }

    @AfterTest
    fun tearDown() = scope.cancel()

    private class MemoryStore(var data: String? = null) : StateStore {
        override fun read(): StoredState = data?.let { StoredState.Found(it) } ?: StoredState.Missing
        override fun save(data: String) { this.data = data }
    }

    /** A phone; [pq] false stands in for one that can't use ML-KEM (an iPhone before iOS 26). */
    private inner class Phone(name: String, var pq: Boolean = true) {
        lateinit var client: FakeRelayNetwork.Client
        val engine = Engine(MemoryStore(), scope, { clock }, transport = { onEvent -> net.client(onEvent).also { client = it } }, kemSupported = { pq })
        val me get() = engine.myPubkey
        val identity get() = KeyPair(engine.state.value.identitySecretHex.hexToBytes())

        init {
            kotlinx.coroutines.runBlocking { engine.setMyName(name) }
        }

        fun circle(id: String) = engine.state.value.circles.first { it.id == id }
    }

    private suspend fun sync(vararg phones: Phone) {
        repeat(3) {
            phones.forEach { it.engine.housekeeping() }
            net.flush()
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

    /** Sealed DMs [from] published, opened as [to] would (with its ML-KEM key if it has one). */
    private fun dmsTo(from: Phone, to: Phone) = from.client.published.filter { it.kind == Kinds.SEALED_DIRECT }
        .mapNotNull { e -> DirectMessages.open(to.identity, e, to.engine.state.value.kemSeedHex?.hexToBytes())?.let { e to it } }

    @Test
    fun rostersAreSealedWithMlKemAndTheJoinRequestWithTheInviteSecret() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben")
        val id = circleWith(a, b)
        assertNotNull(a.engine.state.value.kemSeedHex)
        fun kemPublic(p: Phone) = MlKem.publicKey(p.engine.state.value.kemSeedHex!!.hexToBytes()).toBase64Url()
        assertEquals(kemPublic(b), a.engine.state.value.kemKeys[b.me], "Ana learned Ben's key from his request")
        assertEquals(kemPublic(a), b.engine.state.value.kemKeys[a.me], "Ben learned Ana's key from her profile")

        val rosters = dmsTo(a, b).filter { it.second is Roster2Body }
        assertTrue(rosters.isNotEmpty())
        rosters.forEach { (e, _) -> assertTrue(flags(e) and 1 != 0, "every roster to Ben uses ML-KEM") }
        // Someone who recorded them and later breaks Ben's secp256k1 key reads none of them.
        rosters.forEach { (e, _) -> assertNull(DirectMessages.open(b.identity, e)) }

        val request = b.client.published.first { it.kind == Kinds.SEALED_DIRECT && it.content.startsWith("q3:") && flags(it) and 2 != 0 }
        assertNull(DirectMessages.open(a.identity, request), "the request needs the invite secret")

        // Everyone's key went out with the hybrid seal, so no extra rotation was needed.
        assertFalse(a.circle(id).classicalKeyOut)
        assertEquals(1, a.circle(id).epoch)
    }

    @Test
    fun aPhoneWithoutMlKemStillJoinsAndTheCircleUpgradesOnceItCan() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val c = Phone("Cal", pq = false)
        val id = circleWith(a, b, c)
        assertNull(c.engine.state.value.kemSeedHex)
        assertEquals(3, c.circle(id).members.size, "Cal is in the circle")
        assertTrue(a.circle(id).classicalKeyOut, "Cal got the key with the classical seal")
        val classical = dmsTo(a, c).filter { it.second is Roster2Body }
        assertTrue(classical.all { !it.first.content.startsWith("q3:") })

        // Locations flow for everyone.
        c.engine.publishLocation(MemberLocation(lat = 41.1, lon = -87.6, accuracy = 5f, time = clock))
        net.flush()
        assertEquals(41.1, a.engine.state.value.locations[id]?.get(c.me)?.lat)

        // Cal's phone gets ML-KEM (updated to iOS 26): it makes a key and publishes it in its profile;
        // the admin then rotates so the next key reaches everyone with the hybrid seal.
        val epoch = a.circle(id).epoch
        c.pq = true
        clock += Engine.PQ_ROTATE_MIN_SECONDS
        sync(a, b, c)
        assertNotNull(c.engine.state.value.kemSeedHex)
        assertNotNull(a.engine.state.value.kemKeys[c.me])
        sync(a, b, c)
        assertEquals(epoch + 1, a.circle(id).epoch)
        assertFalse(a.circle(id).classicalKeyOut)
        assertEquals(a.circle(id).epoch, c.circle(id).epoch)
        assertEquals(a.circle(id).epoch, b.circle(id).epoch)
        val latest = dmsTo(a, c).last { (it.second as? Roster2Body)?.circle?.epoch == epoch + 1 }
        assertTrue(latest.first.content.startsWith("q3:"))
        assertNull(DirectMessages.open(c.identity, latest.first), "the new key needs Cal's ML-KEM key")

        // No further rotations once everyone is on the hybrid seal.
        clock += Engine.PQ_ROTATE_MIN_SECONDS
        sync(a, b, c)
        assertEquals(epoch + 1, a.circle(id).epoch)
    }

    @Test
    fun someoneLetInByAnotherMemberEndsUpOnTheHybridSeal() = runTest {
        val a = Phone("Ana"); val b = Phone("Ben"); val d = Phone("Dee")
        val id = circleWith(a, b)
        // Ben invites and approves Dee; Ana only hears about her from the roster.
        val link = b.engine.createInvite(id)
        d.engine.acceptInvite(InviteLinks.decode(link)!!, scannedInPerson = true)
        sync(a, b, d)
        b.engine.approve(b.engine.state.value.joinRequests.single { it.pubkey == d.me }.id)
        sync(a, b, d)
        d.engine.confirmCircle(id)
        sync(a, b, d)
        assertEquals(3, a.circle(id).members.size)
        // Once Ana has Dee's key (from her profile), every key she sends is hybrid, and a rotation
        // makes sure no copy of the current key went out with the classical seal.
        clock += Engine.PQ_ROTATE_MIN_SECONDS
        sync(a, b, d)
        sync(a, b, d)
        assertNotNull(a.engine.state.value.kemKeys[d.me])
        assertFalse(a.circle(id).classicalKeyOut)
        assertEquals(a.circle(id).epoch, d.circle(id).epoch)
        val toDee = dmsTo(a, d).filter { (it.second as? Roster2Body)?.circle?.epoch == a.circle(id).epoch }
        assertTrue(toDee.isNotEmpty() && toDee.all { it.first.content.startsWith("q3:") })
    }

    @Test
    fun anAdminWithoutMlKemKeepsTheCircleWorking() = runTest {
        val a = Phone("Ana", pq = false); val b = Phone("Ben")
        val id = circleWith(a, b)
        assertEquals(2, b.circle(id).members.size)
        assertTrue(dmsTo(a, b).none { it.first.content.startsWith("q3:") }, "Ana can't use ML-KEM, so she seals classically")
        val epoch = a.circle(id).epoch
        clock += Engine.PQ_ROTATE_MIN_SECONDS
        sync(a, b)
        assertEquals(epoch, a.circle(id).epoch, "no point rotating while the admin can't use the hybrid seal")
    }

    @Test
    fun theMlKemKeyIsInProfilesAndBackups() = runTest {
        val a = Phone("Ana")
        a.engine.housekeeping()
        val s = a.engine.state.value
        val restored = Backups.toState(Backups.decrypt(Backups.encrypt(Backups.fromState(s), "correct horse"), "correct horse"))
        assertEquals(s.kemSeedHex, restored.kemSeedHex)
        val profile = ProfileBody(a.me, 1, "Ana", kem = "x")
        assertEquals("x", profile.kem)
        // A request carries the joiner's key.
        assertNull(JoinRequestBody(a.me, 1, "c", "s", "Ana").kem)
        // An identity reset makes a new ML-KEM key too.
        val before = a.engine.state.value.kemSeedHex
        a.engine.resetIdentity()
        assertNotEquals(before, a.engine.state.value.kemSeedHex)
    }
}
