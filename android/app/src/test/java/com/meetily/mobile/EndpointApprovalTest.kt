package com.meetily.mobile

import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointApproval.AutoSendQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The API key and the "send automatically" consent belong to the address
 * they were given for, and Save asks before either moves to another.
 */
class EndpointApprovalTest {

    private val cloud = "https://api.example.com:443"
    private val lan = "http://192.168.1.50:11434"
    private val phone = "http://localhost:11434"

    // --- The key ------------------------------------------------------------

    @Test
    fun theKeyGoesOnlyToTheOriginItWasEnteredFor() {
        assertTrue(EndpointApproval.sendKey("sk-1", cloud, cloud))
        assertFalse(EndpointApproval.sendKey("sk-1", cloud, phone))
        assertFalse(EndpointApproval.sendKey("sk-1", "", cloud))
        assertFalse(EndpointApproval.sendKey("", cloud, cloud))
    }

    @Test
    fun saveAsksBeforeAStoredKeyMovesToAnotherAddress() {
        // The key in the field is the stored one, bound to the cloud.
        assertTrue(EndpointApproval.needsKeyQuestion("sk-1", "sk-1", cloud, phone))
        // Same origin (only the path changed): no question.
        assertFalse(EndpointApproval.needsKeyQuestion("sk-1", "sk-1", cloud, cloud))
        // A key typed on this visit is meant for the address beside it.
        assertFalse(EndpointApproval.needsKeyQuestion("sk-2", "sk-1", cloud, phone))
        // No key, or no address to send it to.
        assertFalse(EndpointApproval.needsKeyQuestion("", "", cloud, phone))
        assertFalse(EndpointApproval.needsKeyQuestion("sk-1", "sk-1", cloud, null))
        // A key saved while there was no address binds silently.
        assertFalse(EndpointApproval.needsKeyQuestion("sk-1", "sk-1", "", phone))
    }

    @Test
    fun theKeysOriginAfterASaveThatDidNotAsk() {
        assertEquals("", EndpointApproval.keyOriginAfterSave("", "sk-1", cloud, cloud))
        assertEquals(phone, EndpointApproval.keyOriginAfterSave("sk-2", "sk-1", cloud, phone))
        assertEquals("", EndpointApproval.keyOriginAfterSave("sk-2", "sk-1", cloud, null))
        assertEquals(cloud, EndpointApproval.keyOriginAfterSave("sk-1", "sk-1", cloud, cloud))
        assertEquals(cloud, EndpointApproval.keyOriginAfterSave("sk-1", "sk-1", cloud, null))
        // Saved earlier with no address: the first address saved with it.
        assertEquals(lan, EndpointApproval.keyOriginAfterSave("sk-1", "sk-1", "", lan))
        assertEquals("", EndpointApproval.keyOriginAfterSave("sk-1", "sk-1", "", null))
    }

    // --- The consent --------------------------------------------------------

    @Test
    fun aConsentIsValidForItsOwnOriginOnly() {
        assertTrue(EndpointApproval.consentValid(true, cloud, cloud))
        assertFalse(EndpointApproval.consentValid(true, cloud, phone))
        assertFalse(EndpointApproval.consentValid(true, "", ""))
        assertFalse(EndpointApproval.consentValid(false, cloud, cloud))
    }

    private fun question(
        summaries: Boolean = false,
        titles: Boolean = false,
        useLlm: Boolean = true,
        engine: String = "endpoint",
        granted: Boolean = false,
        consentOrigin: String = "",
        plan: String? = phone
    ) = EndpointApproval.autoSendQuestion(
        summaries, titles, useLlm, engine, granted, consentOrigin, plan
    )

    @Test
    fun saveAsksWhenTheConsentWasGivenForAnotherAddress() {
        assertEquals(
            AutoSendQuestion.SUMMARIES,
            question(summaries = true, granted = true, consentOrigin = cloud)
        )
        assertEquals(
            AutoSendQuestion.TITLES,
            question(titles = true, granted = true, consentOrigin = cloud)
        )
        // Summaries first when both are on.
        assertEquals(
            AutoSendQuestion.SUMMARIES,
            question(summaries = true, titles = true, granted = true, consentOrigin = cloud)
        )
        // Given for this address: nothing to ask.
        assertEquals(
            AutoSendQuestion.NONE,
            question(summaries = true, titles = true, granted = true, consentOrigin = phone)
        )
    }

    @Test
    fun aSwitchTurnedOnBeforeTheAddressExistedIsAskedAboutAtTheSaveThatStoresIt() {
        assertEquals(AutoSendQuestion.SUMMARIES, question(summaries = true))
        assertEquals(AutoSendQuestion.TITLES, question(titles = true))
    }

    @Test
    fun withNoAddressThereIsNothingToConsentTo() {
        // The empty-field case: no dialog, nothing granted.
        assertEquals(AutoSendQuestion.NONE, question(summaries = true, titles = true, plan = null))
    }

    @Test
    fun nothingIsAskedWhereNothingWouldBeSent() {
        assertEquals(AutoSendQuestion.NONE, question(summaries = true, useLlm = false))
        assertEquals(AutoSendQuestion.NONE, question(summaries = true, engine = "local"))
        assertEquals(AutoSendQuestion.NONE, question())
    }

    @Test
    fun keepingTitlesOnTheDeviceIsNotAskedAgainForTheSameAddress() {
        // Declined for this origin: stored as not granted, with the origin.
        assertEquals(AutoSendQuestion.NONE, question(titles = true, consentOrigin = phone))
        // Until the address changes.
        assertEquals(
            AutoSendQuestion.TITLES,
            question(titles = true, consentOrigin = phone, plan = lan)
        )
        // A summaries switch still on is never left standing down unasked.
        assertEquals(
            AutoSendQuestion.SUMMARIES,
            question(summaries = true, titles = true, consentOrigin = phone)
        )
    }

    // --- The upgrade --------------------------------------------------------

    @Test
    fun theUpgradeBindsTheKeyAndAnHttpsConsentToTheSavedAddress() {
        val https = EndpointApproval.upgradeBindings("https://api.example.com/v1", "sk-1", true)
        assertEquals(cloud, https.keyOrigin)
        assertEquals(cloud, https.consentOrigin)
        assertFalse(https.withdrawConsent)
    }

    @Test
    fun theUpgradeWithdrawsAConsentForPlainHttp() {
        val http = EndpointApproval.upgradeBindings("http://localhost:11434/v1", "sk-1", true)
        assertEquals(phone, http.keyOrigin)
        assertNull(http.consentOrigin)
        assertTrue(http.withdrawConsent)
    }

    @Test
    fun theUpgradeBindsNothingThatWasNotThere() {
        val none = EndpointApproval.upgradeBindings("https://api.example.com/v1", "", false)
        assertNull(none.keyOrigin)
        assertNull(none.consentOrigin)
        assertFalse(none.withdrawConsent)
        // A key with no usable address: bound to none, so the first Save binds it.
        val noAddress = EndpointApproval.upgradeBindings("", "sk-1", true)
        assertEquals("", noAddress.keyOrigin)
        assertTrue(noAddress.withdrawConsent)
    }
}
