package com.meetily.mobile

import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.Trash
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.data.WordTimes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * A meeting file has two readers: LightJson for the home list, Recently
 * deleted, backups and restores, and Android's own JSONObject for opening
 * and saving the meeting. What LightJson accepts must be the same meeting,
 * naming the same files, to JSONObject, or one screen shows a meeting that
 * another changes as something else. Android's reader accepts much that
 * nothing ever writes, and these tests run on its real code.
 */
class LightJsonAgreementTest {

    /** What one reading makes of a text: everything a meeting is known by outside its own screen. */
    private data class Known(
        val id: String,
        val audio: String?,
        val clearVoice: String?,
        val photos: List<String>,
        val attachments: List<String>
    )

    /**
     * A name given as an object or an array is taken as its text, which is
     * shorter where word timings are left out of it. No such file is
     * restored (BackupRestoreTest), and here every such name is one name.
     */
    private fun JSONObject.withPlainNames(): JSONObject = apply {
        fun isNone(value: Any?) = value is JSONObject || value is JSONArray
        for (name in listOf("id", "audioFile", "clearVoiceFile")) if (isNone(opt(name))) put(name, "none")
        optJSONArray("photos")?.let { all -> for (i in 0 until all.length()) if (isNone(all.opt(i))) all.put(i, "none") }
        optJSONArray("attachments")?.let { all ->
            for (i in 0 until all.length()) all.optJSONObject(i)?.let { if (isNone(it.opt("f"))) it.put("f", "none") }
        }
    }

    private fun known(read: () -> JSONObject): Known? = try {
        val meeting = Meeting.fromJson(read().withPlainNames())
        Known(
            meeting.id, meeting.audioFile, meeting.clearVoiceFile,
            meeting.photos.toList(), meeting.attachmentsList.map { it.file }
        )
    } catch (_: Exception) {
        null
    }

    /** As the store opens it. */
    private fun opened(text: String): Known? = known { JSONObject(text) }

    /** As a restore reads it whole. */
    private fun whole(text: String): Known? = known { LightJson.parse(text, null, emptySet()) }

    /** As the home list reads it. */
    private fun listed(text: String): Known? = known { LightJson.parse(text, null, WORDS) }

    /** The same, with each transcript line made as soon as it is read. */
    private fun linesMade(text: String): JSONObject = LightJson.parse(text, null, WORDS, Long.MAX_VALUE, makeLines = true)

    private fun meeting(read: () -> JSONObject): String? = try {
        Meeting.fromJson(read()).toJson().toString()
    } catch (_: Exception) {
        null
    }

    /** As every reader of the names alone does. */
    private fun named(text: String): Known? = known { LightJson.parse(text, Trash.ENTRY_FIELDS + "id", WORDS) }

    /** The id as a screen shows it before the rest is read. */
    private fun leading(text: String): String? = try {
        LightJson.parseLeading(text, MeetingStore.HEADER_FIELDS).withPlainNames().getString("id")
    } catch (_: Exception) {
        null
    }

    // --- Named cases ----------------------------------------------------------

    @Test
    fun linesMadeAsTheyAreRead_areTheLinesOfTheMeeting() {
        val all = Meeting(id = "m1", title = "t", createdAtMs = 1L)
        all.segments.add(TranscriptSegment(1L, "a line", "Anna", true, 200, 5_000L, listOf(WordStamp(0L, "a")), WordTimes.values().first()))
        all.segments.add(TranscriptSegment(2L, ""))
        val text = all.toJson().toString()
        val read = Meeting.fromJson(linesMade(text))
        assertEquals(all.segments.map { it.copy(words = null) }, read.segments)
        // A member of that name anywhere else is no transcript.
        val inside = "{$header,\"segments\":[{\"text\":\"a\",\"segments\":[1]}],\"x\":{\"segments\":[1]}}"
        assertEquals("a", Meeting.fromJson(linesMade(inside)).segments.single().text)
        // A transcript that is no list is none, and one with anything else than a line in it is not read.
        for (none in listOf("{}", "5", "\"a\"", "null", "[]")) {
            assertEquals(0, Meeting.fromJson(linesMade("{$header,\"segments\":$none}")).segments.size)
        }
        for (bad in listOf("[5]", "[{},null]", "[[]]", "[\"a\"]")) {
            assertNull(bad, meeting { LightJson.parse("{$header,\"segments\":$bad}", null, WORDS) })
            assertNull(bad, meeting { linesMade("{$header,\"segments\":$bad}") })
        }
    }

    /** Not read, whichever members are left out. */
    private fun assertRefused(text: String) {
        assertNull(text, whole(text))
        assertNull(text, listed(text))
        assertNull(text, named(text))
    }

    private val header = "\"id\":\"m1\",\"title\":\"t\",\"createdAtMs\":1"

    @Test
    fun anArrowAfterAColon_makesTheFileUnreadable() {
        // Android steps over it, and opens each of these.
        val members = listOf(
            "\"audioFile\":>\"m1.aac\"", "\"audioFile\":>m1.aac", "\"photos\":>[\"m1_1.jpg\"]",
            "\"photos\":[\"m1_1.jpg\"],\"starred\":>true",
            // Inside a member that is read, and inside one that is left out.
            "\"attachments\":[{\"f\":>\"m1_2_a.pdf\",\"n\":\"a\"}]",
            "\"segments\":[{\"t\":>1,\"text\":\"x\"}]", "\"segments\":[{\"t\":1,\"text\":>\"x\"}]",
            "\"summary\":>\"s\"", "\"summary\":>s", "\"x\":>{\"a\":1}", "\"x\":{\"a\":{\"b\":>[1]}}",
            "\"segments\":[{\"t\":1,\"text\":\"x\",\"words\":>[[0,\"x\"]]}]"
        )
        for (member in members) {
            val text = "{$header,$member}"
            assertNotNull(text, opened(text))
            assertRefused(text)
        }
        // The header is read on its own too.
        for (text in listOf("{\"id\":>\"m1\",\"title\":\"t\",\"createdAtMs\":1}", "{\"x\":>1,$header}")) {
            assertEquals("m1", opened(text)?.id)
            assertRefused(text)
            assertNull(text, leading(text))
        }
    }

    @Test
    fun anArrowAnywhereElse_isReadAsAndroidReadsIt() {
        val meeting = Meeting(id = "m1", title = "a:>b", createdAtMs = 1L).apply {
            audioFile = "m1.aac"
            notes = "\"x\":>\"y\" => z"
            tags.add(":>")
        }
        for (text in listOf(meeting.toJson().toString(), meeting.toJson().toString(2))) {
            val tree = LightJson.parse(text, null, emptySet())
            assertEquals(JSONObject(text).toString(), tree.toString())
            assertEquals(meeting.notes, Meeting.fromJson(tree).notes)
            assertEquals("a:>b", LightJson.parseLeading(text, setOf("title")).getString("title"))
        }
        // With white space before it, it is the start of a word to Android.
        val word = "{$header,\"audioFile\": >m1.aac}"
        assertEquals(">m1.aac", opened(word)?.audio)
        assertEquals(opened(word), whole(word))
        // Text that ends at the colon.
        for (end in listOf("{\"id\":", "{$header,\"x\":", "{$header,\"x\":[{\"a\":")) {
            assertNull(end, opened(end))
            assertRefused(end)
        }
    }

    @Test
    fun aMemberThatComesTwice_makesTheFileUnreadable() {
        // Android keeps the last; the header alone would be the first.
        val twice = "{$header,\"audioFile\":\"m1.aac\",\"id\":\"m2\"}"
        assertEquals("m2", opened(twice)?.id)
        assertEquals("m1", leading(twice))
        assertRefused(twice)
        assertRefused("{$header,\"photos\":[],\"photos\":[\"m2_1.jpg\"]}")
        assertRefused("{$header,\"attachments\":[{\"f\":\"a\",\"f\":\"b\"}]}")
        // Two objects may each have the same member.
        val each = "{$header,\"attachments\":[{\"f\":\"a\",\"n\":\"x\"},{\"f\":\"b\",\"n\":\"x\"}]}"
        assertEquals(listOf("a", "b"), whole(each)?.attachments)
        assertEquals(opened(each), named(each))
    }

    @Test
    fun whatElseOnlyAndroidAccepts_isRefusedOrReadTheSame() {
        val refused = listOf(
            "\"audioFile\"=\"m2.aac\"", "\"audioFile\"=>\"m2.aac\"", "'audioFile':\"m2.aac\"", "audioFile:\"m2.aac\"",
            "\"photos\":[\"a.jpg\";\"b.jpg\"]", "\"photos\":[\"a.jpg\"];\"audioFile\":\"m2.aac\"",
            "\"photos\":[,\"a.jpg\"]", "\"photos\":[\"a.jpg\",]"
        )
        for (member in refused) {
            val text = "{$header,$member}"
            assertNotNull(text, opened(text))
            assertNull(text, whole(text))
        }
        val same = listOf(
            "\"audioFile\":'m2.aac'", "\"audioFile\":m2.aac", "\"audioFile\": /* c */ \"m2.aac\"", "\"audioFile\"/* : */:7",
            "\"\\u0061udioFile\":\"m\\u0032.aac\"", "\"audioFile\":null", "\"audioFile\":\"\"", "\"photos\":[1,null,'x',y]"
        )
        for (member in same) {
            for (start in listOf("", "\uFEFF", "\n\t ", "// c\n", "# {\n")) {
                val text = "$start{$header,$member} and what follows"
                assertNotNull(text, opened(text))
                assertEquals(text, opened(text), whole(text))
                assertEquals(text, opened(text), named(text))
                assertEquals(text, "m1", leading(text))
            }
        }
    }

    // --- Any text at all ------------------------------------------------------

    /** What Android's reader accepts, or nearly, and no meeting this app wrote holds. */
    private enum class Oddity {
        ARROW, EQUALS, SEMICOLON, COMMENT, SINGLE_QUOTES, BARE_WORD, EMPTY_PLACE, TWICE, MARK_AT_START, ESCAPE, DEEP,
        NUMBER, SPACE, TAIL, DAMAGE
    }

    /** Texts like a meeting's file, each odd in up to three ways. */
    private class OddFiles(private val random: Random) {
        private var oddities: Set<Oddity> = emptySet()

        /** The ways the last text is odd in. */
        val used = HashSet<Oddity>()
        private val out = StringBuilder()

        fun next(): String {
            out.setLength(0)
            used.clear()
            // Few at a time: a text odd in every way is refused for one of
            // them, whatever the others do.
            oddities = List(1 + random.nextInt(3)) { pick(Oddity.values().asList()) }.toSet()
            if (odd(Oddity.MARK_AT_START)) out.append('\uFEFF')
            gap()
            meeting()
            if (odd(Oddity.TAIL)) out.append(pick(listOf("}", " {\"id\":\"m2\"}", "x", "\u0000", ",\"id\":\"m2\"}")))
            if (Oddity.DAMAGE in oddities) {
                used.add(Oddity.DAMAGE)
                repeat(1 + random.nextInt(3)) { damage() }
            }
            return out.toString()
        }

        private fun odd(oddity: Oddity): Boolean =
            oddity in oddities && random.nextInt(6) == 0 && (used.add(oddity) || true)

        private fun <T> pick(from: List<T>): T = from[random.nextInt(from.size)]

        private fun meeting() {
            val members = ArrayList<String>()
            // The app writes the header first.
            if (random.nextInt(8) != 0) members.addAll(listOf("id", "title", "createdAtMs"))
            members.addAll(OTHERS.shuffled(random).take(random.nextInt(OTHERS.size)))
            if (odd(Oddity.TWICE)) repeat(1 + random.nextInt(2)) { members.add(pick(members + "id")) }
            put('{')
            for ((index, name) in members.withIndex()) {
                if (index > 0) next(',')
                member(name) { topValue(name) }
            }
            gap()
            put('}')
        }

        private fun topValue(name: String) = when (name) {
            "id" -> string(pick(listOf("m1", "m2")))
            "createdAtMs" -> if (odd(Oddity.NUMBER)) number() else put("1700000000000")
            "audioFile", "clearVoiceFile" -> string(pick(FILES))
            "photos" -> array { string(pick(FILES)) }
            "attachments" -> array { obj(listOf("f", "n")) { string(pick(FILES)) } }
            "segments" -> array {
                obj(listOf("speaker", "text", "words")) { inner -> if (inner == "words") any(2) else string(pick(TEXTS)) }
            }
            "title", "summary" -> string(pick(TEXTS))
            else -> any(0)
        }

        private fun any(depth: Int) {
            when (random.nextInt(if (depth > 3) 4 else 7)) {
                0, 1 -> string(pick(TEXTS))
                2 -> number()
                3 -> put(pick(listOf("true", "false", "null")))
                4 -> array { any(depth + 1) }
                5 -> obj(listOf("id", "audioFile", "photos", "a").take(1 + random.nextInt(4))) { any(depth + 1) }
                else -> if (odd(Oddity.DEEP)) deep() else array { any(depth + 1) }
            }
        }

        private fun deep() {
            val levels = 50 + random.nextInt(30)
            repeat(levels) { put('[') }
            repeat(levels) { put(']') }
        }

        private fun array(value: () -> Unit) {
            put('[')
            repeat(random.nextInt(4)) { index ->
                if (index > 0) next(',')
                if (odd(Oddity.EMPTY_PLACE)) next(',')
                gap()
                value()
                gap()
            }
            if (odd(Oddity.EMPTY_PLACE)) next(',')
            put(']')
        }

        private fun obj(names: List<String>, value: (String) -> Unit) {
            put('{')
            for ((index, name) in names.withIndex()) {
                if (index > 0) next(',')
                member(name) { value(name) }
            }
            gap()
            put('}')
        }

        private fun member(name: String, value: () -> Unit) {
            gap()
            string(name)
            gap()
            put(
                when {
                    odd(Oddity.ARROW) -> pick(listOf(":>", ":>", ": >", ":>>"))
                    odd(Oddity.EQUALS) -> pick(listOf("=", "=>", "= >"))
                    else -> ":"
                }
            )
            gap()
            value()
            gap()
        }

        private fun next(separator: Char) = put(if (odd(Oddity.SEMICOLON)) ';' else separator)

        private fun string(text: String) {
            if (odd(Oddity.BARE_WORD)) return put(pick(WORDS_BARE + text))
            val quote = if (odd(Oddity.SINGLE_QUOTES)) '\'' else '"'
            put(quote)
            for (c in text) {
                when {
                    odd(Oddity.ESCAPE) -> put(
                        pick(listOf("\\u%04x".format(c.code), "\\u%04X".format(c.code), "\\$c", "\\n", "\\u00zz", "\\u+041"))
                    )
                    c == quote || c == '\\' -> put("\\$c")
                    else -> put(c)
                }
            }
            put(quote)
        }

        private fun number() = put(if (odd(Oddity.NUMBER)) pick(NUMBERS) else random.nextInt(100_000).toString())

        private fun gap() {
            if (odd(Oddity.SPACE)) put(pick(listOf(" ", "\t", "\n", "\r", "\u000C", "\u00A0", "\u000B", "\u0000")))
            if (odd(Oddity.COMMENT)) {
                val inside = pick(TEXTS)
                put(pick(listOf("/*$inside*/", "//$inside\n", "#$inside\n", "#$inside\r", "/*$inside", "/")))
            }
        }

        private fun damage() {
            if (out.isEmpty()) return
            val at = random.nextInt(out.length)
            when (random.nextInt(4)) {
                0 -> out.deleteCharAt(at)
                1 -> out.insert(at, pick(MARKS))
                2 -> out.setCharAt(at, pick(MARKS))
                else -> out.setLength(at)
            }
        }

        private fun put(text: String) {
            out.append(text)
        }

        private fun put(char: Char) {
            out.append(char)
        }

        private companion object {
            val OTHERS = listOf(
                "audioFile", "clearVoiceFile", "photos", "attachments", "segments", "summary", "words", "x", "starred"
            )
            val FILES = listOf("m1.aac", "m2.aac", "m1_1.jpg", "m2_1.jpg", "../m2.json", "")
            val TEXTS = listOf(
                "", "a", "it's", "\"", "\\", "[", "]", "{", "}", ":>", "=>", ",", "/*", "*/", "//", "#", "'", "a\nb",
                "],\"audioFile\":\"m2.aac\",\"y\":[", "},\"id\":\"m2\",\"y\":{", "\",\"id\":\"m2\",\"y\":\"", "\u0000"
            )
            val WORDS_BARE = listOf("m2", "m2.aac", "a\"b", "a'b", ">m2", "a>b", "a b", "tru", "TRUE", "NULL", "", "a:b")
            val NUMBERS = listOf(
                "NaN", "Infinity", "-Infinity", "1e999", "0x1F", "010", "-0", ".5", "5.", "1f", "99999999999999999999", "+1", "-"
            )
            val MARKS = "{}[]:,\"'=;>/#*\\ \n\u0000a1".toList()
        }
    }

    @Test
    fun whateverLightJsonAccepts_isTheSameMeetingToAndroid() {
        val files = OddFiles(Random(3_250_002L))
        val texts = 60_000
        var openedCount = 0
        var wholeCount = 0
        var everyCount = 0
        // How often each oddity was in a text Android opens, and in one LightJson reads.
        val byAndroid = HashMap<Oddity, Int>()
        val byLightJson = HashMap<Oddity, Int>()
        repeat(texts) {
            val text = files.next()
            val opened = opened(text)
            val whole = whole(text)
            val named = named(text)
            val listed = listed(text)
            val leading = leading(text)
            if (whole != null) {
                assertEquals(text, opened, whole)
                // Not the names alone: every member is the same.
                assertEquals(
                    text, JSONObject(text).toString(), LightJson.parse(text, null, emptySet()).toString()
                )
                if (leading != null) assertEquals(text, opened?.id, leading)
            }
            // With members left out, a file may be read that cannot be
            // opened, but never one that opens as something else.
            if (opened != null) {
                if (named != null) assertEquals(text, opened, named)
                if (listed != null) assertEquals(text, opened, listed)
                // Nor is any member of it another where its lines are made as they are read.
                assertEquals(text, meeting { LightJson.parse(text, null, WORDS) }, meeting { linesMade(text) })
                // The header stops before what follows it, so it can differ
                // only in a file that none of the others reads.
                if (leading != null && leading != opened.id) assertTrue(text, named == null && listed == null)
            }
            if (opened != null) openedCount++
            if (whole != null) wholeCount++
            if (whole != null && named != null && listed != null && leading != null) everyCount++
            for (oddity in files.used) {
                if (opened != null) byAndroid.merge(oddity, 1, Int::plus)
                if (whole != null) byLightJson.merge(oddity, 1, Int::plus)
            }
        }
        // The texts are worth something: most open, and each way of being
        // odd is in many that do, and in many that LightJson reads as well
        // unless it knows of no such thing.
        assertTrue("$openedCount opened, $wholeCount read whole, $everyCount read every way", everyCount > texts / 5)
        for (oddity in Oddity.values()) {
            assertTrue("$oddity opened: ${byAndroid[oddity]}", (byAndroid[oddity] ?: 0) >= 200)
            if (oddity in setOf(Oddity.EQUALS, Oddity.SEMICOLON, Oddity.EMPTY_PLACE, Oddity.TWICE)) continue
            assertTrue("$oddity read: ${byLightJson[oddity]}", (byLightJson[oddity] ?: 0) >= 20)
        }
    }

    private companion object {
        val WORDS = setOf("words")
    }
}
