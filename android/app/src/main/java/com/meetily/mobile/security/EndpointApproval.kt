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
}
