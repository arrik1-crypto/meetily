package com.meetily.mobile

import com.meetily.mobile.data.CalendarHelper
import com.meetily.mobile.data.PlainLine
import java.io.File
import java.util.Locale
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A guest's name from the calendar never holds an e-mail address; everything else reads as it did. */
class GuestNameTest {

    private fun assertNames(vararg cases: Pair<String, String>) {
        for ((given, kept) in cases) assertEquals(given, kept, CalendarHelper.cleanName(given))
    }

    // --- The name column ---------------------------------------------------------------

    @Test
    fun anAddressGivenAsTheNameMakesAName() = assertNames(
        "jane@example.com" to "Jane",
        " Jane.Doe@Example.COM " to "Jane Doe",
        "jane_doe-smith@example.com" to "Jane Doe Smith",
        "'jane@example.com'" to "Jane",
        "\"jane@example.com\"" to "Jane",
        "“jane@example.com”" to "Jane",
        "<jane@example.com>" to "Jane",
        "(<jane@example.com>)" to "Jane",
        "mailto:jane.doe@example.com" to "Jane Doe",
        "<MAILTO:jane@example.com>" to "Jane",
        "mailto: jane@example.com" to "Jane",
        "SMTP:jane@example.com" to "Jane",
        "https://meet.example.com/jane@example.com" to "Jane",
        "jane@example.com, john@example.com" to "Jane",
        "- jane@example.com -" to "Jane",
        // Characters that nobody sees do not hide it.
        "jane\u200B@\u202Eexample.com" to "Jane",
        "jane@example.com\u0000" to "Jane"
    )

    @Test
    fun oddAddressesNeverComeBackAsTheyAre() = assertNames(
        "jane+news@example.com" to "Jane",
        "\"jane doe\"@example.com" to "Jane Doe",
        "\"jane@home\"@example.com" to "Jane",
        "12345678@example.com" to "12345678",
        "+491701234567@example.com" to "+491701234567",
        "jane@localhost" to "Jane",
        "Jane@Corp" to "Jane",
        "Jane <Jane@Corp>" to "Jane",
        "jane@[192.168.1.20]" to "Jane",
        "jane@[192.168.1.20" to "Jane",
        "jürgen.müller@exämple.de" to "Jürgen Müller",
        "用户@例子.公司" to "用户",
        "jane＠example.com" to "Jane",
        "ｊａｎｅ＠ｅｘａｍｐｌｅ．ｃｏｍ" to "Ｊａｎｅ",
        "jane@@example.com" to "Jane",
        "jane@example.com@example.org" to "Jane",
        "jane%example.com@example.org" to "Jane",
        "jane=example.com@lists.example.org" to "Jane",
        "jane.doe_example.com#EXT#@example.onmicrosoft.com" to "Jane Doe",
        "@jane@social.example" to "Jane",
        // Nothing before the sign that can be read: no name.
        "_-_@example.com" to "",
        "!!!@example.com" to "",
        "\"\"@example.com" to ""
    )

    @Test
    fun theWordsAroundAnAddressAreTheName() = assertNames(
        "Jane <jane@example.com>" to "Jane",
        "Jane Doe (jane@example.com)" to "Jane Doe",
        "Jane Doe [jane@example.com]" to "Jane Doe",
        "Jane Doe - jane@example.com" to "Jane Doe",
        "Jane Doe, jane.doe@example.com" to "Jane Doe",
        "Jane Doe\njane.doe@example.com" to "Jane Doe",
        "Jane Doe <jane@example.com" to "Jane Doe",
        "Jane Doe <jane@exam" to "Jane Doe",
        "Jane<jane@example.com>" to "Jane",
        "\"Jane Doe\" <jane@example.com>" to "Jane Doe",
        "'Jane Doe' <jane@example.com>" to "Jane Doe",
        "jane@example.com (Jane Doe)" to "Jane Doe",
        "\"Doe, Jane\" <jane@example.com>" to "Doe, Jane",
        "Jane \"JD\" Doe <jane@example.com>" to "Jane \"JD\" Doe",
        "Jane Doe (Acme) <jane@example.com>" to "Jane Doe (Acme)",
        "Jane Doe <jane@example.com> (Acme)" to "Jane Doe (Acme)",
        "Jane Doe (Acme, jane@example.com)" to "Jane Doe (Acme)",
        "Jane Doe (jane@example.com, Acme)" to "Jane Doe (Acme)",
        "Jane Doe (jane@example.com, jane@example.org)" to "Jane Doe",
        "Jane Doe (<jane@example.com>)" to "Jane Doe",
        "Shaun O'Neil <o'neil@example.com>" to "Shaun O'Neil",
        "'t Hooft <hooft@example.com>" to "'t Hooft",
        "Jane D. <jane@example.com>" to "Jane D.",
        "田中（tanaka@example.com）" to "田中",
        "😀 Jane <jane@example.com>" to "😀 Jane",
        // How the invitation came is not who it is from.
        "'jane@example.com' via Google Calendar" to "Jane via Google Calendar"
    )

    @Test
    fun aNameWithTheSignInItIsNotAnAddress() = assertNames(
        *listOf(
            "Team @ Berlin", "Jane @ Example.com", "R&D @ HQ", "@jane", "Jane (@jane)", "Jane Doe @Acme", "jane@", "@",
            "M@tt Smith", "Jane@Acme Berlin", "田中＠東京"
        ).map { it to it }.toTypedArray()
    )

    // --- The whole row -------------------------------------------------------------------

    @Test
    fun aGuestWithoutANameIsNamedFromTheirAddress() {
        for (blank in listOf(null, "", " \n", "\u200B")) {
            assertEquals("Jane Doe", CalendarHelper.guestName(blank, "jane.doe@example.com"))
            assertEquals("Jane", CalendarHelper.guestName(blank, "mailto:jane+news@example.com"))
            assertEquals("Jane", CalendarHelper.guestName(blank, "<jane@example.com>"))
            assertEquals("Jane", CalendarHelper.guestName(blank, "jane＠example.com"))
            // Nothing that can be read: no guest, as before.
            for (address in listOf(null, "", "@example.com", "_@example.com")) {
                assertEquals("$address", "", CalendarHelper.guestName(blank, address))
            }
        }
        assertEquals("Jane", CalendarHelper.guestName("_@example.com", "jane@example.com"))
        assertEquals(60, CalendarHelper.guestName("", "x".repeat(5_000) + "@example.com").length)
    }

    @Test
    fun theGuestsOwnAddressIsNotTheNameHoweverItIsSpaced() {
        val rows = listOf(
            Triple("jane @example.com", "jane@example.com", "Jane"),
            Triple("Jane.Doe\n@ example.com", "jane.doe@example.com", "Jane Doe"),
            Triple("jane ＠ example.com", "jane＠example.com", "Jane"),
            Triple("j a n e @ e x a m p l e . c o m", "jane@example.com", "Jane"),
            Triple("Jane Doe Jane@corp", "jane@corp", "Jane"),
            // Another guest's words with the sign are a name.
            Triple("Team @ Berlin", "team@example.com", "Team @ Berlin"),
            Triple("M@tt Smith", "matt@example.com", "M@tt Smith"),
            Triple("Jane Doe", "jane@example.com", "Jane Doe"),
            // Without anything before or after the sign it is no address.
            Triple("Jane @ Acme", "@", "Jane @ Acme"),
            Triple("Jane @acme", "@acme", "Jane @acme")
        )
        for ((name, email, kept) in rows) assertEquals("$name / $email", kept, CalendarHelper.guestName(name, email))
    }

    // --- Any row -------------------------------------------------------------------------

    /** What a row gave before addresses were taken out. */
    private fun before(name: String, email: String): String {
        val fromAddress = email.substringBefore('@').trim().split(Regex("[._-]+")).filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.getDefault()) } }
        return PlainLine.of(name, 60).ifBlank { PlainLine.of(fromAddress, 60) }
    }

    private fun text(random: Random, parts: List<String>, upTo: Int): String =
        buildString { repeat(random.nextInt(upTo + 1)) { append(parts[random.nextInt(parts.size)]) } }

    @Test
    fun otherNamesAndPlainAddressesReadAsTheyDidBefore() {
        val random = Random(3)
        val words = listOf("Jane", "doe", "é", "田中", "1", " ", " ", ".", "-", "'", "\"", "(", ")", "<", ">", ",", "/", ":", "+", "\n", "\u200B", "\u200D", "via ")
        val local = listOf("jane", "Doe", "é", "1", ".", "_", "-", "o'neil")
        repeat(40_000) {
            val name = text(random, words, 12)
            val email = "x" + text(random, local, 6) + "@example.com"
            assertEquals("$name / $email", before(name, email), CalendarHelper.guestName(name, email))
            assertEquals(email, before("", email), CalendarHelper.guestName("", email))
        }
    }

    @Test
    fun noAddressIsLeftInAnyName() {
        val random = Random(4)
        val parts = listOf(
            "Jane", "doe", " ", " ", "<", ">", "(", ")", "[", "]", "\"", "'", "“", "”", "’", "（", "）", ",", ";", ":", "|", "/", "-", ".",
            "@", "@", "＠", "\n", "\u0000", "\u200B", "\u200D", "+", "%", "mailto:", "mailto: ", "via ", "\uD83D\uDE00", "\uD800"
        )
        val address = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}._-]*[@＠][\\p{L}\\p{N}-]+\\.[\\p{L}\\p{N}]")
        val given = listOf("jane@example.com", "jane.doe@mail.example.org", "\"jane doe\"@example.com", "用户@例子.公司", "jane＠example.com", "jane@localhost")
        repeat(60_000) {
            val email = given[random.nextInt(given.size)]
            val name = text(random, parts, 6) + (if (random.nextInt(3) > 0) email else "") + text(random, parts, 6)
            val kept = CalendarHelper.guestName(name, email)
            assertFalse("$name -> $kept", address.containsMatchIn(kept) || kept.replace(" ", "").contains(email, ignoreCase = true))
            assertEquals("$name -> $kept", PlainLine.of(kept, CalendarHelper.MAX_NAME_CHARS), kept)
        }
    }

    @Test(timeout = 20_000)
    fun aVeryLongNameIsReadInTime() {
        for (part in listOf("a@", "@", "a", "\"", "\"a", ",", "(", "a @", "a＠", "a＠.", "_#EXT", "\n", ", \n", "(a@b)", "\"a\"@b ", "'a@b' ", "mailto: ")) {
            for (length in listOf(1_000, 200_000)) {
                val name = part.repeat(length / part.length)
                CalendarHelper.guestName(name, name)
            }
        }
        val nested = "('".repeat(98) + "a@b" + "')".repeat(98)
        repeat(40) {
            for (part in listOf("a＠", "＠a", "aa＠", "aaa＠")) CalendarHelper.cleanName(part.repeat(400 / part.length))
            assertEquals("A", CalendarHelper.cleanName(nested))
        }
    }

    // --- Where it is used -------------------------------------------------------------------

    @Test
    fun everyGuestGoesThroughTheRule() {
        val root = listOf("src/main/java", "app/src/main/java", "android/app/src/main/java").map(::File).first { it.exists() }
        val files = root.walkTopDown().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        // One place reads the attendees of an event, and takes the row as a whole.
        assertEquals(listOf("CalendarHelper.kt"), files.filterValues { it.contains("CalendarContract.Attendees.query") }.keys.toList())
        assertEquals(listOf("CalendarHelper.kt"), files.filterValues { it.contains("Attendees.ATTENDEE_EMAIL") }.keys.toList())
        val read = files.getValue("CalendarHelper.kt").substringAfter("fun attendeesFor(").substringBefore("\n    }\n")
        assertTrue(read.contains("val display = guestName(cursor.getString(0), cursor.getString(1))\n"))
        assertTrue(read.contains("names.add(display)"))
        assertEquals(2, Regex("cursor\\.getString\\(").findAll(read).count())
    }
}
