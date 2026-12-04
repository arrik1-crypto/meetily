package com.meetily.mobile.security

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
