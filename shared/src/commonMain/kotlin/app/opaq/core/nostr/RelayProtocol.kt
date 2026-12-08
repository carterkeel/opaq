package app.opaq.core.nostr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal val NostrJson = Json { ignoreUnknownKeys = true }

/** A REQ filter. Only the fields Opaq needs. */
data class Filter(
    val kinds: List<Int>,
    val tagD: List<String> = emptyList(),
    val tagP: List<String> = emptyList(),
    val since: Long? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        putJsonArray("kinds") { kinds.forEach { add(JsonPrimitive(it)) } }
        if (tagD.isNotEmpty()) putJsonArray("#d") { tagD.forEach { add(JsonPrimitive(it)) } }
        if (tagP.isNotEmpty()) putJsonArray("#p") { tagP.forEach { add(JsonPrimitive(it)) } }
        if (since != null) put("since", since)
    }
}

object ClientMessages {
    fun event(event: Event): String = NostrJson.encodeToString(
        JsonArray.serializer(),
        buildJsonArray {
            add(JsonPrimitive("EVENT"))
            add(NostrJson.encodeToJsonElement(Event.serializer(), event))
        },
    )

    fun req(subscriptionId: String, filters: List<Filter>): String = NostrJson.encodeToString(
        JsonArray.serializer(),
        buildJsonArray {
            add(JsonPrimitive("REQ"))
            add(JsonPrimitive(subscriptionId))
            filters.forEach { add(it.toJson()) }
        },
    )

    fun close(subscriptionId: String): String = """["CLOSE","$subscriptionId"]"""
}

sealed interface RelayMessage {
    data class EventMsg(val subscriptionId: String, val event: Event) : RelayMessage
    data class Ok(val eventId: String, val accepted: Boolean, val message: String) : RelayMessage
    data class Eose(val subscriptionId: String) : RelayMessage
    data class Notice(val message: String) : RelayMessage
    data class Closed(val subscriptionId: String, val message: String) : RelayMessage

    companion object {
        fun parse(text: String): RelayMessage? = try {
            val arr = NostrJson.parseToJsonElement(text).jsonArray
            when (arr[0].jsonPrimitive.content) {
                "EVENT" -> EventMsg(arr[1].jsonPrimitive.content, NostrJson.decodeFromJsonElement(Event.serializer(), arr[2]))
                "OK" -> Ok(arr[1].jsonPrimitive.content, arr[2].jsonPrimitive.content == "true", arr.getOrNull(3)?.jsonPrimitive?.contentOrNull ?: "")
                "EOSE" -> Eose(arr[1].jsonPrimitive.content)
                "NOTICE" -> Notice(arr[1].jsonPrimitive.content)
                "CLOSED" -> Closed(arr[1].jsonPrimitive.content, arr.getOrNull(2)?.jsonPrimitive?.contentOrNull ?: "")
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }
}

/** Which relay addresses the app will connect to. */
object RelayUrls {
    /**
     * Plain ws:// to this machine or the Android emulator's host, for local relay testing. Only
     * debug builds turn this on; release builds connect to remote relays over TLS only.
     */
    var allowLocalPlaintext: Boolean = false

    private val localHosts = setOf("localhost", "127.0.0.1", "[::1]", "10.0.2.2")

    /** Just the host name of a relay address, for logs. */
    fun host(url: String): String =
        url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .let { h -> if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':') }
            .substringAfter('@')

    /** Normalises a typed address: trims it and drops a trailing slash. Null if it isn't allowed. */
    fun clean(url: String): String? = url.trim().removeSuffix("/").takeIf { isAllowed(it) }

    fun isAllowed(url: String): Boolean {
        val u = url.trim()
        if (u.any { it.isWhitespace() || it == '#' }) return false
        val (scheme, rest) = when {
            u.startsWith("wss://") -> "wss" to u.removePrefix("wss://")
            u.startsWith("ws://") -> "ws" to u.removePrefix("ws://")
            else -> return false
        }
        val host = rest.substringBefore('/').substringBefore('?').let { h -> if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':') }
        if (host.isEmpty() || host.contains('@')) return false
        return scheme == "wss" || (allowLocalPlaintext && host.lowercase() in localHosts)
    }

    /**
     * True when [url] is allowed and names a host on the public internet: not this device, the
     * local network, a link-local or private address, or a name that only resolves locally.
     * Relays that came from someone else (an invite) must pass this; relays the user typed
     * themselves only need [isAllowed].
     */
    fun isPublic(url: String): Boolean {
        if (!isAllowed(url)) return false
        val rest = url.trim().substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?')
        if (authority.startsWith("[")) return isPublicIpv6(authority.substringAfter('[').substringBefore(']'))
        val host = authority.substringBefore(':').lowercase().removeSuffix(".")
        if (host.isEmpty()) return false
        if ('.' !in host) return false
        if (localSuffixes.any { host == it.removePrefix(".") || host.endsWith(it) }) return false
        val labels = host.split('.')
        // Anything that looks numeric is read as an address: only plain dotted decimal is accepted,
        // and only outside the private ranges. Forms like 0x7f.1 or 2130706433 are refused.
        if (labels.last().all { it.isDigit() } || labels.last().startsWith("0x")) {
            val parts = labels.map { it.toIntOrNull() }
            if (parts.size != 4 || parts.any { it == null || it !in 0..255 }) return false
            if (labels.any { it.length > 1 && it.startsWith('0') }) return false
            return isPublicIpv4(parts.map { it!! })
        }
        return true
    }

    private val localSuffixes = listOf(".local", ".localhost", ".localdomain", ".internal", ".intranet", ".lan", ".home", ".home.arpa", ".corp", ".private")

    private fun isPublicIpv4(p: List<Int>): Boolean {
        val (a, b) = p[0] to p[1]
        return when {
            a == 0 || a == 10 || a == 127 -> false
            a == 100 && b in 64..127 -> false // carrier-grade NAT
            a == 169 && b == 254 -> false // link-local
            a == 172 && b in 16..31 -> false
            a == 192 && b == 168 -> false
            a == 192 && b == 0 && p[2] == 0 -> false
            a == 198 && b in 18..19 -> false // benchmarking
            a >= 224 -> false // multicast and reserved
            else -> true
        }
    }

    private fun isPublicIpv6(address: String): Boolean {
        val a = address.lowercase()
        if (a.isEmpty() || a.any { it != ':' && it != '.' && !it.isDigit() && it !in 'a'..'f' }) return false
        // Global unicast is 2000::/3. Everything else (loopback, unspecified, link-local, unique local,
        // multicast, IPv4-mapped) is refused.
        val first = a.substringBefore(':')
        if (first.isEmpty()) return false
        val word = first.toIntOrNull(16) ?: return false
        return word in 0x2000..0x3fff
    }
}

/**
 * Which subscriptions and events each relay gets. Most relays are the user's own and get
 * everything. A **limited** relay (one that came from an invite) gets only the subscriptions
 * named for it, and only events published to it by name, so it never learns what this phone
 * follows or sends for anything else.
 */
object RelayScopes {
    /** The subscriptions from [subs] that [url] may receive, given [limited] (url to allowed ids). */
    fun subscriptionsFor(url: String, subs: Map<String, List<Filter>>, full: Set<String>, limited: Map<String, Set<String>>): Map<String, List<Filter>> {
        if (url in full) return subs
        val allowed = limited[url] ?: return emptyMap()
        return subs.filterKeys { it in allowed }
    }

    /** Whether an event published with [alsoTo] goes to [url]. */
    fun publishesTo(url: String, full: Set<String>, alsoTo: Collection<String>): Boolean = url in full || url in alsoTo
}
