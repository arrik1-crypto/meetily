package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.Chapter
import com.meetily.mobile.data.FollowsEvent
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.data.SavedSummary
import com.meetily.mobile.data.SubtitleImport
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.search.HomeSearch
import com.meetily.mobile.search.SearchTexts
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Modifier
import java.util.IdentityHashMap

/**
 * What the home list holds of every meeting, the text kept for its search
 * and the reading of one file stay within what the app sets aside for them,
 * whatever the meetings are made of: a restored backup brings what its files
 * say, and the list comes up at every start.
 */
class LibraryMemoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val words = MeetingFiles.WORD_TIMINGS

    /**
     * What [roots] and all they refer to take together, in bytes, as
     * Android's runtime lays them out: 8 bytes before every object, 4 for a
     * reference and 1 for a boolean, a character in one byte while a text is
     * all ASCII and in two otherwise, sizes in steps of 8. Read from the
     * objects themselves, so a field added to one of them counts by itself.
     */
    private fun held(vararg roots: Any?): Long {
        val met = IdentityHashMap<Any, Any>()
        fun steps(bytes: Long) = (bytes + 7) / 8 * 8
        fun of(x: Any?): Long {
            if (x == null || x is Enum<*> || met.put(x, x) != null) return 0L
            return when (x) {
                is String -> steps(16L + if (x.all { it.code in 1..127 }) x.length else 2 * x.length)
                is Number, is Boolean -> 16L
                is IntArray -> steps(12L + 4L * x.size)
                is Map<*, *> -> {
                    var table = 16
                    while (table * 3 / 4 < x.size) table *= 2
                    (if (x.isEmpty()) 56L else 72L + 4L * table) +
                        x.entries.sumOf { 32L + of(it.key) + of(it.value) }
                }
                is Collection<*> ->
                    (if (x.isEmpty()) 24L else 40L + 4L * maxOf(10, x.size)) + x.sumOf { of(it) }
                else -> {
                    var bytes = 8L
                    var inside = 0L
                    for (field in x.javaClass.declaredFields) {
                        if (Modifier.isStatic(field.modifiers)) continue
                        field.isAccessible = true
                        bytes += when (field.type) {
                            Long::class.java, Double::class.java -> 8L
                            Boolean::class.java -> 1L
                            else -> 4L
                        }
                        if (!field.type.isPrimitive) inside += of(field.get(x))
                    }
                    steps(bytes) + inside
                }
            }
        }
        return roots.sumOf { of(it) }
    }

    /** A meeting with [entries] of everything a meeting has a list of, and [text] wherever it has a text. */
    private fun everything(entries: Int, text: String): Meeting = Meeting(
        id = "m", title = "$text t", createdAtMs = 1_800_000_000_000L,
        notes = "$text n", notesOriginal = "$text o", summary = "$text s", audioFile = "$text.m4a",
        starred = true, transcriptModel = "$text tm", summaryStale = true, summaryTemplate = "$text st",
        summaryModel = "$text sm", followsEvent = FollowsEvent("$text e", 1_700_000_000_000L, 7_000L),
        language = "$text l", translated = true, transcriptResumeMs = 5_000L, clearVoiceFile = "$text.clear.m4a",
        summaryAtMs = 1_800_000_000_000L, summaryLanguage = "$text sl",
        actionItemsTemplate = "$text at", actionItemsModel = "$text am"
    ).apply {
        for (i in 1_000 until 1_000 + entries) {
            segments.add(TranscriptSegment(1_700_000_000_000L + i, "$text $i", "$text s$i", true, i, 1_000L * i))
            attendees.add("$text a$i")
            qa.add(QaEntry("$text q$i", "$text a$i", failed = true))
            actionItems.add(ActionItem("$text i$i", "$text o$i", true, 1_800_000_000_000L + i))
            photos.add("$text p$i")
            tags.add("$text t$i")
            chapters.add(Chapter("$text c$i", 1_000L * i))
            photoTexts["$text p$i"] = "$text pt$i"
            attachmentsList.add(Attachment("$text f$i", "$text n$i"))
            highlightMarksMs.add(1_000L * i)
            summaries.add(SavedSummary("$text t$i", "$text m$i", "$text l$i", "$text x$i", 1_800_000_000_000L + i))
        }
    }

    /** One copy of [all] for each member of its file, with that member and the three every meeting has; as the list reads it. */
    private fun oneMemberEach(all: Meeting): Map<String, Meeting> {
        val written = all.toJson()
        return written.keys().asSequence().map { it as String }.associateWith { member ->
            val only = JSONObject().put("id", "m").put("title", "t").put("createdAtMs", 1L).put(member, written.get(member))
            Meeting.fromJson(LightJson.parse(only.toString(), null, words))
        }
    }

    @Test
    fun whatIsKeptForTheSearchCostsWhatItHolds_whateverAMeetingIsMadeOf() {
        val full = everything(1, "x")
        for (field in Meeting::class.java.declaredFields) {
            if (Modifier.isStatic(field.modifiers) || field.name in setOf("loadedPartially", "listed")) continue
            field.isAccessible = true
            val value = field.get(full)
            val left = value == null || value == false || value == 0L || value == "" ||
                (value as? Collection<*>)?.isEmpty() == true || (value as? Map<*, *>)?.isEmpty() == true
            assertTrue("everything() has no ${field.name}", !left)
        }
        // Few long texts, and very many short entries.
        for (all in listOf(
            everything(5, "x".repeat(3_000)), everything(5, "ł".repeat(3_000)), everything(3_000, "x"), everything(3_000, "ł")
        )) {
            for ((member, meeting) in oneMemberEach(all) + ("all" to all)) {
                val indexed = HomeSearch.index(meeting)
                val holds = held(meeting, indexed)
                val cost = SearchTexts.costOf(meeting, indexed)
                assertTrue("$member: $cost for $holds bytes", cost >= holds)
                // And its text had room for all of it from the start.
                val length = HomeSearch.lengthOf(meeting)
                assertTrue("$member: ${indexed.blob.length} letters in $length", indexed.blob.length <= length)
            }
        }
    }

    @Test
    fun theSearchHoldsNoMoreThanItsBudget() {
        val budget = 2_000_000L
        for (all in listOf(everything(5, "ł".repeat(3_000)), everything(3_000, "x"))) {
            for ((member, meeting) in oneMemberEach(all)) {
                val texts = SearchTexts(budget)
                var holds = 0L
                for (i in 0 until 60) {
                    val read = meeting.copy(id = "m$i")
                    if (texts.offer(read, read)) holds += held(read, HomeSearch.index(read))
                }
                assertTrue("$member: $holds bytes", holds in 1..budget)
            }
        }
        // What the app uses: a quarter of the memory it may have.
        val used = SearchTexts::class.java.getDeclaredField("budgetBytes").apply { isAccessible = true }
        assertEquals(Runtime.getRuntime().maxMemory() / 4, used.getLong(SearchTexts.shared))
    }

    /** [hours] of transcript as the app writes it, with word timings, a summary and what a user adds. */
    private fun ordinary(hours: Int): Meeting =
        Meeting(id = "0b6e4c1a-1f2d-4c3b-9a8e-7d6c5b4a3f21", title = "Weekly planning with the team", createdAtMs = 1L).apply {
            audioFile = "$id.m4a"
            tags.addAll(listOf("team", "planning"))
            attendees.addAll(listOf("Anna", "Łukasz", "Carl"))
            notes = "A note the user typed. ".repeat(20)
            summary = "What was decided in this part. ".repeat(40)
            repeat(12) { actionItems.add(ActionItem("Send the figures of part $it to the team", "Anna")) }
            for (i in 0 until hours * 900) {
                val said = (0 until 14).map { "word$it" }
                segments.add(
                    TranscriptSegment(
                        timestampMs = i * 4_000L, text = said.joinToString(" "), speaker = "Speaker ${i % 4}",
                        clusterId = i % 4, audioMs = i * 4_000L,
                        words = said.mapIndexed { n, word -> WordStamp(n * 250L, word) }
                    )
                )
            }
        }

    @Test
    fun anOrdinaryMeetingIsStillKeptForTheSearch() {
        val hour = Meeting.fromJson(LightJson.parse(ordinary(1).toJson().toString(), null, words))
        val indexed = HomeSearch.index(hour)
        val holds = held(hour, indexed)
        val cost = SearchTexts.costOf(hour, indexed)
        assertTrue("$cost for $holds bytes", cost in holds..holds * 5 / 4)
        // The text of 150 such hours fits the quarter of a heap of 256 MB it may take.
        assertTrue("$cost", 150 * cost < (256L shl 20) / 4)
    }

    /** The least LightJson.parse has to be allowed to read [text]. */
    private fun leastFor(text: String, makeLines: Boolean = false): Long {
        var no = 0L
        var yes = 1L shl 32
        while (yes - no > 1) {
            val limit = (no + yes) / 2
            try {
                LightJson.parse(text, null, words, limit, makeLines)
                yes = limit
            } catch (_: JSONException) {
                no = limit
            }
        }
        return yes
    }

    @Test
    fun whatReadingAFileTakesIsCounted_whateverItIsMadeOf() {
        fun nested(open: String, close: String) = open.repeat(60) + "0" + close.repeat(60)
        for (value in listOf(
            "{}", "[]", "[0]", "\"\"", "\"a\"", "\"ł\"", "1700000000000", "{\"a\":1}", "{\"ł\":\"ł\"}", "{\"a\":1,\"b\":{},\"c\":[]}",
            nested("{\"a\":", "}"), nested("[", "]"), "\"" + "x".repeat(500) + "\"", "\"" + "ł".repeat(500) + "\"",
            "{\"" + "x".repeat(500) + "\":0}", "{\"" + "ł".repeat(500) + "\":0}",
            (1..4_000).joinToString(",", "{", "}") { "\"${it.toString(36)}\":\"a\"" }
        )) {
            val text = "{\"id\":\"m\",\"x\":[" + "$value,".repeat(1 + 3_000 / value.length) + "0]}"
            val holds = held(LightJson.parse(text, null, words))
            val counted = leastFor(text)
            assertTrue("${value.take(20)}: $counted for $holds bytes", counted in holds..3 * holds)
        }
        // And the lines of a transcript, made as they are read, until the meeting has them.
        for (line in listOf(
            "{}", "{\"text\":\"a\"}", "{\"t\":1700000000000,\"text\":\"${"x".repeat(60)}\",\"speaker\":\"Anna\",\"cluster\":900,\"audioMs\":5000}",
            "{\"text\":\"ł\",\"speaker\":\"${"ł".repeat(60)}\"}", "{\"x\":[{},{}],\"words\":[[0,\"a\"]],\"text\":{\"a\":[1,2]}}"
        )) {
            val text = "{\"id\":\"m\",\"segments\":[" + "$line,".repeat(3_000) + "{}]}"
            val read = LightJson.parse(text, null, words, makeLines = true)
            val holds = held(read, Meeting.fromJson(read))
            val counted = leastFor(text, makeLines = true)
            assertTrue("$line: $counted for $holds bytes", counted in holds..3 * holds)
        }
    }

    @Test
    fun aFileIsReadWhileWhatIsKeptOfItFits() {
        val dense = "[" + "{},".repeat(10_000) + "{}]"
        val text = "{\"id\":\"m\",\"title\":\"t\",\"x\":$dense,\"segments\":[{\"text\":\"a\",\"words\":$dense}]}"
        // What is not kept takes nothing.
        assertEquals("t", LightJson.parse(text, setOf("id", "title"), words, 1_000L).getString("title"))
        assertEquals("a", Meeting.fromJson(LightJson.parse(text, setOf("id", "segments"), words, 1_000L)).segments.single().text)
        val refused = assertThrows(JSONException::class.java) { LightJson.parse(text, null, words, 500_000L) }
        // And no reason repeats the file.
        assertTrue(refused.message!!, refused.message!!.length < 100)
        val damaged = assertThrows(JSONException::class.java) { LightJson.parse(text.dropLast(1), null, words) }
        assertTrue(damaged.message!!.take(200), damaged.message!!.length < 100)
        // A whole day of transcript is still read on a phone that gives an app 96 MB.
        val day = ordinary(24).toJson().toString()
        assertEquals(24 * 900, LightJson.parse(day, null, words, (96L shl 20) / 6).getJSONArray("segments").length())
    }

    /** The bytes this thread allocates while [work] runs, freed or not. */
    private fun allocated(work: () -> Unit): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val bytes = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        @Suppress("DEPRECATION") val id = Thread.currentThread().id
        val before = bytes.invoke(bean, id) as Long
        work()
        return bytes.invoke(bean, id) as Long - before
    }

    @Test
    fun aFilesTextIsWhatItAlwaysWas_damagedOrNot() {
        val file = folder.newFile("m.json")
        val random = java.util.Random(5)
        // Whole letters of one to four bytes, halves of them, and bytes that are never part of one.
        val parts = listOf("a", "ł", "→", "\uD83D\uDE00", "\n", "\u0000").map { it.toByteArray() } +
            listOf(byteArrayOf(0xC3.toByte()), byteArrayOf(0xE2.toByte(), 0x82.toByte()), byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
                byteArrayOf(0x80.toByte()), byteArrayOf(0xFF.toByte()), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        for (round in 0 until 400) {
            val out = java.io.ByteArrayOutputStream()
            // About as long as the reader's own buffers, so that letters fall across their ends.
            val length = if (round < 20) round else 8_150 * (1 + random.nextInt(3)) + random.nextInt(100)
            if (round % 2 == 0) {
                val only = parts.shuffled(random).take(1 + random.nextInt(parts.size))
                while (out.size() < length) out.write(only[random.nextInt(only.size)])
            } else {
                out.write(ByteArray(length).also { random.nextBytes(it) })
            }
            file.writeBytes(out.toByteArray())
            val text = MeetingFiles.textOf(file)
            assertEquals(file.readText(), text)
        }
        assertThrows(java.io.FileNotFoundException::class.java) { MeetingFiles.textOf(File(folder.root, "none.json")) }
    }

    @Test
    fun aLongTextIsReadAndIndexedInRoomForAllOfItFromTheStart() {
        val file = folder.newFile("m.json")
        val length = 3_000_000
        file.writeText("n".repeat(length))
        var text = ""
        val reading = allocated { text = MeetingFiles.textOf(file) }
        // Its letters twice, a byte each here: in the buffer, and in the text made of it.
        assertTrue("$reading", reading in 2L * length..2L * length + 100_000)
        val meeting = Meeting(id = "m", title = "t", createdAtMs = 1L, notes = text)
        val indexing = allocated { HomeSearch.index(meeting) }
        assertTrue("$indexing", indexing in 2L * length..2L * length + 100_000)
    }

    /** Caption files as long as an import may be: of very many short cues, and of few long ones. */
    @Test
    fun aCaptionFileAtTheShareLimitIsReadOnAPhoneWithLittleMemory() {
        for (said in listOf("Anna: so", "Caption speaker 7: seven words of a caption, or eight", "ł".repeat(80), "Anna: " + "ł ".repeat(200))) {
            val cue = "00:00:01.000 --> 00:00:03.000\n$said\n\n"
            val count = minOf(SubtitleImport.MAX_BYTES / cue.toByteArray().size, SubtitleImport.MAX_LINES / 3) - 1
            val file = ("WEBVTT\n\n" + cue.repeat(count)).toByteArray()
            val cues = (SubtitleImport.parse(file) as SubtitleImport.Result.Ok).cues
            assertEquals(count, cues.size)
            val text = SubtitleImport.toMeeting("m", "Captions", cues, 1_800_000_000_000L).toJson().toString()
            // A sixth of the least an app is given.
            val read = Meeting.fromJson(LightJson.parse(text, null, words, (80L shl 20) / 6, makeLines = true))
            assertEquals(count, read.segments.size)
        }
    }

    @Test
    fun aFileThatWouldTakeTooMuchMemoryIsNotListed_andTheOthersAre() {
        val dir = folder.newFolder("meetings")
        for (i in 0 until 3) {
            val meeting = Meeting(id = "m$i", title = "Plan $i", createdAtMs = 1_000L + i)
            assertTrue(AtomicJson.write(dir, "m$i.json", meeting.toJson().toString()))
        }
        val file = File(dir, "big.json")
        // Objects with nothing in them: more of them than the reader may hold.
        val count = MeetingFiles.MAX_TREE_BYTES / 160 + 1
        file.bufferedWriter().use { out ->
            out.write("{\"id\":\"big\",\"title\":\"Big\",\"createdAtMs\":5000,\"x\":[{}")
            for (i in 1 until count) out.write(",{}")
            out.write("]}")
        }
        assertTrue(file.length() < MeetingStore.maxListedBytes())
        val length = file.length()
        // As many transcript lines take less, made as they are read.
        val lines = Meeting(id = "m3", title = "Plan 3", createdAtMs = 1_003L).toJson().toString()
        val empty = ",{}".repeat((MeetingFiles.MAX_TREE_BYTES / 150).toInt())
        assertTrue("\"segments\":[]" in lines)
        File(dir, "m3.json").writeText(lines.replace("\"segments\":[]", "\"segments\":[{}$empty]"))
        for (other in dir.listFiles()!!) other.setLastModified(1_000L)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = LibraryCards()
        assertEquals(listOf("m3", "m2", "m1", "m0"), cards.list(dir, cache, MeetingStore.maxListedBytes()).map { it.id })
        assertEquals(5, cards.lastRead)
        // Settled: the next lists do not read it again, in this process and in the next.
        assertEquals(4, cards.list(dir, cache, MeetingStore.maxListedBytes()).size)
        assertEquals(0, cards.lastRead)
        val again = LibraryCards()
        assertEquals(4, again.list(dir, cache, MeetingStore.maxListedBytes()).size)
        assertEquals(0, again.lastRead)
        // A reader that does not need what is in it still meets it, and the file stays.
        val seen = HashSet<String>()
        cards.forEach(dir, cache, MeetingStore.maxListedBytes(), MeetingStore.ACTION_FIELDS, { false }) { m, _ -> seen.add(m.id) }
        assertEquals(setOf("m0", "m1", "m2", "m3", "big"), seen)
        assertEquals(length, file.length())
        // What the app uses: a sixth of the memory it may have.
        assertEquals(Runtime.getRuntime().maxMemory() / 6, MeetingFiles.MAX_TREE_BYTES)
    }

    @Test
    fun aTextTakesOneByteALetterOnlyWhileAllAreAscii() {
        // As Android's runtime keeps a string: a letter with an accent makes it two for each, a zero too.
        for (text in listOf("", "Weekly sync", "\u0001~\u007f")) assertEquals(text.length.toLong(), LightJson.bytesOf(text))
        for (text in listOf("Café", "\u0080", "\u00ff", "łódź", "a\u0000")) assertEquals(2L * text.length, LightJson.bytesOf(text))
    }

    @Test
    fun aCardCostsWhatTheHomeListHoldsForIt() {
        fun card(id: String, title: String, tags: List<String>, audio: String?) =
            LibraryCards.Card(id, title, 5L, true, tags, audio, 5_000L, 900, 4, true, true)
        fun distinct(count: Int, length: Int, c: Char) = List(count) { "$it".padStart(length, c) }
        val id = "0b6e4c1a-1f2d-4c3b-9a8e-7d6c5b4a3f21"
        for (card in listOf(
            card("1", "", emptyList(), null), card(id, "Weekly sync", listOf("team", "budget"), "$id.m4a"),
            card(id, "ł".repeat(300), listOf("team"), "$id.m4a"),
            card(id, "ł".repeat(300), distinct(100, 10, 'x'), "$id.m4a"), card(id, "x", distinct(100, 10, 'ł'), null),
            card("i".repeat(100), "x", distinct(10, 100, 'ł'), "ł".repeat(120))
        )) {
            val name = "${card.id}.json"
            val entry = LibraryCards.Entry(LibraryCards.Stamp(0L, 1L, 1L), 1L, card)
            // With its place among the entries (32 bytes and two references) and in the list.
            val holds = held(name, entry, card.toMeeting(entry.readNumber, name)) + 44L
            assertTrue("${card.cost} for $holds bytes", card.cost in holds..holds * 5 / 4)
        }
        // Ten thousand ordinary meetings fit what a restore may bring the list to on a phone that gives an app 96 MB.
        val usual = card(id, "Weekly planning with the team", listOf("team", "planning"), "$id.m4a")
        assertTrue("${usual.cost}", 10_000 * usual.cost < (96L shl 20) / 8)
    }
}
