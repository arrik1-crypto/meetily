package com.meetily.mobile

import com.meetily.mobile.security.NetworkIdentity
import com.meetily.mobile.security.NetworkIdentity.Link
import com.meetily.mobile.security.NetworkIdentity.Net
import com.meetily.mobile.security.NetworkIdentity.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which network a plain http LAN address is reached through, and how it is told apart. */
class NetworkIdentityTest {

    private fun ip(text: String): ByteArray =
        java.net.InetAddress.getByName(text).address

    private fun link(cidr: String): Link {
        val (a, len) = cidr.split('/')
        return Link(ip(a), len.toInt())
    }

    private fun route(cidr: String, gateway: String? = null, unicast: Boolean = true): Route {
        val (a, len) = cidr.split('/')
        return Route(ip(a), len.toInt(), gateway?.let(::ip), unicast)
    }

    private fun wifi(
        address: String = "192.168.1.23/24",
        gateway: String = "192.168.1.1",
        active: Boolean = true
    ): Net {
        val (a, len) = address.split('/')
        val subnet = java.net.InetAddress.getByAddress(
            ip(a).also { b ->
                val bits = len.toInt()
                for (i in b.indices) {
                    val keep = (bits - i * 8).coerceIn(0, 8)
                    b[i] = (b[i].toInt() and ((0xFF shl (8 - keep)) and 0xFF)).toByte()
                }
            }
        ).hostAddress
        return Net(
            active, false, listOf("wifi"),
            listOf(link(address), link("fe80::1/64")),
            listOf(route("$subnet/$len"), route("0.0.0.0/0", gateway), route("::/0", "fe80::1"))
        )
    }

    private val tailscale = Net(
        true, true, listOf("vpn", "wifi"),
        listOf(link("100.101.102.103/32")),
        listOf(route("100.64.0.0/10"))
    )

    private val cellular = Net(
        false, false, listOf("cellular"),
        listOf(link("10.23.45.67/30")),
        listOf(route("10.23.45.64/30"), route("0.0.0.0/0", "10.23.45.65"))
    )

    private val home = "link|192.168.1.0/24|gw=192.168.1.1|wifi"
    private val server = ip("192.168.1.50")

    @Test
    fun homeWifiIsItsSubnetGatewayAndType() {
        assertEquals(home, NetworkIdentity.describe(listOf(wifi()), server))
        // Another address from the same router: the same network.
        assertEquals(home, NetworkIdentity.describe(listOf(wifi("192.168.1.99/24")), server))
    }

    @Test
    fun anotherNetworkIsAnotherDescription() {
        assertEquals(
            "route|10.0.0.23/24|wifi",
            NetworkIdentity.describe(listOf(wifi("10.0.0.23/24", "10.0.0.1")), server)
        )
        assertEquals(
            "link|192.168.1.0/24|gw=192.168.1.254|wifi",
            NetworkIdentity.describe(listOf(wifi(gateway = "192.168.1.254")), server)
        )
    }

    @Test
    fun aVpnThatRoutesTheAddressIsTheNetwork() {
        val target = ip("100.100.20.30")
        assertEquals(
            "route|100.101.102.103/32|vpn",
            NetworkIdentity.describe(listOf(tailscale, wifi(active = false)), target)
        )
        // Mobile data underneath: the same.
        assertEquals(
            "route|100.101.102.103/32|vpn",
            NetworkIdentity.describe(listOf(tailscale, cellular), target)
        )
    }

    @Test
    fun aVpnThatDoesNotRouteTheAddressIsPassedOver() {
        assertEquals(
            home,
            NetworkIdentity.describe(listOf(tailscale, wifi(active = false), cellular), server)
        )
    }

    @Test
    fun aFullTunnelVpnIsTiedToTheSubnetUnderneathAsWell() {
        val tunnel = Net(
            true, true, listOf("vpn"),
            listOf(link("10.8.0.2/32")),
            listOf(route("0.0.0.0/0"))
        )
        assertEquals(
            "route|10.8.0.2/32|vpn&$home",
            NetworkIdentity.describe(listOf(tunnel, wifi(active = false)), server)
        )
        // The same VPN on another Wi-Fi whose subnet holds the address but whose
        // gateway differs is another network.
        assertNotEquals(
            NetworkIdentity.describe(listOf(tunnel, wifi(active = false)), server),
            NetworkIdentity.describe(
                listOf(tunnel, wifi(gateway = "192.168.1.254", active = false)), server
            )
        )
    }

    @Test
    fun anExcludedRouteKeepsTheAddressOffTheVpn() {
        val tunnel = Net(
            true, true, listOf("vpn"),
            listOf(link("10.8.0.2/32")),
            listOf(route("0.0.0.0/0"), route("192.168.0.0/16", unicast = false))
        )
        assertEquals(home, NetworkIdentity.describe(listOf(tunnel, wifi(active = false)), server))
    }

    @Test
    fun wifiIsPreferredToMobileDataUnderAVpnThatDoesNotRouteTheAddress() {
        // Neither has a route more specific than its default for this address.
        val target = ip("172.20.0.5")
        val described = NetworkIdentity.describe(
            listOf(tailscale, cellular, wifi(active = false)), target
        )
        assertEquals("route|192.168.1.23/24|wifi", described)
    }

    @Test
    fun mobileDataAndNoNetwork() {
        val alone = Net(
            true, false, listOf("cellular"), cellular.links, cellular.routes
        )
        assertEquals("route|10.23.45.67/30|cellular", NetworkIdentity.describe(listOf(alone), server))
        assertEquals(NetworkIdentity.UNKNOWN, NetworkIdentity.describe(emptyList(), server))
        assertEquals(
            NetworkIdentity.UNKNOWN,
            NetworkIdentity.describe(listOf(wifi(active = false)), server)
        )
    }

    @Test
    fun gatewaysAreSortedAndTheZeroAddressIsNone() {
        val two = Net(
            true, false, listOf("wifi"),
            listOf(link("192.168.1.23/24")),
            listOf(route("0.0.0.0/0", "192.168.1.254"), route("0.0.0.0/0", "192.168.1.1"))
        )
        assertEquals(
            "link|192.168.1.0/24|gw=192.168.1.1,192.168.1.254|wifi",
            NetworkIdentity.describe(listOf(two), server)
        )
        val zero = Net(
            true, false, listOf("ethernet"),
            listOf(link("192.168.1.23/24")),
            listOf(route("0.0.0.0/0", "0.0.0.0"))
        )
        assertEquals("link|192.168.1.0/24|gw=-|ethernet", NetworkIdentity.describe(listOf(zero), server))
    }

    @Test
    fun anIpv6AddressIsDescribedByTheIpv4Addresses() {
        assertEquals(
            "route|192.168.1.23/24|wifi",
            NetworkIdentity.describe(listOf(wifi()), ip("fd00::50"))
        )
    }

    @Test
    fun theFingerprintIsAShortHashAndUnknownStaysUnknown() {
        val a = NetworkIdentity.fingerprint(home)
        assertEquals(32, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(a, NetworkIdentity.fingerprint(home))
        assertNotEquals(a, NetworkIdentity.fingerprint("route|10.0.0.23/24|wifi"))
        assertEquals(NetworkIdentity.UNKNOWN, NetworkIdentity.fingerprint(NetworkIdentity.UNKNOWN))
    }
}
