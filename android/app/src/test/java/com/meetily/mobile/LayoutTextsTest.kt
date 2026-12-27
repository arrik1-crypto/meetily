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
 * A text that a layout, a menu or the manifest names is shown as it is
 * written: only code that formats a text turns "%%" into a percent sign and
 * fills a place such as "%1$s". Both would be read by the user.
 */
class LayoutTextsTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun main(): File =
        listOf("src/main", "app/src/main", "android/app/src/main").map(::File)
            .firstOrNull { File(it, "res/values/strings.xml").isFile }
            ?: run {
                fail("src/main not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    /** Whether [text] is written for code that formats it. */
    private fun toBeFormatted(text: String): Boolean = FORMAT.containsMatchIn(text)

    /** Every string of the values files, by name. */
    private fun strings(): Map<String, String> =
        File(main(), "res").listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("values") }
            .flatMap { dir -> dir.listFiles().orEmpty().filter { it.extension == "xml" } }
            .flatMap { file ->
                val found = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                    .documentElement.getElementsByTagName("string")
                (0 until found.length).map { found.item(it) as Element }
                    .map { it.getAttribute("name") to it.textContent }
            }.toMap()

    @Test
    fun aTextALayoutShowsIsWrittenAsItIsRead() {
        for (text in listOf("%1\$d%% done", "about 40%% of it", "%s", "Item %d of 3", "%1\$s: %2\$.1f")) {
            assertTrue(text, toBeFormatted(text))
        }
        for (text in listOf("about 4% of the battery an hour", "40% discount", "100%", "No percent")) {
            assertFalse(text, toBeFormatted(text))
        }

        val strings = strings()
        val resources = File(main(), "res").walkTopDown()
            .filter { it.extension == "xml" && !it.parentFile.name.startsWith("values") }.toList()
        val named = (resources + File(main(), "AndroidManifest.xml")).flatMap { file ->
            Regex("""@string/([A-Za-z0-9_]+)""").findAll(file.readText()).map { file.name to it.groupValues[1] }
        }
        assertTrue("only ${named.size} texts found", named.size > 300)
        assertTrue(named.any { it == "activity_settings.xml" to "live_transcription_summary" })
        assertEquals(
            emptyList<String>(),
            named.filter { (_, name) -> strings[name]?.let { toBeFormatted(it) } ?: false }
                .map { (file, name) -> "$file: $name: ${strings[name]}" }
        )
        assertEquals("a text no values file has", emptyList<Any>(), named.filter { it.second !in strings })
    }

    private companion object {
        /** A doubled percent sign, or a place to fill as this app writes them. */
        val FORMAT = Regex("""%(?:%|\d+\$|[sd]\b)""")
    }
}
