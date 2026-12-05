package com.meetily.mobile.security

import java.net.InetAddress

/**
 * The decisions about who may receive what at the AI endpoint, as pure
 * functions of what is stored and what was typed. EndpointTrust and the
 * Settings screen feed them; LlmClient acts on the answer. Unit-tested.
 */
object EndpointApproval {

    /**
     * Whether [key] can go in an Authorization header as it is: printable
     * ASCII without spaces, which is what every provider's keys are made of.
     * A line break pasted from wrapped text is refused here, before the
     * platform refuses the header with a message that quotes the key.
     */
    fun isValidKey(key: String): Boolean = key.all { it in '!'..'~' }

    // --- Plain http -------------------------------------------------------

    /**
     * Where a plain http address leads. [ack] is what its confirmation
     * stores: the notice for an address on the phone and the one for the LAN
     * say different things, so one does not stand in for the other.
     */
    enum class Kind(val ack: String) {
        HTTP_LAN("lan"),
        HTTP_LOOPBACK("loopback")
    }

    /** Networks remembered for one address; the one confirmed longest ago goes first. */
    const val MAX_NETWORKS = 8

    /**
     * What is stored about the address in use: for plain http its
     * confirmation, for https a certificate the user approved.
     */
    data class Record(
        /** The EndpointOrigin key the rest belongs to. */
        val origin: String = "",
        /** "", or the [Kind.ack] of the notice accepted for [origin]. */
        val httpAck: String = "",
        /** NetworkIdentity fingerprints confirmed for a LAN address, oldest first. */
        val networks: List<String> = emptyList(),
        /**
         * The fingerprint of a network a request to [origin] was refused on
         * since the last answer at Save; "" for none.
         */
        val refused: String = "",
        /**
         * The server certificate approved for [origin] (EndpointCertificate
         * .encode), "" for none. Only an https [origin] whose host is
         * EndpointCertificate.approvable ever has one.
         */
        val certificate: String = ""
    )

    enum class Verdict { ALLOW, UNCONFIRMED, OTHER_NETWORK }

    /** [addresses] are the vetted ones of a plain http address. */
    fun kindOf(addresses: List<InetAddress>): Kind =
        if (addresses.isNotEmpty() && addresses.all { it.isLoopbackAddress }) {
            Kind.HTTP_LOOPBACK
        } else {
            Kind.HTTP_LAN
        }

    /**
     * Whether a request to [originKey] may go now. https always may: the
     * certificate says who answers. Plain http only once confirmed in
     * Settings for this origin, as the kind it leads to now (a name confirmed
     * as a LAN address that now leads to this phone, or the reverse, is not
     * what was confirmed); a LAN address only on a network confirmed for it.
     * [network] is asked only for that last step.
     */
    fun verdict(
        scheme: String,
        originKey: String,
        addresses: List<InetAddress>,
        record: Record,
        network: () -> String
    ): Verdict {
        if (scheme != "http") return Verdict.ALLOW
        if (record.origin != originKey) return Verdict.UNCONFIRMED
        val kind = kindOf(addresses)
        if (record.httpAck != kind.ack) return Verdict.UNCONFIRMED
        if (kind == Kind.HTTP_LOOPBACK) return Verdict.ALLOW
        return if (network() in record.networks) Verdict.ALLOW else Verdict.OTHER_NETWORK
    }

    /** [record] with [network] noted as refused for [originKey]; null when the record is another origin's. */
    fun noteRefused(record: Record, originKey: String, network: String): Record? =
        if (record.origin == originKey) record.copy(refused = network) else null

    /** What Save found when it looked the plain http host up. */
    enum class ProbeKind { LOOPBACK, LAN, PUBLIC, UNRESOLVED }

    /** What Save does about a plain http address. */
    enum class HttpStep {
        /** Nothing to ask or record. */
        NOTHING,

        /** Confirmed for this network already: it moves to the end of the list. */
        REFRESH_NETWORK,

        /** The notice for an address on this phone. */
        ASK_LOOPBACK,

        /** The notice for a LAN address, confirming the network the phone is on. */
        ASK_LAN,

        /** As [ASK_LAN], when the network the phone is on could not be told. */
        ASK_LAN_UNKNOWN_NETWORK,

        /** Saved, and the host could not be looked up: said after saving. */
        TELL_UNRESOLVED
    }

    /**
     * Save's step for a plain http [originKey] given the stored [record] and
     * what the lookup found ([probe], and [network] for a LAN address).
     *
     * A LAN address is asked about when it has no confirmation yet; when it
     * has one and this network is among its networks, nothing is asked and
     * the network moves to the end of the list; when this network is not,
     * Save asks only if a request was refused on this very network since the
     * last answer. Otherwise a Save made away from home, for any other
     * setting, would ask every time and train the tap.
     */
    fun httpStep(record: Record, originKey: String, probe: ProbeKind, network: String): HttpStep {
        val same = record.origin == originKey
        val ask = if (network == NetworkIdentity.UNKNOWN) {
            HttpStep.ASK_LAN_UNKNOWN_NETWORK
        } else {
            HttpStep.ASK_LAN
        }
        return when (probe) {
            ProbeKind.PUBLIC -> HttpStep.NOTHING
            ProbeKind.UNRESOLVED ->
                if (same && record.httpAck.isNotEmpty()) HttpStep.NOTHING else HttpStep.TELL_UNRESOLVED
            ProbeKind.LOOPBACK ->
                if (same && record.httpAck == Kind.HTTP_LOOPBACK.ack) {
                    HttpStep.NOTHING
                } else {
                    HttpStep.ASK_LOOPBACK
                }
            ProbeKind.LAN -> when {
                !same || record.httpAck != Kind.HTTP_LAN.ack -> ask
                network in record.networks -> HttpStep.REFRESH_NETWORK
                record.refused.isNotEmpty() && record.refused == network -> ask
                else -> HttpStep.NOTHING
            }
        }
    }

    /**
     * The record after a Save of [originKey]. A new origin starts afresh:
     * the confirmation, networks and approved certificate of another
     * address are not this one's.
     * [ack], when it differs from the one stored, replaces it and empties the
     * networks; [network] is added, or moved to the end, keeping the last
     * [MAX_NETWORKS]; [clearRefused] forgets the noted refusal.
     */
    fun afterSave(
        record: Record,
        originKey: String,
        ack: String?,
        network: String?,
        clearRefused: Boolean
    ): Record {
        var out = if (record.origin == originKey) record else Record(origin = originKey)
        if (ack != null && ack != out.httpAck) out = out.copy(httpAck = ack, networks = emptyList())
        if (network != null) {
            out = out.copy(networks = (out.networks.filter { it != network } + network).takeLast(MAX_NETWORKS))
        }
        if (clearRefused) out = out.copy(refused = "")
        return out
    }

    // --- An approved https certificate ------------------------------------

    /**
     * The certificate stored for [origin], "" when none applies. Only an
     * https address whose host is EndpointCertificate.approvable can have
     * one, and only the origin it was approved for. Any other host gets
     * Android's own check whatever is stored: for it the record is not read.
     */
    fun approvedFor(record: Record, origin: EndpointOrigin): String {
        if (origin.scheme != "https" || !EndpointCertificate.approvable(origin.host)) return ""
        return if (record.origin == origin.key) record.certificate else ""
    }

    /**
     * Whether Save checks the certificate of [origin]'s server: while it is
     * the endpoint in use ([inUse]), for an https address whose host is
     * approvable, when no certificate approved for it can be read
     * ([readable]). Nothing is checked while one can: replacing an approval
     * is Forget certificate, then Save. Any other host returns before the
     * record is read, with no lookup.
     */
    fun shouldCheckCertificate(
        inUse: Boolean,
        origin: EndpointOrigin?,
        record: Record,
        readable: (String) -> Boolean
    ): Boolean {
        if (!inUse || origin == null) return false
        if (origin.scheme != "https" || !EndpointCertificate.approvable(origin.host)) return false
        val stored = approvedFor(record, origin)
        return stored.isEmpty() || !readable(stored)
    }

    /**
     * [record] after the certificate step of a Save: the certificate
     * approved in this Save ([approved]), else the stored one while it can
     * be read ([readable]), else none. A stored value that cannot be read
     * is cleared, so the next Save checks the server again.
     */
    fun withCertificate(record: Record, approved: String?, readable: (String) -> Boolean): Record =
        when {
            approved != null -> record.copy(certificate = approved)
            record.certificate.isNotEmpty() && !readable(record.certificate) ->
                record.copy(certificate = "")
            else -> record
        }

    // --- The API key's origin ---------------------------------------------

    /**
     * Whether the stored [key] goes with a request to [originKey]: only to
     * the origin it was entered or approved for ([keyOrigin]). A cloud key
     * left in the field when the address moved to a server on the phone or
     * the LAN stays with the cloud.
     */
    fun sendKey(key: String, keyOrigin: String, originKey: String): Boolean =
        key.isNotEmpty() && keyOrigin.isNotEmpty() && keyOrigin == originKey

    /**
     * Whether Save asks before the stored key goes to a new address: the
     * key in the field is the stored one, untouched, and it belongs to
     * another origin than the one being saved ([originKey], null when the
     * address has none). A key typed on this visit is taken as meant for
     * the address beside it.
     */
    fun needsKeyQuestion(
        fieldKey: String,
        storedKey: String,
        storedKeyOrigin: String,
        originKey: String?
    ): Boolean = originKey != null && fieldKey.isNotEmpty() && fieldKey == storedKey &&
        storedKeyOrigin.isNotEmpty() && storedKeyOrigin != originKey

    /**
     * The origin the key belongs to after a Save that did not need to ask
     * ([needsKeyQuestion] false): none for no key; the address saved with
     * it for a key typed on this visit; otherwise the one it had, or, for a
     * key saved while there was no address, the first address saved with it.
     */
    fun keyOriginAfterSave(
        fieldKey: String,
        storedKey: String,
        storedKeyOrigin: String,
        originKey: String?
    ): String = when {
        fieldKey.isEmpty() -> ""
        fieldKey != storedKey -> originKey ?: ""
        storedKeyOrigin.isNotEmpty() -> storedKeyOrigin
        else -> originKey ?: ""
    }

    // --- "Send automatically" ---------------------------------------------

    /**
     * Whether automatic summaries and titles may send to [originKey]: the
     * consent was given ([granted]) for exactly that origin.
     */
    fun consentValid(granted: Boolean, consentOrigin: String, originKey: String): Boolean =
        granted && consentOrigin.isNotEmpty() && consentOrigin == originKey

    /** Which automatic-send question Save asks, if any. */
    enum class AutoSendQuestion { NONE, SUMMARIES, TITLES }

    /**
     * The automatic-send question for a Save of [planOrigin] (null when the
     * address has none: there is no host to consent to yet).
     *
     * Asked only while it means something: Use AI on, the endpoint engine,
     * a switch on, and no consent for this origin, whether it was given for
     * another address or never. The summaries switch comes first; declining
     * it turns the switch off. A "keep on device" for titles is stored as a
     * withdrawn consent with this origin ([granted] false, [consentOrigin]
     * the same), and is not asked about again at Save until the address
     * changes; turning the switch on again asks through its own dialog.
     */
    fun autoSendQuestion(
        summariesOn: Boolean,
        titlesOn: Boolean,
        useLlm: Boolean,
        engine: String,
        granted: Boolean,
        consentOrigin: String,
        planOrigin: String?
    ): AutoSendQuestion {
        if (!useLlm || engine == "local" || planOrigin == null) return AutoSendQuestion.NONE
        if (consentValid(granted, consentOrigin, planOrigin)) return AutoSendQuestion.NONE
        if (summariesOn) return AutoSendQuestion.SUMMARIES
        val declinedHere = !granted && consentOrigin == planOrigin
        if (titlesOn && !declinedHere) return AutoSendQuestion.TITLES
        return AutoSendQuestion.NONE
    }

    /**
     * Whether turning on an automatic-send switch asks at once about
     * [fieldOrigin], the address in the field (null when it has none). Its
     * answer is written at once, into the one consent there is, so it is
     * asked only for the saved address ([savedOrigin]) without a consent
     * ([consented]). For an address not saved yet, an answer would replace
     * the saved address's consent while Back keeps that address; the Save
     * that stores the new one asks instead ([autoSendQuestion]).
     */
    fun switchAsks(fieldOrigin: String?, savedOrigin: String, consented: Boolean): Boolean =
        fieldOrigin != null && fieldOrigin == savedOrigin && !consented

    /** What the one-time upgrade step binds; see [upgradeBindings]. */
    class Upgrade(
        /** The stored key's origin, or null to leave it unset. */
        val keyOrigin: String?,
        /** The consent's origin, or null to leave the consent as it is. */
        val consentOrigin: String?,
        /** Withdraw the consent instead of binding it. */
        val withdrawConsent: Boolean
    )

    /**
     * The one-time upgrade from an install that kept one key and one
     * consent for the endpoint engine: both are bound to the address saved
     * now ([savedUrl]). A consent is carried over only for an https
     * address. For plain http it is withdrawn: it may have been given for
     * another address before this one was typed in, and automatic sending
     * waits until Save asks about this address.
     */
    fun upgradeBindings(savedUrl: String, storedKey: String, consentGranted: Boolean): Upgrade {
        val origin = EndpointOrigin.parse(savedUrl)
        val keyOrigin = if (storedKey.isNotBlank()) origin?.key ?: "" else null
        return when {
            !consentGranted -> Upgrade(keyOrigin, null, withdrawConsent = false)
            origin != null && origin.scheme == "https" ->
                Upgrade(keyOrigin, origin.key, withdrawConsent = false)
            else -> Upgrade(keyOrigin, null, withdrawConsent = true)
        }
    }
}
