package app.opaq.core.nostr

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * Makes the platform's websocket engine ping relays every [intervalMillis] and drop a connection
 * that stops answering. Ktor's own pinger (the WebSockets plugin's pingIntervalMillis) is skipped
 * for engines with their own websocket sessions, such as OkHttp on Android, so without this a
 * connection that died silently (network change, NAT timeout) would look connected for good and
 * nothing would arrive on it until the app restarted.
 */
internal expect fun HttpClientEngineConfig.relayKeepAlive(intervalMillis: Long)

/**
 * Keeps websocket connections to a set of relays, replays the current subscriptions on
 * every (re)connect, and fans published events out to every relay.
 */
class RelayPool(
    private val scope: CoroutineScope,
    private val onEvent: suspend (relay: String, event: Event) -> Unit,
    private val log: (String) -> Unit = {},
) : RelayTransport {
    @kotlin.concurrent.Volatile
    private var client = newClient(null)

    private fun newClient(proxy: SocksProxy?) = HttpClient {
        install(WebSockets) { pingIntervalMillis = PING_MILLIS }
        engine {
            relayKeepAlive(PING_MILLIS)
            if (proxy != null) this.proxy = ProxyBuilder.socks(proxy.host, proxy.port)
        }
    }

    private var proxy: SocksProxy? = null

    override suspend fun setSocksProxy(proxy: SocksProxy?) {
        val urls = mutex.withLock {
            if (proxy == this.proxy) return
            this.proxy = proxy
            val old = client
            client = newClient(proxy)
            connections.values.forEach { it.job?.cancel() }
            connections.clear()
            live.value = emptyList()
            old.close()
            full.toList() to limited
        }
        setRelays(urls.first, urls.second)
    }

    private val mutex = Mutex()
    private val started = TimeSource.Monotonic.markNow()

    /** Milliseconds on a clock that only goes forward, for how long to leave a relay alone. */
    private fun nowMillis(): Long = started.elapsedNow().inWholeMilliseconds

    private val connections = mutableMapOf<String, Connection>()

    /** Snapshot of [connections] that can be read without the lock. */
    private val live = MutableStateFlow<List<Connection>>(emptyList())
    private var subscriptions: Map<String, List<Filter>> = emptyMap()

    /** Relays that get everything, and limited ones with the subscription ids each may get ([RelayScopes]). */
    private var full: Set<String> = emptySet()
    private var limited: Map<String, Set<String>> = emptyMap()

    /** What [url] is subscribed to. Call only while holding [mutex]. */
    private fun visible(url: String, subs: Map<String, List<Filter>> = subscriptions) = RelayScopes.subscriptionsFor(url, subs, full, limited)

    private val _status = MutableStateFlow<Map<String, RelayStatus>>(emptyMap())
    override val status: StateFlow<Map<String, RelayStatus>> = _status.asStateFlow()

    override suspend fun setRelays(urls: List<String>, limited: Map<String, Set<String>>) {
        val changes = mutableListOf<Triple<Connection, Map<String, List<Filter>>, Map<String, List<Filter>>>>()
        mutex.withLock {
            // Only addresses that pass RelayUrls.isAllowed: TLS (wss://) for anything remote.
            val newFull = urls.map { it.trim() }.filter { RelayUrls.isAllowed(it) }.toSet()
            val newLimited = limited.mapKeys { it.key.trim() }.filterKeys { RelayUrls.isAllowed(it) && it !in newFull }
            val before = connections.mapValues { (url, _) -> visible(url) }
            full = newFull
            this.limited = newLimited
            val wanted = newFull + newLimited.keys
            (connections.keys - wanted).forEach { url ->
                connections.remove(url)?.job?.cancel()
                _status.update { it - url }
            }
            // A relay that stays but whose scope changed is told about the difference.
            connections.forEach { (url, c) -> before[url]?.let { old -> visible(url).let { new -> if (new != old) changes += Triple(c, old, new) } } }
            (wanted - connections.keys).forEach { url -> connections[url] = Connection(url).also { it.start() } }
            live.value = connections.values.toList()
        }
        changes.forEach { (c, old, new) -> c.resubscribe(old, new) }
    }

    override suspend fun setSubscriptions(subs: Map<String, List<Filter>>) {
        val changes: List<Triple<Connection, Map<String, List<Filter>>, Map<String, List<Filter>>>>
        mutex.withLock {
            if (subscriptions == subs) return
            val old = subscriptions
            subscriptions = subs
            changes = connections.map { (url, c) -> Triple(c, visible(url, old), visible(url, subs)) }
        }
        changes.forEach { (c, old, new) -> if (old != new) c.resubscribe(old, new) }
    }

    override suspend fun publish(event: Event, queueIfOffline: Boolean, alsoTo: Collection<String>) {
        val msg = ClientMessages.event(event)
        val targets = mutex.withLock { connections.filterKeys { RelayScopes.publishesTo(it, full, alsoTo) }.values.toList() }
        targets.forEach { if (it.mayPublish()) it.send(msg, queueIfOffline) }
    }

    override fun reconnectNow() {
        live.value.forEach { it.wake.trySend(Unit) }
    }

    override fun isSynced(subscriptionId: String): Boolean = live.value.any { it.isConnected && subscriptionId in it.synced.value }

    override fun isSyncedEverywhere(subscriptionId: String): Boolean {
        val connected = live.value.filter { it.isConnected && it.wasAsked(subscriptionId) }
        return connected.any { subscriptionId in it.synced.value } &&
            connected.all { subscriptionId in it.synced.value || it.askedLongAgo(subscriptionId) }
    }

    override fun shutdown() {
        // Can't suspend here, so take the lock if it's free; otherwise close under it as soon as it is,
        // so this never changes [connections] while setRelays, setSocksProxy or publish use it.
        if (mutex.tryLock()) {
            try {
                closeAll()
            } finally {
                mutex.unlock()
            }
        } else {
            scope.launch { mutex.withLock { closeAll() } }
        }
    }

    /** Call only while holding [mutex]. */
    private fun closeAll() {
        connections.values.forEach { it.job?.cancel() }
        connections.clear()
        live.value = emptyList()
        client.close()
    }

    private inner class Connection(val url: String) {
        /** What logs name this relay by: its host, never the full address or anything the relay said. */
        private val host = RelayUrls.host(url)
        var job: Job? = null
        private val outbox = Channel<String>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        /** Cuts a reconnect wait short (the network came back). */
        val wake = Channel<Unit>(Channel.CONFLATED)
        @kotlin.concurrent.Volatile
        private var connected = false
        val isConnected: Boolean get() = connected

        /** Subscriptions this relay has finished replaying (EOSE) on the current connection. */
        val synced = MutableStateFlow<Set<String>>(emptySet())

        /** Subscriptions this relay closed, and until when ([nowMillis]) not to ask for them again. */
        private val heldSubs = MutableStateFlow<Map<String, Long>>(emptyMap())

        /** Until when not to send this relay events, after it said we're rate-limited or banned. */
        @kotlin.concurrent.Volatile
        private var publishHeldUntil = 0L

        @kotlin.concurrent.Volatile
        private var connectedAt = 0L

        /** When each subscription was last asked for on this connection ([nowMillis]). */
        private val asked = MutableStateFlow<Map<String, Long>>(emptyMap())

        fun wasAsked(id: String): Boolean = id in asked.value

        fun askedLongAgo(id: String): Boolean = asked.value[id]?.let { nowMillis() - it >= SYNC_GRACE_MILLIS } ?: true

        fun request(id: String, filters: List<Filter>) {
            asked.update { it + (id to nowMillis()) }
            send(ClientMessages.req(id, filters))
        }

        fun mayRequest(id: String): Boolean = (heldSubs.value[id] ?: 0L) <= nowMillis()

        fun mayPublish(): Boolean = publishHeldUntil <= nowMillis()

        fun start() {
            job = scope.launch {
                var backoff = 2_000L
                while (isActive) {
                    connectedAt = 0L
                    setStatus(RelayStatus.CONNECTING)
                    try {
                        withConnectTimeout(if (proxy != null) TOR_CONNECT_TIMEOUT_MILLIS else CONNECT_TIMEOUT_MILLIS) { connectedNow ->
                            client.webSocket(url) {
                                connectedNow()
                                connected = true
                                connectedAt = nowMillis()
                                synced.value = emptySet()
                                wake.tryReceive()
                                setStatus(RelayStatus.CONNECTED)
                                val subs = mutex.withLock { visible(url) }
                                asked.value = emptyMap()
                                subs.forEach { (id, filters) ->
                                    if (mayRequest(id)) {
                                        asked.update { it + (id to nowMillis()) }
                                        send(Frame.Text(ClientMessages.req(id, filters)))
                                    }
                                }
                                val writer = launch { for (m in outbox) send(Frame.Text(m)) }
                                try {
                                    for (frame in incoming) {
                                        if (frame is Frame.Text) handle(frame.readText())
                                    }
                                } finally {
                                    writer.cancel()
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        if (!isActive) break
                        log("relay $host: ${if (t is ConnectTimeout) "no answer" else "connection failed"}")
                    }
                    connected = false
                    synced.value = emptySet()
                    setStatus(RelayStatus.DISCONNECTED)
                    // Only a connection that held for a while earns a fresh start. A relay that accepts
                    // the socket and drops it again (or answers the handshake with an error) keeps
                    // backing off, so it can't wake the radio every few seconds all night (#165).
                    if (connectedAt != 0L && nowMillis() - connectedAt >= STABLE_CONNECTION_MILLIS) backoff = 2_000L
                    // Wait before retrying, unless the network comes back in the meantime.
                    if (withTimeoutOrNull(backoff) { wake.receive() } != null) backoff = 2_000L
                    // A network change still retries at once.
                    else backoff = nextBackoff(backoff, othersConnected = live.value.any { it !== this@Connection && it.isConnected })
                }
            }
        }

        /** Closes what this relay no longer gets and asks for what's new or changed. */
        fun resubscribe(old: Map<String, List<Filter>>, subs: Map<String, List<Filter>>) {
            (old.keys - subs.keys).forEach { id ->
                synced.update { it - id }
                send(ClientMessages.close(id))
            }
            subs.forEach { (id, filters) ->
                if (old[id] != filters) {
                    synced.update { it - id }
                    // A relay that just closed this subscription would close it again; it's asked
                    // again on the next change once the hold is over, or on reconnecting.
                    if (mayRequest(id)) request(id, filters)
                }
            }
        }

        fun send(message: String, queueIfOffline: Boolean = false) {
            if (connected || queueIfOffline) outbox.trySend(message)
        }

        private suspend fun handle(text: String) {
            when (val msg = RelayMessage.parse(text)) {
                // Only answers to what this relay was asked: a limited relay can't push anything else.
                is RelayMessage.EventMsg -> if (mutex.withLock { msg.subscriptionId in visible(url) }) onEvent(url, msg.event)
                is RelayMessage.Ok -> if (!msg.accepted) {
                    log("relay $host rejected an event (${RelayReplies.reason(msg.message)})")
                    RelayReplies.publishHoldMillis(msg.message)?.let { hold ->
                        publishHeldUntil = nowMillis() + hold
                        log("relay $host: not sending it updates for ${hold / 60_000} min")
                    }
                }
                is RelayMessage.Notice -> log("relay $host sent a notice")
                is RelayMessage.Eose -> synced.update { it + msg.subscriptionId }
                is RelayMessage.Closed -> {
                    synced.update { it - msg.subscriptionId }
                    val hold = RelayReplies.subscriptionHoldMillis(msg.message)
                    heldSubs.update { it + (msg.subscriptionId to nowMillis() + hold) }
                    log("relay $host closed a subscription (${RelayReplies.reason(msg.message)}; not asking again for ${hold / 60_000} min)")
                }
                else -> Unit
            }
        }

        private fun setStatus(s: RelayStatus) = _status.update { it + (url to s) }
    }

    /**
     * Runs [block], failing it with [ConnectTimeout] if it hasn't called the function it's given
     * (the websocket opened) within [millis]. The platforms' own limits are a minute or more, and
     * a relay that never answers then holds the radio up for that whole minute on every retry.
     */
    private suspend fun withConnectTimeout(millis: Long, block: suspend (connectedNow: () -> Unit) -> Unit) = coroutineScope {
        val timer = launch {
            delay(millis)
            throw ConnectTimeout(millis)
        }
        block { timer.cancel() }
        timer.cancel()
    }

    private class ConnectTimeout(millis: Long) : Exception("no answer within ${millis / 1000} s")

    internal companion object {
        /**
         * How long to wait before the next try after one failed after waiting [current]: doubling,
         * up to 5 minutes while no other relay is connected (updates need at least one), and up to
         * an hour while others are. A relay that's down or blocks this network isn't worth waking
         * the phone for every few minutes all night (#165).
         */
        fun nextBackoff(current: Long, othersConnected: Boolean): Long =
            (current * 2).coerceAtMost(if (othersConnected) MAX_BACKOFF_OTHERS_UP_MILLIS else MAX_BACKOFF_MILLIS)

        /** How long a connected relay has to finish sending a subscription's stored events before it's no longer waited for. */
        const val SYNC_GRACE_MILLIS = 15_000L

        /** A connection that lasted this long was healthy: the next retry starts from the short wait again. */
        const val STABLE_CONNECTION_MILLIS = 2 * 60_000L

        /** Long enough for a slow mobile network's DNS, TCP and TLS; a working relay answers in a second or two. */
        const val CONNECT_TIMEOUT_MILLIS = 20_000L

        /** Through Tor the handshake crosses three hops first. */
        const val TOR_CONNECT_TIMEOUT_MILLIS = 60_000L

        /**
         * A dead connection is noticed within about two of these. Every ping wakes the phone's radio,
         * once per relay, so not too often: a minute keeps connections through home routers and
         * mobile networks, which drop idle ones after a few minutes at the soonest.
         */
        const val PING_MILLIS = 60_000L

        const val MAX_BACKOFF_MILLIS = 5 * 60_000L
        const val MAX_BACKOFF_OTHERS_UP_MILLIS = 60 * 60_000L
    }
}
