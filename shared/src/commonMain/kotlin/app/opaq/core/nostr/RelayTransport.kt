package app.opaq.core.nostr

import kotlinx.coroutines.flow.StateFlow

enum class RelayStatus { CONNECTING, CONNECTED, DISCONNECTED }

/**
 * How the engine talks to relays. [RelayPool] is the real one; tests use an in-memory network so
 * several engines can exchange events without a network.
 */
interface RelayTransport {
    val status: StateFlow<Map<String, RelayStatus>>
    suspend fun setRelays(urls: List<String>)

    /** Replaces all subscriptions. Keys are subscription ids. */
    suspend fun setSubscriptions(subs: Map<String, List<Filter>>)

    /**
     * Sends an event to every relay. With [queueIfOffline] false, the event is dropped for relays
     * that aren't connected right now rather than sent later (used for location updates, which must
     * never go out late under a key that may have been replaced in the meantime).
     */
    suspend fun publish(event: Event, queueIfOffline: Boolean = true)

    /**
     * True once at least one connected relay has finished sending what it stores for subscription
     * [subscriptionId] (EOSE) since that relay connected and since the subscription last changed.
     */
    fun isSynced(subscriptionId: String): Boolean

    /**
     * Like [isSynced], but every connected relay must have finished sending what it stores for
     * [subscriptionId], except one that has had [RelayPool.SYNC_GRACE_MILLIS] to do so and hasn't
     * (it's slow or broken, and can't hold sharing up for good).
     */
    fun isSyncedEverywhere(subscriptionId: String): Boolean = isSynced(subscriptionId)

    fun shutdown()

    /** The network came back: relays waiting to reconnect try again now instead of after their backoff. */
    fun reconnectNow() {}

    /**
     * Routes relay connections through a SOCKS proxy (Tor via Orbot on Android), or directly when
     * null. Connections are re-made. If the proxy isn't running, nothing connects: it never falls
     * back to a direct connection.
     */
    suspend fun setSocksProxy(proxy: SocksProxy?) {}
}

data class SocksProxy(val host: String, val port: Int)
