package com.meetily.mobile.security

import java.security.MessageDigest

/**
 * A fingerprint of the network a request to a plain http LAN address would
 * travel on, so such an address is used only on networks the user confirmed
 * for it (EndpointApproval.verdict).
 *
 * A network is told apart by its IPv4 addresses, gateway and connection
 * type: no Wi-Fi name, no location permission, no IPv6 address and no DNS
 * server. This is a guard against sending on another network by mistake, not
 * authentication: another network with the same address range and gateway
 * (a common home router default) looks the same, and a hostile one can copy
 * them on purpose. Only https verifies the server.
 *
 * Which network is described: the app never binds a socket to a network, so
 * its traffic takes the default one; with a VPN that applies to the app and
 * routes the address, that VPN. Whenever a network that is not a VPN has an
 * IPv4 subnet containing the address, that subnet's description is part of
 * the fingerprint as well, so a VPN that leaves local traffic out of the
 * tunnel without saying so in its routes still ties the address to the
 * network underneath. Either part changing makes it another network. Pure;
 * unit-tested.
 */
object NetworkIdentity {

    /** No network, or none could be read. Stored and compared as it is. */
    const val UNKNOWN = "unknown"

    /** An address of a network's own, with its prefix length. */
    class Link(val address: ByteArray, val prefixLength: Int)

    /** A route; [unicast] is false for an excluded (throw or unreachable) one. */
    class Route(
        val destination: ByteArray,
        val prefixLength: Int,
        val gateway: ByteArray?,
        val unicast: Boolean = true
    )

    /**
     * One network as the platform reports it. [active] is the app's default
     * network; [transports] are names such as "wifi" or "cellular".
     */
    class Net(
        val active: Boolean,
        val vpn: Boolean,
        val transports: List<String>,
        val links: List<Link>,
        val routes: List<Route>
    )

    /** Readable description of the network that carries traffic to [target] (4 or 16 bytes). */
    fun describe(nets: List<Net>, target: ByteArray): String {
        val active = nets.firstOrNull { it.active } ?: return UNKNOWN
        val plain = nets.filter { !it.vpn }
        val carrier = when {
            !active.vpn -> active
            routes(active, target) -> active
            // A VPN that does not take this address: the network that routes
            // it most specifically, ties to the likelier local one.
            else -> plain.maxWithOrNull(
                compareBy<Net> { unicastPrefix(it, target) }
                    .thenBy { rank(it) }
                    .thenByDescending { describeNet(it, target) }
            ) ?: active
        }
        val first = describeNet(carrier, target)
        val links = plain.mapNotNull { net ->
            linkFor(net, target)?.let { linkDescription(net, it) }
        }.filter { it != first }.distinct().sorted()
        return (listOf(first) + links).joinToString("&")
    }

    /**
     * What is stored and compared: [UNKNOWN] as it is; otherwise the first
     * 16 bytes of the SHA-256 of [description], as 32 hex characters. The
     * settings then hold no addresses. Not anonymous: the inputs are few
     * and guessable.
     */
    fun fingerprint(description: String): String {
        if (description == UNKNOWN) return UNKNOWN
        val digest = MessageDigest.getInstance("SHA-256").digest(description.toByteArray(Charsets.UTF_8))
        return digest.copyOf(16).joinToString("") { "%02x".format(it) }
    }

    private fun describeNet(net: Net, target: ByteArray): String {
        linkFor(net, target)?.let { return linkDescription(net, it) }
        val addresses = net.links.filter { it.address.size == 4 }
            .map { ipv4(it.address) + "/" + it.prefixLength }
            .distinct().sorted().joinToString(",").ifEmpty { "-" }
        return "route|$addresses|${type(net)}"
    }

    /** "link|subnet/length|gw=gateways|type" for [link], a subnet of [net]. */
    private fun linkDescription(net: Net, link: Link): String {
        val subnet = ipv4(masked(link.address, link.prefixLength)) + "/" + link.prefixLength
        val gateways = net.routes
            .filter { it.unicast && it.prefixLength == 0 && it.destination.size == 4 }
            .mapNotNull { it.gateway }
            .filter { it.size == 4 && it.any { b -> b.toInt() != 0 } }
            .map(::ipv4).distinct().sorted().joinToString(",").ifEmpty { "-" }
        return "link|$subnet|gw=$gateways|${type(net)}"
    }

    /** The longest IPv4 subnet of [net] containing [target]; null for an IPv6 target. */
    private fun linkFor(net: Net, target: ByteArray): Link? {
        if (target.size != 4) return null
        return net.links
            .filter { it.address.size == 4 && contains(it.address, it.prefixLength, target) }
            .maxByOrNull { it.prefixLength }
    }

    /** Whether [net]'s most specific route for [target] is a unicast one. */
    private fun routes(net: Net, target: ByteArray): Boolean {
        val matching = net.routes.filter {
            it.destination.size == target.size && contains(it.destination, it.prefixLength, target)
        }
        val longest = matching.maxOfOrNull { it.prefixLength } ?: return false
        return matching.filter { it.prefixLength == longest }.all { it.unicast }
    }

    /** The longest unicast route of [net] containing [target]; -1 for none. */
    private fun unicastPrefix(net: Net, target: ByteArray): Int =
        net.routes.filter {
            it.unicast && it.destination.size == target.size &&
                contains(it.destination, it.prefixLength, target)
        }.maxOfOrNull { it.prefixLength } ?: -1

    /** Higher for the likelier local network: ethernet, Wi-Fi, others, mobile data. */
    private fun rank(net: Net): Int = net.transports.maxOfOrNull {
        when (it) {
            "ethernet" -> 3
            "wifi" -> 2
            "cellular" -> 0
            else -> 1
        }
    } ?: 1

    private fun type(net: Net): String =
        if (net.vpn) "vpn" else net.transports.distinct().sorted().joinToString("+").ifEmpty { "none" }

    private fun contains(prefix: ByteArray, length: Int, address: ByteArray): Boolean {
        if (prefix.size != address.size || length < 0 || length > prefix.size * 8) return false
        val whole = length / 8
        for (i in 0 until whole) if (prefix[i] != address[i]) return false
        val rest = length % 8
        if (rest == 0) return true
        val mask = (0xFF shl (8 - rest)) and 0xFF
        return (prefix[whole].toInt() and mask) == (address[whole].toInt() and mask)
    }

    private fun masked(address: ByteArray, length: Int): ByteArray {
        val out = address.copyOf()
        for (i in out.indices) {
            val bits = (length - i * 8).coerceIn(0, 8)
            val mask = (0xFF shl (8 - bits)) and 0xFF
            out[i] = (out[i].toInt() and mask).toByte()
        }
        return out
    }

    private fun ipv4(bytes: ByteArray): String = bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }
}
