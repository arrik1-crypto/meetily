package com.meetily.mobile.llm

import com.meetily.mobile.security.EndpointApproval

/**
 * The AI engine as the Settings screen shows it, and when a choice made
 * there goes into use.
 *
 * The on-device engine does at the tap: it can only make the app send less.
 * The private endpoint waits for Save, like the address it sends to. Stored
 * at the tap, it put an address saved long ago back in use for someone who
 * only looked at it and left with Back.
 *
 * Pure, over the stored engine ([stored], [store]); unit-tested.
 */
class EngineChoice(
    private val stored: () -> String,
    private val store: (String) -> Unit,
    /** As saved before the screen was re-created; see [pending]. */
    pending: Boolean = false
) {

    /** The endpoint was chosen on this screen in place of the on-device engine, and not saved from it. */
    private var chosen = pending

    /**
     * The endpoint chosen on this screen still waits for Save. It stays
     * chosen when something else stores the on-device engine meanwhile
     * (OnDeviceAiSetup), and waits no longer once another Settings screen
     * has put the endpoint in use.
     */
    val pending: Boolean
        get() = chosen && EngineRouting.staysOnDevice(stored())

    /** The engine this screen shows: the endpoint chosen here, else the stored one. */
    val shown: String
        get() = if (pending) ENDPOINT else stored()

    /** Whether the engine this screen shows stays on this phone. */
    val onDevice: Boolean
        get() = EngineRouting.staysOnDevice(shown)

    /** A tap on one of the two engines. */
    fun choose(onDevice: Boolean) {
        if (onDevice) store(ON_DEVICE)
        chosen = !onDevice && EngineRouting.staysOnDevice(stored())
    }

    /** Save: the endpoint chosen here goes into use. */
    fun save() {
        if (pending) store(ENDPOINT)
        chosen = false
    }

    /**
     * The automatic-send question a Save asks with the engine shown here;
     * see EndpointApproval.autoSendQuestion. A consent or a refusal stored
     * so far does not count when this Save changes the engine: the change
     * withdraws it (AppSettings.llmEngine).
     */
    fun autoSendQuestion(
        summariesOn: Boolean,
        titlesOn: Boolean,
        useLlm: Boolean,
        granted: Boolean,
        consentOrigin: String,
        planOrigin: String?
    ): EndpointApproval.AutoSendQuestion = EndpointApproval.autoSendQuestion(
        summariesOn, titlesOn, useLlm, shown,
        granted && !pending, if (pending) "" else consentOrigin, planOrigin
    )

    private companion object {
        /** The values of AppSettings.llmEngine. */
        const val ON_DEVICE = "local"
        const val ENDPOINT = "endpoint"
    }
}
