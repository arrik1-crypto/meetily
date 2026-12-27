package com.meetily.mobile

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * The in-app privacy policy (privacy_policy_body) and the hosted one
 * (docs/privacy-policy.md, the Play listing's privacy URL) must say the same:
 * the same sections in the same order, and the same words in them, apart
 * from how each is set and from what each fills in for itself.
 */
class PrivacyPolicyDriftTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun find(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.isFile }
            ?: run {
                fail("none of ${candidates.toList()} found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    private fun inAppPolicy(): String {
        val file = find(
            "src/main/res/values/strings.xml",
            "app/src/main/res/values/strings.xml",
            "android/app/src/main/res/values/strings.xml"
        )
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(file).getElementsByTagName("string")
        val body = (0 until nodes.length).map { nodes.item(it) as Element }
            .single { it.getAttribute("name") == "privacy_policy_body" }
            .textContent
        return body.replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"")
    }

    private fun hostedPolicy(): String = find(
        "../../docs/privacy-policy.md",
        "../docs/privacy-policy.md",
        "docs/privacy-policy.md"
    ).readText()

    @Test
    fun bothPoliciesHaveTheSameSections() {
        val inApp = inAppPolicy().lines()
            .map { it.trim() }
            .filter { it.length > 2 && it == it.uppercase() && it.any(Char::isLetter) }
        val hosted = hostedPolicy().lines()
            .filter { it.startsWith("## ") }
            .map { it.removePrefix("## ").trim().uppercase() }
        assertTrue(inApp.isNotEmpty())
        assertEquals(hosted, inApp)
    }

    /**
     * Word for word: a change made to one copy only would show the app's
     * users another policy than the web page. The page's title, its date
     * and what follows the last sentence's colon (the support address, and
     * in the app the date) are left out: each copy fills them in for itself.
     */
    @Test
    fun bothPoliciesSayTheSame() {
        val last = "Questions or requests about privacy:"
        val hosted = hostedPolicy()
            .replace(Regex("""(?s)<!--.*?-->"""), "")
            .replace(Regex("""(?s)^# [^\n]*\s+[_*]*Effective date:.*?\n\s*\n"""), "")
            .replace(Regex("""\[([^\]]+)]\(https?://[^)]+\)"""), "$1")
            .replace(Regex("""(?m)^(#+|\s*-) """), "")
            .replace("**", "")
        val inApp = inAppPolicy().replace(Regex("""(?m)^• """), "")
        for (text in listOf(hosted, inApp)) assertEquals(2, text.split(last).size)
        assertEquals(words(hosted.substringBefore(last)), words(inApp.substringBefore(last)))
    }

    /** The words of [text] in one line, whatever its line breaks; a heading is in capitals in the app only. */
    private fun words(text: String): String = text.trim().lowercase().split(Regex("""\s+""")).joinToString(" ")

    /**
     * The build tool stores a longer text as the words STRING_TOO_LARGE and
     * goes on without an error; the screen would show those words.
     */
    @Test
    fun theInAppPolicyIsShortEnoughToBeStored() {
        assertTrue(inAppPolicy().toByteArray().size < 32_767)
    }

    @Test
    fun inAppPolicyIsNotTheTemplateAndNamesItsContact() {
        val body = inAppPolicy()
        assertFalse(body.contains("starting-point", ignoreCase = true))
        assertFalse(body.contains("adapt it", ignoreCase = true))
        // PrivacyActivity fills these with support_email and the effective date.
        assertTrue(body.contains("%1\$s"))
        assertTrue(body.contains("%2\$s"))
    }
}
