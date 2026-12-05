package com.meetily.mobile.security

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.RouteInfo
import android.os.Build
import com.meetily.mobile.R
import com.meetily.mobile.data.AppSettings
import java.net.Inet4Address
import java.net.InetAddress
import java.security.cert.X509Certificate

/**
 * The Android half of the endpoint checks: reads what Settings stored and
 * gives LlmClient its answer, and the wording of a failure.
 *
 * Its initialiser must not call any Android method: LlmClient refers to it,
 * and the unit tests load LlmClient on a framework that throws.
 */
object EndpointTrust {

    /** Said when a request comes before [init]; cannot happen in the app. */
    const val NOT_READY = "Nothing was sent: Recap is still starting. Try again."

    @Volatile
    private var appContext: Context? = null

    /** From RecapApp.onCreate, beside LocalLlm.init. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** What may go with one request to the endpoint. */
    class Admission(
        /** Attach the stored API key. */
        val sendKey: Boolean,
        /** A key is stored and was not attached. */
        val keyWithheld: Boolean
    )

    /**
     * Whether, and with what, a request to [origin] may go now. Throws
     * EndpointGuard.BlockedEndpointException, before any socket, when
     * nothing may be sent.
     *
     * The key goes only to the origin it was entered or approved for, and
     * only when it is the stored key: a screen that read the address and
     * the key at different moments cannot pair an old key with a new
     * address.
     */
    fun admit(origin: EndpointOrigin, vetted: EndpointGuard.Vetted, key: String): Admission {
        val context = appContext ?: throw EndpointGuard.BlockedEndpointException(NOT_READY)
        val settings = AppSettings(context)
        // Plain http has no server authentication: it goes only to an origin
        // confirmed in Settings, and to a LAN address only on a network
        // confirmed for it (EndpointApproval.verdict).
        var network = NetworkIdentity.UNKNOWN
        val verdict = EndpointApproval.verdict(
            origin.scheme, origin.key, vetted.pinned, settings.endpointTrust()
        ) { networkFor(context, vetted.pinned).also { network = it } }
        when (verdict) {
            EndpointApproval.Verdict.ALLOW -> Unit
            EndpointApproval.Verdict.UNCONFIRMED -> throw EndpointGuard.BlockedEndpointException(
                text(R.string.endpoint_refused_unconfirmed, origin.host)
            )
            EndpointApproval.Verdict.OTHER_NETWORK -> {
                // Save asks about this network once it has been refused here.
                settings.noteRefusedNetwork(origin.key, network)
                throw EndpointGuard.BlockedEndpointException(
                    text(R.string.endpoint_refused_network, origin.host)
                )
            }
        }
        val sendKey = key == settings.llmApiKey &&
            EndpointApproval.sendKey(key, settings.llmApiKeyOrigin, origin.key)
        return Admission(sendKey = sendKey, keyWithheld = key.isNotEmpty() && !sendKey)
    }

    /**
     * The server certificate approved in Settings for [origin], null when
     * there is none. Only an https origin whose host is
     * EndpointCertificate.approvable can have one; any other host returns
     * here before anything is read, so it keeps Android's own check
     * whatever is stored. Throws EndpointGuard.BlockedEndpointException
     * when one is stored and cannot be read (never a fallback to Android's
     * own check: that would trust something other than the approved
     * certificate), and before [init].
     */
    fun approvedCertificate(origin: EndpointOrigin): X509Certificate? {
        if (origin.scheme != "https" || !EndpointCertificate.approvable(origin.host)) return null
        val context = appContext ?: throw EndpointGuard.BlockedEndpointException(NOT_READY)
        val stored = EndpointApproval.approvedFor(AppSettings(context).endpointTrust(), origin)
        if (stored.isEmpty()) return null
        return EndpointCertificate.decode(stored)
            ?: throw EndpointGuard.BlockedEndpointException(
                text(R.string.endpoint_cert_unreadable, origin.host)
            )
    }

    /** What Save found about a plain http host; [network] is set for a LAN address. */
    class Probe(val kind: EndpointApproval.ProbeKind, val network: String)

    /**
     * [probe] without a lookup, for "localhost" and an IP literal; null for
     * a name, which only [probe] can answer.
     */
    fun probeKnown(context: Context, origin: EndpointOrigin): Probe? {
        if (origin.host == "localhost") return Probe(EndpointApproval.ProbeKind.LOOPBACK, "")
        val literal = LocalNetworkAccess.literal(origin.host) ?: return null
        return classify(context, listOf(literal))
    }

    /**
     * For Save: looks [origin]'s host up as EndpointGuard does and, for a LAN
     * address, fingerprints the network the phone is on. Worker thread.
     */
    fun probe(context: Context, origin: EndpointOrigin): Probe {
        probeKnown(context, origin)?.let { return it }
        val addresses = try {
            InetAddress.getAllByName(origin.host).toList()
        } catch (_: Exception) {
            emptyList()
        }
        return classify(context, addresses)
    }

    private fun classify(context: Context, addresses: List<InetAddress>): Probe = when {
        addresses.isEmpty() -> Probe(EndpointApproval.ProbeKind.UNRESOLVED, "")
        !addresses.all(EndpointGuard::isPrivateAddress) ->
            Probe(EndpointApproval.ProbeKind.PUBLIC, "")
        EndpointApproval.kindOf(addresses) == EndpointApproval.Kind.HTTP_LOOPBACK ->
            Probe(EndpointApproval.ProbeKind.LOOPBACK, "")
        else -> Probe(EndpointApproval.ProbeKind.LAN, networkFor(context, addresses))
    }

    /**
     * The fingerprint of the network that carries traffic to the first IPv4
     * address in [addresses], else the first address; [NetworkIdentity.UNKNOWN]
     * when the networks cannot be read.
     */
    fun networkFor(context: Context, addresses: List<InetAddress>): String {
        val target = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
            ?: return NetworkIdentity.UNKNOWN
        val nets = readNetworks(context) ?: return NetworkIdentity.UNKNOWN
        return NetworkIdentity.fingerprint(NetworkIdentity.describe(nets, target.address))
    }

    /**
     * Every network the platform reports, with ACCESS_NETWORK_STATE alone
     * (no location permission, no Wi-Fi name); null when they cannot be read.
     */
    @Suppress("DEPRECATION")
    private fun readNetworks(context: Context): List<NetworkIdentity.Net>? = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            null
        } else {
            val active = cm.activeNetwork
            // getAllNetworks is deprecated, not gone; nothing else lists them
            // without a callback.
            val all = (cm.allNetworks.toList() + listOfNotNull(active)).distinct()
            all.mapNotNull { network -> describeNetwork(cm, network, network == active) }
        }
    } catch (_: Exception) {
        null
    }

    private fun describeNetwork(
        cm: ConnectivityManager,
        network: Network,
        active: Boolean
    ): NetworkIdentity.Net? {
        val properties = cm.getLinkProperties(network) ?: return null
        val capabilities = cm.getNetworkCapabilities(network)
        val transports = TRANSPORTS.filter { (id, _) ->
            capabilities != null && try {
                capabilities.hasTransport(id)
            } catch (_: Exception) {
                false
            }
        }.map { it.second }
        val links = properties.linkAddresses.map {
            NetworkIdentity.Link(it.address.address, it.prefixLength)
        }
        val routes = properties.routes.map { route ->
            val unicast = if (Build.VERSION.SDK_INT >= 33) {
                route.type == RouteInfo.RTN_UNICAST
            } else {
                true
            }
            NetworkIdentity.Route(
                route.destination.address.address,
                route.destination.prefixLength,
                route.gateway?.address,
                unicast
            )
        }
        return NetworkIdentity.Net(active, "vpn" in transports, transports, links, routes)
    }

    /** NetworkCapabilities.TRANSPORT_* values and the names descriptions use. */
    private val TRANSPORTS = listOf(
        0 to "cellular", 1 to "wifi", 2 to "bluetooth", 3 to "ethernet", 4 to "vpn",
        5 to "wifiaware", 6 to "lowpan", 8 to "usb", 9 to "thread", 10 to "satellite"
    )

    /** A string resource through the application context; [NOT_READY] before [init]. */
    fun text(resId: Int, vararg args: Any): String =
        try {
            appContext?.getString(resId, *args)
        } catch (_: Exception) {
            null
        } ?: NOT_READY
}
