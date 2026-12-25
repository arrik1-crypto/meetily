package com.meetily.mobile.summarize

/**
 * What the weekly digest does about AI (DigestActivity).
 *
 * The on-device engine writes the digest as soon as the screen opens. With
 * the private endpoint, opening the listing would then send something of
 * every meeting of the week. So that waits for a tap on a button, beside a
 * line that names the host, and goes only to the host the line named.
 * Pure; unit-tested.
 */
internal object DigestOffer {

    enum class Step {
        /** No AI: the offline listing stands. */
        NOTHING,

        /** The digest written, or being written, for this same week is shown. */
        SHOW,

        /** A new digest is written now. */
        WRITE,

        /** The button is offered, with the host it sends to. */
        OFFER,

        /** The endpoint's address has no host to name, and nothing can be sent to it. */
        UNAVAILABLE
    }

    fun step(
        useLlm: Boolean,
        /** There is a digest, or one under way, for exactly this week. */
        known: Boolean,
        onDevice: Boolean,
        /** The host of the endpoint's address now, or null. */
        host: String?,
        /** The host named beside the button as it was tapped; null without a tap. */
        tappedFor: String?,
        /** A run just ended without a digest, and the screen has said so. */
        failed: Boolean
    ): Step = when {
        !useLlm -> Step.NOTHING
        known -> Step.SHOW
        // Only the button tries again; nothing goes round by itself.
        failed && (onDevice || host == null) -> Step.NOTHING
        onDevice -> Step.WRITE
        host == null -> Step.UNAVAILABLE
        host == tappedFor -> Step.WRITE
        else -> Step.OFFER
    }
}
