package com.meetily.mobile

import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.NetworkIdentity
import com.meetily.mobile.security.NetworkIdentity.Link
import com.meetily.mobile.security.NetworkIdentity.Net
import com.meetily.mobile.security.NetworkIdentity.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    /** A Wi-Fi with no IPv4: the phone's [addresses] there and its [router]. */
    private fun ipv6Only(vararg addresses: String, router: String? = "fe80::1", active: Boolean = true) = Net(
        active, false, listOf("wifi"),
        addresses.map(::link) + link("fe80::99/64"),
        addresses.map { route(it) } + route("fe80::/64") + listOfNotNull(router?.let { route("::/0", it) })
    )

    /** How descriptions spell fe80::1, the router of [wifi] and [ipv6Only]. */
    private val router6 = "fe80:0:0:0:0:0:0:1"
    private val server6 = ip("fd12:3456::5")

    @Test
    fun homeWifiIsItsSubnetGatewayAndType() {
        assertEquals(home, NetworkIdentity.describe(listOf(wifi()), server))
        // Another address from the same router: the same network.
        assertEquals(home, NetworkIdentity.describe(listOf(wifi("192.168.1.99/24")), server))
    }

    @Test
    fun anotherNetworkIsAnotherDescription() {
        assertEquals(
            "route|10.0.0.0/24|gw=10.0.0.1,$router6|wifi",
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
        assertEquals("route|192.168.1.0/24|gw=192.168.1.1,$router6|wifi", described)
    }

    @Test
    fun mobileDataAndNoNetwork() {
        val alone = Net(
            true, false, listOf("cellular"), cellular.links, cellular.routes
        )
        assertEquals("route|10.23.45.64/30|gw=10.23.45.65|cellular", NetworkIdentity.describe(listOf(alone), server))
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
    fun anIpv6AddressInASubnetOfThePhoneIsToldByThatSubnetAndTheRouter() {
        val described = NetworkIdentity.describe(listOf(ipv6Only("fd12:3456::23/64", "2001:db8:1::23/64")), server6)
        assertEquals("link|fd12:3456:0:0:0:0:0:0/64|gw=$router6|wifi", described)
        // A new address for the phone and a new prefix from the provider: the same network.
        assertEquals(
            described,
            NetworkIdentity.describe(
                listOf(ipv6Only("fd12:3456::1234:5678/64", "fd12:3456::9/64", "2001:db8:2::23/64")), server6
            )
        )
        // With IPv4 next to it as well, whatever that is.
        val both = wifi()
        assertEquals(
            described,
            NetworkIdentity.describe(
                listOf(Net(true, false, both.transports, both.links + link("fd12:3456::23/64"), both.routes)), server6
            )
        )
        // Another router is another network, and so is another subnet.
        assertNotEquals(
            described, NetworkIdentity.describe(listOf(ipv6Only("fd12:3456::23/64", router = "fe80::abcd")), server6)
        )
        assertNotEquals(described, NetworkIdentity.describe(listOf(ipv6Only("fd12:3456::23/48")), server6))
    }

    @Test
    fun anIpv6OnlyNetworkElsewhereIsNotTheConfirmedOne() {
        val origin = "http://[fd12:3456::5]:11434"
        fun print(net: Net, target: ByteArray) = NetworkIdentity.fingerprint(NetworkIdentity.describe(listOf(net), target))
        val atHome = ipv6Only("fd12:3456::23/64")
        val elsewhere = ipv6Only("2001:db8:77::9/64", router = "fe80::abcd")
        for (target in listOf(server6, ip("fd00:99::5"), ip("fe80::5"))) {
            val record = EndpointApproval.Record(origin = origin, httpAck = "lan", networks = listOf(print(atHome, target)))
            val addresses = listOf(java.net.InetAddress.getByAddress(target))
            assertEquals(
                EndpointApproval.Verdict.ALLOW,
                EndpointApproval.verdict("http", origin, addresses, record) { print(atHome, target) }
            )
            assertEquals(
                EndpointApproval.Verdict.OTHER_NETWORK,
                EndpointApproval.verdict("http", origin, addresses, record) { print(elsewhere, target) }
            )
        }
    }

    @Test
    fun anAddressBehindARouterIsTiedToTheNetworkAndNotToTheLease() {
        for (target in listOf(ip("192.168.20.5"), ip("fd00::50"), ip("fe80::5"))) {
            val described = NetworkIdentity.describe(listOf(wifi()), target)
            assertEquals("route|192.168.1.0/24|gw=192.168.1.1,$router6|wifi", described)
            assertEquals(described, NetworkIdentity.describe(listOf(wifi("192.168.1.99/24")), target))
            assertNotEquals(described, NetworkIdentity.describe(listOf(wifi(gateway = "192.168.1.254")), target))
            assertNotEquals(described, NetworkIdentity.describe(listOf(wifi("192.168.0.23/24", "192.168.0.1")), target))
        }
        // No IPv4: the IPv6 subnets, but for the link-local one every network has.
        for (target in listOf(ip("fd00::50"), ip("fe80::5"))) {
            assertEquals(
                "route|2001:db8:1:0:0:0:0:0/64,fd12:3456:0:0:0:0:0:0/64|gw=$router6|wifi",
                NetworkIdentity.describe(listOf(ipv6Only("fd12:3456::23/64", "2001:db8:1::23/64")), target)
            )
        }
    }

    @Test
    fun aNetworkWithNothingButItsTypeIsUnknown() {
        assertEquals(NetworkIdentity.UNKNOWN, NetworkIdentity.describe(listOf(ipv6Only(router = null)), server6))
        val bare = Net(true, false, listOf("wifi"), emptyList(), emptyList())
        for (target in listOf(server, server6)) {
            assertEquals(NetworkIdentity.UNKNOWN, NetworkIdentity.describe(listOf(bare), target))
        }
        // Either of the two is something to tell it by. The zero address is no gateway.
        assertEquals("route|-|gw=$router6|wifi", NetworkIdentity.describe(listOf(ipv6Only()), server6))
        assertEquals(
            "route|2001:db8:0:0:0:0:0:0/60|gw=-|wifi",
            NetworkIdentity.describe(listOf(ipv6Only("2001:db8:0:f::1/60", router = "::")), server6)
        )
    }

    @Test
    fun aVpnThatTakesAnIpv6AddressIsTiedToTheIpv6SubnetUnderneath() {
        val tunnel = Net(
            true, true, listOf("vpn"),
            listOf(link("10.8.0.2/32"), link("fd99::2/64")),
            listOf(route("0.0.0.0/0"), route("::/0"))
        )
        val under = ipv6Only("fd12:3456::23/64", active = false)
        // The VPN itself is described as ever, also inside its own IPv6 subnet.
        assertEquals("route|10.8.0.2/32|vpn", NetworkIdentity.describe(listOf(tunnel, under), ip("fd00::50")))
        assertEquals("route|10.8.0.2/32|vpn", NetworkIdentity.describe(listOf(tunnel, under), ip("fd99::7")))
        assertEquals(
            "route|10.8.0.2/32|vpn&link|fd12:3456:0:0:0:0:0:0/64|gw=$router6|wifi",
            NetworkIdentity.describe(listOf(tunnel, under), server6)
        )
        // A link-local address stays on the link: it is the network underneath.
        assertEquals(
            "route|fd12:3456:0:0:0:0:0:0/64|gw=$router6|wifi",
            NetworkIdentity.describe(listOf(tunnel, under), ip("fe80::5"))
        )
    }

    /** The description can only be as good as what the phone's networks hand over to it. */
    @Test
    fun everyNetworkAddressRouteAndGatewayIsHandedOver() {
        val path = "src/main/java/com/meetily/mobile/security/EndpointTrust.kt"
        val code = listOf(path, "app/$path").map(::File).first { it.exists() }.readText()
        for (line in listOf(
            "            val all = (cm.allNetworks.toList() + listOfNotNull(active)).distinct()\n" +
                "            all.mapNotNull { network -> describeNetwork(cm, network, network == active) }\n",
            "        val links = properties.linkAddresses.map {\n" +
                "            NetworkIdentity.Link(it.address.address, it.prefixLength)\n        }\n",
            "        val routes = properties.routes.map { route ->\n",
            "                route.gateway?.address,\n",
            // An unreachable or blocked route carries nothing. The platform
            // says so from Android 13.
            "            val unicast = if (Build.VERSION.SDK_INT >= 33) {\n" +
                "                route.type == RouteInfo.RTN_UNICAST\n            } else {\n" +
                "                true\n            }\n",
            "4 to \"vpn\"",
            "        return NetworkIdentity.Net(active, \"vpn\" in transports, transports, links, routes)\n",
            // A server with both kinds of address is told by its IPv4 one.
            "        val target = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()\n",
            "        return NetworkIdentity.fingerprint(NetworkIdentity.describe(nets, target.address))\n"
        )) {
            assertTrue(line, code.contains(line))
        }
    }

    /** What phones hold already: another value here would ask every one of those users again. */
    @Test
    fun theStoredFingerprintsOfIpv4SubnetsAndVpnsAreStillTheSame() {
        fun print(nets: List<Net>, target: ByteArray) = NetworkIdentity.fingerprint(NetworkIdentity.describe(nets, target))
        assertEquals("178f03a48389ec9cc85b7f95b8af5aaa", print(listOf(wifi()), server))
        val tunnel = Net(true, true, listOf("vpn"), listOf(link("10.8.0.2/32")), listOf(route("0.0.0.0/0")))
        assertEquals("9232fcb10f8420b73df438257770fe10", print(listOf(tunnel, wifi(active = false)), server))
        assertEquals("34f569629bb15c6f58dfcbe0faa667cd", print(listOf(tailscale, cellular), ip("100.100.20.30")))
        val wired = Net(
            true, false, listOf("ethernet"), listOf(link("10.1.2.3/8")), listOf(route("0.0.0.0/0", "10.0.0.1"))
        )
        assertEquals("d4b7235acfe081853b8396b44bd8d14c", print(listOf(wired), ip("10.200.0.4")))
    }

    @Test
    fun theFingerprintIsAShortHashAndUnknownStaysUnknown() {
        val a = NetworkIdentity.fingerprint(home)
        assertEquals(32, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(a, NetworkIdentity.fingerprint(home))
        assertNotEquals(a, NetworkIdentity.fingerprint("route|10.0.0.0/24|gw=10.0.0.1|wifi"))
        assertEquals(NetworkIdentity.UNKNOWN, NetworkIdentity.fingerprint(NetworkIdentity.UNKNOWN))
    }
}
