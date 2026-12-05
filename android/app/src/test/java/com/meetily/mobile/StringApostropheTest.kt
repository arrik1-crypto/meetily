package com.meetily.mobile

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * AAPT2 refuses a string resource with an apostrophe that is neither
 * escaped with a backslash nor inside double quotes ("unescaped apostrophe
 * in string"), and with it assembleRelease and bundleRelease: no APK or app
 * bundle can be built. The unit tests never compile resources, so this
 * reads every res/values* file and holds each string, plurals item and
 * string-array item to that rule.
 */
class StringApostropheTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun moduleDir(): File =
        listOf(".", "app", "android/app").map(::File)
            .firstOrNull { File(it, "src/main/res/values/strings.xml").isFile }
            ?: run {
                fail("src/main/res not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    /** Every values file of every source set. */
    private fun valueFiles(): List<File> =
        File(moduleDir(), "src").listFiles().orEmpty()
            .flatMap { File(it, "res").listFiles().orEmpty().toList() }
            .filter { it.isDirectory && it.name.startsWith("values") }
            .flatMap { dir -> dir.listFiles().orEmpty().filter { it.name.endsWith(".xml") } }
            .sortedBy { it.path }

    /**
     * True when [value] has an apostrophe AAPT2 refuses: one without a
     * backslash before it, in a value not wholly inside double quotes.
     */
    private fun unescapedApostrophe(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) return false
        var i = 0
        while (i < value.length) {
            when (value[i]) {
                '\\' -> i += 2
                '\'' -> return true
                else -> i++
            }
        }
        return false
    }

    @Test
    fun theRuleIsAapt2s() {
        assertTrue(unescapedApostrophe("Couldn't reach it"))
        assertTrue(unescapedApostrophe("It's"))
        assertTrue(unescapedApostrophe("A backslash \\\\'s own escape leaves it bare"))
        assertTrue(unescapedApostrophe("\"Half\" quoted isn't enough"))
        assertFalse(unescapedApostrophe("Couldn\\'t reach it"))
        assertFalse(unescapedApostrophe("\"Couldn't reach it\""))
        assertFalse(unescapedApostrophe("  \"Quoted, with spaces around: it's fine\"\n  "))
        assertFalse(unescapedApostrophe("No apostrophe, and a typographic one: it’s"))
        assertFalse(unescapedApostrophe("Ends with an escaped backslash \\\\"))
    }

    @Test
    fun noStringHasAnApostropheAapt2Refuses() {
        val files = valueFiles()
        assertTrue("no values files found", files.any { it.name == "strings.xml" })
        val offenders = mutableListOf<String>()
        var checked = 0
        for (file in files) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(file).documentElement
            val strings = root.getElementsByTagName("string")
            val items = root.getElementsByTagName("item")
            val values = (0 until strings.length).map { strings.item(it) as Element } +
                (0 until items.length).map { items.item(it) as Element }
                    .filter { (it.parentNode as? Element)?.tagName in LISTS }
            for (element in values) {
                checked++
                if (unescapedApostrophe(element.textContent)) {
                    val name = element.getAttribute("name").ifEmpty {
                        (element.parentNode as Element).getAttribute("name")
                    }
                    offenders += "${file.parentFile.name}/${file.name}: $name: ${element.textContent}"
                }
            }
        }
        assertTrue("only $checked values were read", checked > 500)
        assertTrue(
            "Write \\' for each apostrophe in:\n" + offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    private companion object {
        /** Lists whose items are strings: the item is the value. */
        val LISTS = setOf("plurals", "string-array", "array")
    }
}
