package com.meetily.mobile

import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointApproval.AutoSendQuestion
import com.meetily.mobile.security.EndpointApproval.HttpStep
import com.meetily.mobile.security.EndpointApproval.Kind
import com.meetily.mobile.security.EndpointApproval.ProbeKind
import com.meetily.mobile.security.EndpointApproval.Record
import com.meetily.mobile.security.EndpointApproval.Verdict
import com.meetily.mobile.security.EndpointGuard
import com.meetily.mobile.security.EndpointOrigin
import com.meetily.mobile.security.EndpointTrust
import com.meetily.mobile.security.NetworkIdentity
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Plain http addresses are used only once confirmed, a LAN one only on its
 * networks; the API key and the "send automatically" consent belong to the
 * address they were given for, and Save asks before either moves to another.
 */
class EndpointApprovalTest {

    private val cloud = "https://api.example.com:443"
    private val lan = "http://192.168.1.50:11434"
    private val phone = "http://localhost:11434"

    // --- Plain http ---------------------------------------------------------

    private fun addr(literal: String): InetAddress = InetAddress.getByName(literal)

    private val loopback = listOf(addr("127.0.0.1"))
    private val lanAddress = listOf(addr("192.168.1.50"))
    private val homeNet = "home-fingerprint"
    private val cafeNet = "cafe-fingerprint"

    private fun verdict(
        record: Record,
        addresses: List<InetAddress> = lanAddress,
        origin: String = lan,
        scheme: String = "http",
        network: String = homeNet
    ): Verdict {
        var asked = false
        val result = EndpointApproval.verdict(scheme, origin, addresses, record) {
            asked = true
            network
        }
        if (addresses == loopback) assertFalse("loopback needs no network", asked)
        return result
    }

    @Test
    fun theKindOfAPlainHttpAddress() {
        assertEquals(Kind.HTTP_LOOPBACK, EndpointApproval.kindOf(loopback))
        assertEquals(Kind.HTTP_LOOPBACK, EndpointApproval.kindOf(listOf(addr("::1"))))
        assertEquals(Kind.HTTP_LAN, EndpointApproval.kindOf(lanAddress))
        assertEquals(Kind.HTTP_LAN, EndpointApproval.kindOf(listOf(addr("169.254.1.1"))))
        assertEquals(Kind.HTTP_LAN, EndpointApproval.kindOf(listOf(addr("100.101.1.2"))))
        assertEquals(Kind.HTTP_LAN, EndpointApproval.kindOf(loopback + lanAddress))
        assertEquals(Kind.HTTP_LAN, EndpointApproval.kindOf(emptyList()))
    }

    @Test
    fun httpsIsNeverHeldBack() {
        assertEquals(Verdict.ALLOW, verdict(Record(), scheme = "https", origin = cloud))
    }

    @Test
    fun plainHttpIsRefusedUntilConfirmedForThisOrigin() {
        // Nothing stored: the state after an upgrade.
        assertEquals(Verdict.UNCONFIRMED, verdict(Record()))
        // Confirmed for another address.
        assertEquals(
            Verdict.UNCONFIRMED,
            verdict(Record(phone, "loopback"), addresses = loopback, origin = lan)
        )
        // Confirmed as an address on this phone, now leading to the LAN.
        assertEquals(Verdict.UNCONFIRMED, verdict(Record(lan, "loopback", listOf(homeNet))))
        // Confirmed for the LAN, now leading to this phone.
        assertEquals(
            Verdict.UNCONFIRMED,
            verdict(Record(lan, "lan", listOf(homeNet)), addresses = loopback)
        )
    }

    @Test
    fun aConfirmedAddressOnThisPhoneNeedsNoNetwork() {
        assertEquals(
            Verdict.ALLOW,
            verdict(Record(phone, "loopback"), addresses = loopback, origin = phone)
        )
    }

    @Test
    fun aConfirmedLanAddressIsUsedOnlyOnItsNetworks() {
        val record = Record(lan, "lan", listOf(homeNet))
        assertEquals(Verdict.ALLOW, verdict(record))
        assertEquals(Verdict.OTHER_NETWORK, verdict(record, network = cafeNet))
        assertEquals(Verdict.OTHER_NETWORK, verdict(Record(lan, "lan")))
    }

    @Test
    fun aRefusalIsNotedOnlyForTheOriginItWasFor() {
        val record = Record(lan, "lan", listOf(homeNet))
        assertEquals(cafeNet, EndpointApproval.noteRefused(record, lan, cafeNet)!!.refused)
        assertNull(EndpointApproval.noteRefused(record, phone, cafeNet))
    }

    @Test
    fun changingTheOriginForgetsItsConfirmation() {
        val record = Record(lan, "lan", listOf(homeNet), refused = cafeNet)
        assertEquals(Record(phone), EndpointApproval.afterSave(record, phone, null, null, false))
        // Same origin (only the path changed): kept.
        assertEquals(record, EndpointApproval.afterSave(record, lan, null, null, false))
    }

    @Test
    fun confirmingRecordsTheNetworkAndKeepsTheLastEight() {
        var record = EndpointApproval.afterSave(Record(), lan, "lan", homeNet, false)
        assertEquals(Record(lan, "lan", listOf(homeNet)), record)
        for (i in 1..8) record = EndpointApproval.afterSave(record, lan, "lan", "net$i", false)
        assertEquals(EndpointApproval.MAX_NETWORKS, record.networks.size)
        assertFalse(homeNet in record.networks)
        // A network already listed moves to the end, once.
        record = EndpointApproval.afterSave(record, lan, null, "net2", false)
        assertEquals("net2", record.networks.last())
        assertEquals(1, record.networks.count { it == "net2" })
        // Another kind of notice starts the networks afresh.
        val phoneNow = EndpointApproval.afterSave(record, lan, "loopback", null, false)
        assertEquals(Record(lan, "loopback"), phoneNow)
        // A refusal noted is forgotten once answered.
        val refused = record.copy(refused = cafeNet)
        assertEquals("", EndpointApproval.afterSave(refused, lan, null, null, true).refused)
        assertEquals(cafeNet, EndpointApproval.afterSave(refused, lan, null, null, false).refused)
    }

    private fun step(record: Record, probe: ProbeKind, network: String = homeNet, origin: String = lan) =
        EndpointApproval.httpStep(record, origin, probe, network)

    @Test
    fun saveAsksAboutAnAddressNotConfirmedYet() {
        assertEquals(HttpStep.ASK_LAN, step(Record(), ProbeKind.LAN))
        assertEquals(
            HttpStep.ASK_LAN_UNKNOWN_NETWORK,
            step(Record(), ProbeKind.LAN, network = NetworkIdentity.UNKNOWN)
        )
        assertEquals(HttpStep.ASK_LOOPBACK, step(Record(), ProbeKind.LOOPBACK, origin = phone))
        // Confirmed as the other kind.
        assertEquals(HttpStep.ASK_LAN, step(Record(lan, "loopback"), ProbeKind.LAN))
        assertEquals(
            HttpStep.ASK_LOOPBACK,
            step(Record(phone, "lan", listOf(homeNet)), ProbeKind.LOOPBACK, origin = phone)
        )
    }

    @Test
    fun aConfirmedAddressOnItsNetworkAsksNothing() {
        val record = Record(lan, "lan", listOf(homeNet, cafeNet))
        assertEquals(HttpStep.REFRESH_NETWORK, step(record, ProbeKind.LAN))
        assertEquals(
            HttpStep.NOTHING,
            step(Record(phone, "loopback"), ProbeKind.LOOPBACK, origin = phone)
        )
    }

    @Test
    fun anotherNetworkIsAskedAboutOnlyAfterARefusalThere() {
        val record = Record(lan, "lan", listOf(homeNet))
        // A Save away from home for an unrelated setting asks nothing.
        assertEquals(HttpStep.NOTHING, step(record, ProbeKind.LAN, network = cafeNet))
        // A request was refused on this network since: ask.
        assertEquals(
            HttpStep.ASK_LAN,
            step(record.copy(refused = cafeNet), ProbeKind.LAN, network = cafeNet)
        )
        // Refused somewhere else: not here.
        assertEquals(
            HttpStep.NOTHING,
            step(record.copy(refused = "elsewhere"), ProbeKind.LAN, network = cafeNet)
        )
    }

    @Test
    fun aHostThatCannotBeLookedUpIsSaidAfterSaving() {
        assertEquals(HttpStep.TELL_UNRESOLVED, step(Record(), ProbeKind.UNRESOLVED))
        assertEquals(
            HttpStep.NOTHING,
            step(Record(lan, "lan", listOf(homeNet)), ProbeKind.UNRESOLVED)
        )
        // A public address: the guard refuses plain http there at use.
        assertEquals(HttpStep.NOTHING, step(Record(), ProbeKind.PUBLIC))
    }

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

    @Test
    fun aSwitchAsksAtOnceOnlyAboutTheSavedAddress() {
        // The saved address without a consent: asked, and written at once.
        assertTrue(EndpointApproval.switchAsks(cloud, cloud, consented = false))
        assertFalse(EndpointApproval.switchAsks(cloud, cloud, consented = true))
        // Another address typed but not saved: an answer written now would
        // replace the saved address's consent, and Back keeps that address.
        // Nothing is asked or written; the Save that stores it asks.
        assertFalse(EndpointApproval.switchAsks(lan, cloud, consented = false))
        assertEquals(
            AutoSendQuestion.SUMMARIES,
            question(summaries = true, granted = true, consentOrigin = cloud, plan = lan)
        )
        // No address saved yet, or none in the field.
        assertFalse(EndpointApproval.switchAsks(lan, "", consented = false))
        assertFalse(EndpointApproval.switchAsks(null, cloud, consented = false))
        assertFalse(EndpointApproval.switchAsks(null, "", consented = false))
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

    // --- An approved https certificate ---------------------------------------

    private fun origin(url: String): EndpointOrigin = EndpointOrigin.parse(url)!!

    private val ownServer = origin("https://192.168.1.50:8443/v1")

    @Test
    fun anApprovalAppliesOnlyToHttpsAndItsOwnOrigin() {
        val record = Record(origin = ownServer.key, certificate = "CERT")
        assertEquals("CERT", EndpointApproval.approvedFor(record, ownServer))
        // The path is not part of the origin.
        assertEquals("CERT", EndpointApproval.approvedFor(record, origin("https://192.168.1.50:8443/api")))
        assertEquals("", EndpointApproval.approvedFor(record, origin("https://192.168.1.50:9443/v1")))
        assertEquals("", EndpointApproval.approvedFor(record, origin("https://192.168.1.51:8443/v1")))
        assertEquals("", EndpointApproval.approvedFor(Record(origin = "", certificate = "CERT"), ownServer))
        val http = origin("http://192.168.1.50:8443/v1")
        assertEquals("", EndpointApproval.approvedFor(Record(origin = http.key, certificate = "CERT"), http))
        val phone = origin("https://localhost:8443/v1")
        assertEquals(
            "CERT",
            EndpointApproval.approvedFor(Record(origin = phone.key, certificate = "CERT"), phone)
        )
    }

    @Test
    fun aHostThatIsNotApprovableNeverConsultsAStoredApproval() {
        // A record holding a certificate for exactly that origin is still not
        // used: only Android's own check applies there.
        for (url in listOf(
            "https://nas.lan:8443/v1", "https://ollama.local/v1", "https://8.8.8.8/v1",
            "https://api.example.com/v1", "https://host.example.ts.net/v1"
        )) {
            val o = origin(url)
            val record = Record(origin = o.key, certificate = "CERT")
            assertEquals(url, "", EndpointApproval.approvedFor(record, o))
            var read = false
            assertFalse(url, EndpointApproval.shouldCheckCertificate(true, o, record) { read = true; true })
            assertFalse(url, read)
            // EndpointTrust has no settings in these tests, and reading them
            // would throw: it returns before that.
            assertNull(url, EndpointTrust.approvedCertificate(o))
        }
        // Plain http never carries one either.
        assertNull(EndpointTrust.approvedCertificate(origin("http://192.168.1.50:11434/v1")))
    }

    @Test
    fun anApprovableHostDoesConsultTheSettings() {
        // The counterpart of the test above: here the settings are read,
        // which before EndpointTrust.init refuses rather than guesses.
        for (url in listOf("https://192.168.1.50:8443/v1", "https://localhost:8443/v1")) {
            try {
                EndpointTrust.approvedCertificate(origin(url))
                fail("read before init must refuse")
            } catch (e: EndpointGuard.BlockedEndpointException) {
                assertEquals(EndpointTrust.NOT_READY, e.savedText)
            }
        }
    }

    @Test
    fun saveChecksTheCertificateOnlyWhenThereIsNoUsableApproval() {
        val none = Record(origin = ownServer.key)
        val approved = Record(origin = ownServer.key, certificate = "CERT")
        val readable: (String) -> Boolean = { it == "CERT" }
        assertTrue(EndpointApproval.shouldCheckCertificate(true, ownServer, none, readable))
        // An approval for the unchanged origin: no check, no handshake.
        assertFalse(EndpointApproval.shouldCheckCertificate(true, ownServer, approved, readable))
        // One that cannot be read is checked again.
        assertTrue(
            EndpointApproval.shouldCheckCertificate(
                true, ownServer, approved.copy(certificate = "BROKEN"), readable
            )
        )
        // The origin changed: the approval was for another server.
        assertTrue(
            EndpointApproval.shouldCheckCertificate(
                true, origin("https://192.168.1.60:8443/v1"), approved, readable
            )
        )
        // Not in use, no address, plain http: nothing to check.
        assertFalse(EndpointApproval.shouldCheckCertificate(false, ownServer, none, readable))
        assertFalse(EndpointApproval.shouldCheckCertificate(true, null, none, readable))
        assertFalse(
            EndpointApproval.shouldCheckCertificate(true, origin("http://192.168.1.50/v1"), none, readable)
        )
        assertTrue(
            EndpointApproval.shouldCheckCertificate(true, origin("https://localhost:8443/v1"), none, readable)
        )
    }

    @Test
    fun theCertificateStepOfASave() {
        val readable: (String) -> Boolean = { it == "OLD" || it == "NEW" }
        val stored = Record(origin = ownServer.key, certificate = "OLD")
        assertEquals("NEW", EndpointApproval.withCertificate(stored, "NEW", readable).certificate)
        assertEquals(stored, EndpointApproval.withCertificate(stored, null, readable))
        assertEquals(
            "",
            EndpointApproval.withCertificate(stored.copy(certificate = "BROKEN"), null, readable).certificate
        )
        assertEquals(Record(), EndpointApproval.withCertificate(Record(), null) { false })
        // A new origin starts without the old one's approval.
        val moved = EndpointApproval.afterSave(stored, "https://192.168.1.60:8443", null, null, false)
        assertEquals("", EndpointApproval.withCertificate(moved, null, readable).certificate)
        // The same origin keeps it, also when Use AI is off and nothing is asked.
        val kept = EndpointApproval.afterSave(stored, ownServer.key, null, null, false)
        assertEquals("OLD", EndpointApproval.withCertificate(kept, null, readable).certificate)
    }
}
