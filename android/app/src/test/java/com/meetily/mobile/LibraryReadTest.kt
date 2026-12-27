package com.meetily.mobile

import android.content.ComponentCallbacks2
import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.MeetingTrash
import com.meetily.mobile.data.OrphanFiles
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.Trash
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.search.HomeSearch
import com.meetily.mobile.search.LibrarySearch
import com.meetily.mobile.search.MeetingGroups
import com.meetily.mobile.search.SearchTexts
import com.meetily.mobile.summarize.WeeklyDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/**
 * The library read one meeting at a time: the same meetings, order, hits
 * and texts as the listings that held the whole library, and the home
 * list's card cache never showing a file as it no longer is.
 */
class LibraryReadTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val words = listOf("budget", "plan", "hiring", "launch", "review", "zebra", "the", "ana", "roadmap")

    private fun meeting(id: String, createdAtMs: Long, rnd: Random, lines: Int = 6): Meeting =
        Meeting(id = id, title = "Weekly sync ${rnd.nextInt(3)}", createdAtMs = createdAtMs).apply {
            notes = if (rnd.nextBoolean()) "notes about ${words.random(rnd)}" else ""
            summary = if (rnd.nextBoolean()) "- ${words.random(rnd)} ${words.random(rnd)}" else ""
            starred = rnd.nextInt(4) == 0
            if (rnd.nextBoolean()) tags.add("client-${rnd.nextInt(2)}")
            actionItems.add(ActionItem("send ${words.random(rnd)}", "Ana", rnd.nextBoolean()))
            if (rnd.nextBoolean()) audioFile = "$id.m4a"
            for (i in 0 until lines) {
                val text = (0 until 5).joinToString(" ") { words.random(rnd) }
                segments.add(
                    TranscriptSegment(
                        timestampMs = createdAtMs + i * 1000L, text = text,
                        speaker = if (rnd.nextBoolean()) listOf("Ana", "Ben").random(rnd) else null,
                        highlighted = rnd.nextInt(3) == 0, audioMs = i * 1000L,
                        words = text.split(' ').mapIndexed { w, t -> WordStamp(w * 100L, t) }
                    )
                )
            }
        }

    /** A library of [count] meetings dated on few days, so many dates tie, written as the store writes. */
    private fun library(dir: File, count: Int, seed: Int): List<Meeting> {
        val rnd = Random(seed)
        return (0 until count).map { i ->
            meeting("m$i", now - rnd.nextInt(4) * 86_400_000L, rnd).also {
                assertTrue(AtomicJson.write(dir, "${it.id}.json", it.toJson().toString()))
            }
        }
    }

    /** What the light listing (MeetingStore.listLight, before the home list read cards) returned. */
    private fun listLightAsBefore(dir: File): List<Meeting> {
        val out = ArrayList<Meeting>()
        MeetingFiles.forEach(MeetingFiles.list(dir), null) { m, _ -> out.add(m) }
        return out.sortedByDescending { it.createdAtMs }
    }

    @Test
    fun listingOrderIsTheStableSortByDate() {
        val rnd = Random(3)
        repeat(200) {
            val dates = List(rnd.nextInt(1, 40)) { rnd.nextInt(5).toLong() }
            val indexed = dates.withIndex().toList()
            val expected = indexed.sortedByDescending { it.value }.map { it.index }
            val actual = indexed.shuffled(rnd)
                .sortedWith(MeetingFiles.listingOrder({ it.value }, { it.index })).map { it.index }
            assertEquals(expected, actual)
        }
    }

    @Test
    fun forEachSkipsWhatCannotBeReadAndLeavesOutWordTimings() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 1)
        File(dir, "broken.json").writeText("{\"id\":\"broken\",\"title\":")
        File(dir, "deep.json").writeText("{\"id\":\"deep\",\"x\":" + "[".repeat(5000) + "]".repeat(5000) + "}")
        val files = MeetingFiles.list(dir)
        val seen = ArrayList<String>()
        MeetingFiles.forEach(files, null) { m, index ->
            assertEquals("${m.id}.json", files[index].name)
            assertTrue(m.loadedPartially)
            assertTrue(m.segments.all { it.words == null })
            seen.add(m.id)
        }
        assertEquals(setOf("m0", "m1", "m2"), seen.toSet())
    }

    @Test
    fun theDigestSaysTheSameFromReducedMeetings() {
        val rnd = Random(11)
        val week = (0 until 6).map { i ->
            meeting("d$i", now - i * 3_600_000L, rnd, lines = if (i == 3) 0 else 40).apply {
                if (i % 2 == 0) summary = ""
                if (i == 1) segments.replaceAll { it.copy(highlighted = true) }
            }
        }
        val reduced = week.map { WeeklyDigest.reduce(it) }
        val format: (Long) -> String = { it.toString() }
        val more: (Int) -> String = { "$it more" }
        assertEquals(
            WeeklyDigest.buildLocal(week, "Unassigned", format, more),
            WeeklyDigest.buildLocal(reduced.map { it.meeting }, "Unassigned", format, more, reduced.sumOf { it.words })
        )
        val byMeeting = reduced.associateBy({ it.meeting }, { it.excerpt })
        assertEquals(
            WeeklyDigest.contextBlocks(week, format),
            WeeklyDigest.contextBlocks(reduced.map { it.meeting }, format) { byMeeting.getValue(it) }
        )
        assertTrue(reduced.all { it.meeting.segments.size <= WeeklyDigest.MAX_HIGHLIGHTS + 1 })
        assertTrue(reduced.all { it.meeting.loadedPartially })
    }

    @Test
    fun askReadingOneMeetingAtATimeFindsWhatTheFullListingFound() {
        for (seed in 1..20) {
            val dir = folder.newFolder("lib$seed")
            library(dir, 40, seed)
            val light = listLightAsBefore(dir)
            val files = MeetingFiles.list(dir)
            // In no particular order, as searchEach allows, each with its place in the listing.
            val read = ArrayList<Pair<Meeting, Int>>()
            MeetingFiles.forEach(files, null) { m, index -> read.add(m to index) }
            read.shuffle(Random(seed))
            for (question in listOf("budget plan", "zebra review", "hiring", "the", "")) {
                for (limit in listOf(0, 1, 4, 100)) {
                    val before = LibrarySearch.search(light, question, limit, now)
                    val after = LibrarySearch.searchEach(
                        { visit -> read.forEach { (m, i) -> visit(m, i) } },
                        { i -> MeetingFiles.read(files[i], null) },
                        question, limit, now
                    )
                    assertEquals(
                        before.map { listOf(it.meeting, it.score, it.excerpts, it.segmentIndex, it.term) },
                        after.map { listOf(it.meeting, it.score, it.excerpts, it.segmentIndex, it.term) }
                    )
                }
            }
        }
    }

    @Test
    fun askQuotesTheBestMeetingsAsReadAgainAndDropsOneThatIsGone() {
        // Six meetings whose titles match "plan" 6, 5, ... 1 times: scores best first by index.
        val meetings = (0 until 6).map { i ->
            Meeting(id = "a$i", title = "plan ".repeat(6 - i).trim(), createdAtMs = now)
        }
        val scan: ((Meeting, Int) -> Unit) -> Unit = { visit -> meetings.forEachIndexed { i, m -> visit(m, i) } }
        val reread = meetings.map { it.copy() }
        val loads = ArrayList<Int>()
        val hits = LibrarySearch.searchEach(scan, { i -> loads.add(i); reread[i] }, "plan", 4, now)
        assertEquals(listOf("a0", "a1", "a2", "a3"), hits.map { it.meeting.id })
        // Only the four best are read again, and the hits quote those copies.
        assertEquals(listOf(0, 1, 2, 3), loads)
        for ((n, hit) in hits.withIndex()) assertSame(reread[n], hit.meeting)
        // The best can no longer be read: left out, and the fifth does not take its place.
        val gone = LibrarySearch.searchEach(scan, { i -> if (i == 0) null else reread[i] }, "plan", 4, now)
        assertEquals(listOf("a1", "a2", "a3"), gone.map { it.meeting.id })
    }

    private val unlimited = Long.MAX_VALUE

    /** Cards with no restore ever, read at [readAt] (default: now). */
    private fun cards(readAt: () -> Long = System::currentTimeMillis) = LibraryCards({ false }, { 0L }, readAt)

    @Test
    fun cardsAreTheLightListingWithoutTheTranscripts() {
        val dir = folder.newFolder("meetings")
        library(dir, 60, 5)
        File(dir, "broken.json").writeText("{\"id\":\"broken\"")
        // Notes and a summary of white space only are no notes and no summary.
        val blank = Meeting(id = "blank", title = "Blank", createdAtMs = now).apply {
            notes = " \n\t "
            summary = "\n  "
        }
        assertTrue(AtomicJson.write(dir, "blank.json", blank.toJson().toString()))
        val cards = cards().list(dir, null, unlimited)
        val blankCard = cards.single { it.id == "blank" }
        assertFalse(blankCard.hasNotes())
        assertFalse(blankCard.hasSummary())
        val light = listLightAsBefore(dir)
        assertEquals(light.map { it.id }, cards.map { it.id })
        for ((a, b) in light.zip(cards)) {
            assertEquals(a.title, b.title)
            assertEquals(a.createdAtMs, b.createdAtMs)
            assertEquals(a.starred, b.starred)
            assertEquals(a.tags, b.tags)
            assertEquals(a.audioFile, b.audioFile)
            assertEquals(a.transcriptResumeMs, b.transcriptResumeMs)
            assertEquals(a.lineCount(), b.lineCount())
            assertEquals(a.speakerCount(), b.speakerCount())
            assertEquals(a.hasNotes(), b.hasNotes())
            assertEquals(a.hasSummary(), b.hasSummary())
            assertEquals("${a.id}.json", b.listed!!.fileName)
            assertTrue(b.segments.isEmpty())
            assertTrue(b.loadedPartially)
        }
    }

    @Test
    fun aFileThatHoldsAnotherMeetingCountsAsUnreadable() {
        val dir = folder.newFolder("meetings")
        val meetings = library(dir, 3, 15)
        val other = File(dir, "other.json")
        other.writeText(File(dir, "m1.json").readText())
        for (fields in listOf(null, setOf("id"), MeetingStore.HEADER_FIELDS)) {
            assertEquals("m1", MeetingFiles.read(File(dir, "m1.json"), fields).id)
            assertThrows(org.json.JSONException::class.java) { MeetingFiles.read(other, fields) }
        }
        val all = listOf("m0", "m1", "m2")
        val seen = ArrayList<String>()
        MeetingFiles.forEach(MeetingFiles.list(dir), null) { m, _ -> seen.add(m.id) }
        assertEquals(all, seen.sorted())
        // No card, which is a verdict: the next list, and one made from the
        // cache file, do not read it again.
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        assertEquals(all, cards.list(dir, cache, unlimited).map { it.id }.sorted())
        assertEquals(4, cards.lastRead)
        assertNull(LibraryCards.decode(cache.file.readBytes(), 1L)!!.getValue("other.json").card)
        for (again in listOf(cards, cards { now * 2 })) {
            assertEquals(all, again.list(dir, cache, unlimited).map { it.id }.sorted())
            assertEquals(0, again.lastRead)
        }
        // Nor does a reader that asks for the files themselves get it.
        seen.clear()
        cards.forEach(dir, cache, unlimited, setOf("id"), { true }) { m, _ -> seen.add(m.id) }
        assertEquals(all, seen.sorted())
        // It is listed once it holds its own meeting.
        assertTrue(AtomicJson.write(dir, "other.json", meetings[1].copy(id = "other").toJson().toString()))
        assertEquals(all + "other", cards.list(dir, cache, unlimited).map { it.id }.sorted())
    }

    @Test
    fun aMeetingIsItsFilesWhenTheNameIsItsIdExactly() {
        val meeting = Meeting(id = "m1", title = "t", createdAtMs = now)
        assertSame(meeting, MeetingFiles.own(File("meetings/m1.json"), meeting))
        for (name in listOf("m1", "M1.json", "m1.JSON", "m1.json.tmp", "m1 .json", ".json", "m2.json", "1-m1.json")) {
            assertThrows(name, org.json.JSONException::class.java) { MeetingFiles.own(File("meetings/$name"), meeting) }
        }
    }

    private fun shown(title: String, tags: List<String> = emptyList()) =
        LibraryCards.Card("a", title, 5L, true, tags, null, null, 3, 2, true, false)

    @Test
    fun aCardKeepsNoMoreOfATitleAndTagsThanAListCanShow() {
        val title = "t".repeat(LibraryCards.MAX_TITLE_CHARS)
        val tag = "g".repeat(LibraryCards.MAX_TAG_CHARS)
        val tags = List(LibraryCards.MAX_TAGS) { "g".repeat(10) }
        assertEquals(title, shown(title).title)
        assertEquals(tags, shown("", tags).tags)
        assertEquals("t".repeat(299) + "…", shown(title + "t").title)
        assertEquals(tags, shown("", tags + "one more").tags)
        assertEquals(listOf(tag), shown("", listOf(tag + "g")).tags)
        // The first ones that have 1 000 characters between them, each of them whole.
        assertEquals(LibraryCards.MAX_TAGS_CHARS, tags.sumOf { it.length })
        assertEquals(List(10) { tag }, shown("", List(11) { tag }).tags)
        assertEquals(List(90) { "g".repeat(11) }, shown("", List(100) { "g".repeat(11) }).tags)
        assertEquals(List(9) { tag } + "a", shown("", List(9) { tag } + "a" + tag + "b").tags)
        // Never half of a character.
        val face = "\uD83D\uDE00"
        assertEquals("t".repeat(297) + face + "…", shown("t".repeat(297) + face + "and more").title)
        assertEquals("t".repeat(298) + "…", shown("t".repeat(298) + face + "and more").title)
        assertEquals(listOf("g".repeat(98) + face), shown("", listOf("g".repeat(98) + face + "g")).tags)
        assertEquals(listOf("g".repeat(99)), shown("", listOf("g".repeat(99) + face)).tags)
        // A scan is told when the file may say more.
        for (cut in listOf(
            shown(title + "t"), shown("t".repeat(298) + face + "and more"), shown("", tags + "one more"),
            shown("", listOf("a", tag + "g")), shown("", listOf("g".repeat(99) + face)),
            shown("", List(11) { tag }), shown("", List(100) { "g".repeat(11) }), shown("", List(9) { tag } + "a" + tag)
        )) {
            assertTrue(cut.mayBeShortened)
        }
        assertFalse(shown("Weekly sync", listOf("budget", "hiring")).mayBeShortened)
        assertFalse(shown("Weekly sync", List(60) { "client-$it" }).mayBeShortened)
    }

    @Test
    fun aMeetingWithVeryManyTagsIsListedShortAndKeptWhole() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 21)
        val big = Meeting(id = "big", title = "Quarterly planning ".repeat(60) + "aardvark", createdAtMs = now).apply {
            repeat(100_000) { tags.add("tag number $it") }
        }
        val file = File(dir, "big.json")
        assertTrue(AtomicJson.write(dir, "big.json", big.toJson().toString()))
        val before = file.readText()
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val texts = SearchTexts(unlimited)
        val cards = cards { now * 2 }
        val listed = cards.list(dir, cache, unlimited) { card, read -> texts.offer(card, read) }
        // The same read from its file and, in a new process, from the cache file, which stays small.
        assertTrue("${cache.file.length()}", cache.file.length() < 10_000L)
        val again = cards { now * 2 }
        for (list in listOf(listed, again.list(dir, cache, unlimited))) {
            val card = list.single { it.id == "big" }
            assertEquals(big.title.take(LibraryCards.MAX_TITLE_CHARS - 1) + "…", card.title)
            assertEquals(big.tags.take(card.tags.size), card.tags)
            val chars = card.tags.sumOf { it.length }
            assertTrue("$chars", chars <= LibraryCards.MAX_TAGS_CHARS)
            assertTrue("$chars", chars + big.tags[card.tags.size].length > LibraryCards.MAX_TAGS_CHARS)
        }
        assertEquals(0, again.lastRead)
        // The search reads the file's own words.
        for (typed in listOf("aardvark", "tag number 99999")) {
            assertEquals(listOf("big"), texts.search(listed, typed, { null }) { false }!!.matched.map { it.id })
        }
        // And so does a scan, for this meeting only.
        val seen = HashMap<String, Meeting>()
        cards.forEach(dir, cache, unlimited, MeetingStore.HEADER_FIELDS + "tags", { false }) { m, _ -> seen[m.id] = m }
        assertEquals(setOf("m0", "m1", "m2", "big"), seen.keys)
        assertEquals(big.title, seen.getValue("big").title)
        assertEquals(big.tags, seen.getValue("big").tags)
        assertEquals(listOf("big"), seen.values.filter { it.listed == null }.map { it.id })
        assertEquals(before, file.readText())
    }

    @Test
    fun aSeriesWithALongNameIsStillFoundForTheBrief() {
        val dir = folder.newFolder("meetings")
        library(dir, 5, 22)
        // Alike in all that a card shows of them.
        val name = "Quarterly planning ".repeat(40)
        for ((id, title) in listOf("a" to "$name north 1", "b" to "$name north 2", "c" to "$name south")) {
            val m = Meeting(id = id, title = title, createdAtMs = now)
            assertTrue(AtomicJson.write(dir, "$id.json", m.toJson().toString()))
        }
        val cards = cards()
        val untitled = MeetingGroups.Untitled({ "Recording $it" })
        val found = PreMeetingBriefActivity.seriesIn(MeetingGroups.normalizeTitle("$name north"), untitled) { fields, needsFile, visit ->
            cards.forEach(dir, null, unlimited, fields + "id", needsFile, visit)
        }
        assertEquals(setOf("a", "b"), found.map { it.id }.toSet())
    }

    @Test
    fun aFileLargerThanTheLimitIsLeftOutAndCounted() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 2)
        val max = File(dir, "m1.json").length() - 1
        val list = cards()
        repeat(2) {
            val cards = list.list(dir, null, max)
            val expected = listLightAsBefore(dir).filter { File(dir, "${it.id}.json").length() <= max }
            assertEquals(expected.map { it.id }, cards.map { it.id })
            assertFalse(cards.any { it.id == "m1" })
            // Counted on every list, read or remembered.
            assertEquals(3 - expected.size, list.lastTooLarge)
        }
    }

    @Test
    fun theSizeLimitIsASixteenthOfTheHeapUpToWhatARestoreAccepts() {
        val mb = 1024L * 1024
        // No floor: below a 128 MB heap the limit goes below 8 MB.
        assertEquals(5 * mb, MeetingStore.maxListedBytes(80 * mb))
        assertEquals(6 * mb, MeetingStore.maxListedBytes(96 * mb))
        assertEquals(7 * mb, MeetingStore.maxListedBytes(112 * mb))
        assertEquals(8 * mb, MeetingStore.maxListedBytes(128 * mb))
        assertEquals(16 * mb, MeetingStore.maxListedBytes(256 * mb))
        assertEquals(32 * mb, MeetingStore.maxListedBytes(512 * mb))
        assertEquals(64 * mb, MeetingStore.maxListedBytes(4096 * mb))
    }

    @Test
    fun aSameLengthEditInTheSameSecondIsSeen() {
        val dir = folder.newFolder("meetings")
        val m = Meeting(id = "a", title = "Plan A", createdAtMs = now)
        AtomicJson.write(dir, "a.json", m.toJson().toString())
        val file = File(dir, "a.json")
        val time = file.lastModified()
        val cards = cards()
        assertEquals("Plan A", cards.list(dir, null, unlimited).single().title)
        m.title = "Plan B"
        AtomicJson.write(dir, "a.json", m.toJson().toString())
        // As a filesystem that counts whole seconds would show it.
        file.setLastModified(time)
        assertEquals("Plan B", cards.list(dir, null, unlimited).single().title)
    }

    /**
     * The production half of the guard the next tests inject: AtomicJson
     * counts a write as begun before it touches the file and as over only
     * once it is, so a list reading meanwhile sees it as under way. The
     * write is held open at its temp file, made a FIFO nobody reads yet.
     */
    @Test
    fun atomicJsonCountsAWriteAsUnderWayUntilItIsOver() {
        val dir = folder.newFolder("fifo")
        val file = File(dir, "a.json")
        val tmp = File(dir, "a.json.tmp")
        val made = try {
            ProcessBuilder("mkfifo", tmp.path).start().waitFor() == 0
        } catch (_: Exception) {
            false
        }
        Assume.assumeTrue("mkfifo is not available", made)
        val before = AtomicJson.writesStarted(file)
        val writer = Thread { AtomicJson.write(dir, "a.json", "{}") }.apply { isDaemon = true }
        writer.start()
        try {
            val deadline = System.currentTimeMillis() + 10_000L
            while (AtomicJson.writesStarted(file) == before && System.currentTimeMillis() < deadline) Thread.sleep(5)
            assertEquals(before + 1, AtomicJson.writesStarted(file))
            // Blocked opening its temp file: under way.
            assertNotEquals("a write under way shows as over", AtomicJson.writesStarted(file), AtomicJson.writesFinished(file))
            tmp.inputStream().use { it.readBytes() }
            writer.join(10_000L)
            assertFalse(writer.isAlive)
            assertEquals(AtomicJson.writesStarted(file), AtomicJson.writesFinished(file))
        } finally {
            // Never leave the write (and AtomicJson's lock) held for the other tests.
            if (writer.isAlive) {
                runCatching { java.io.RandomAccessFile(tmp, "rw").close() }
                writer.join(10_000L)
            }
        }
    }

    @Test
    fun aCardReadWhileItsFileIsBeingWrittenIsNotKept() {
        val dir = folder.newFolder("meetings")
        val file = File(dir, "a.json")
        file.writeText(Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val time = file.lastModified()
        // A write has begun (its count is up) and has not renamed its file yet.
        var started = 1L
        var finished = 0L
        val cards = LibraryCards({ false }, { 0L }, { time + 5_000L }, { started }, { finished })
        assertEquals("Plan A", cards.list(dir, null, unlimited).single().title)
        // The write lands: same length, same second, and the counts agree again.
        file.writeText(Meeting(id = "a", title = "Plan B", createdAtMs = now).toJson().toString())
        file.setLastModified(time)
        finished = 1L
        assertEquals("Plan B", cards.list(dir, null, unlimited).single().title)
        assertEquals(1L, started)
    }

    @Test
    fun aWriteBetweenTheTwoCountsIsSeen() {
        val dir = folder.newFolder("meetings")
        val file = File(dir, "a.json")
        file.writeText(Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val time = file.lastModified()
        var count = 0L
        var landOnNextCount = false
        // A whole write (begun and over, same length and second) lands right
        // after the first of the two counts the list takes of the file.
        val counted = {
            val seen = count
            if (landOnNextCount) {
                landOnNextCount = false
                file.writeText(Meeting(id = "a", title = "Plan B", createdAtMs = now).toJson().toString())
                file.setLastModified(time)
                count++
            }
            seen
        }
        val cards = LibraryCards({ false }, { 0L }, { time + 5_000L }, { count }, { counted() })
        assertEquals("Plan A", cards.list(dir, null, unlimited).single().title)
        landOnNextCount = true
        assertEquals("Plan B", cards.list(dir, null, unlimited).single().title)
    }

    /**
     * A read that fails for a reason other than the file's content (here the
     * file is away for exactly that read and comes back unchanged: same
     * length and time), as for too many open files, a read error or a file
     * moved for a moment: it costs that list only. The cards ask the time
     * between the file's stamp and its read, so the file is moved away there.
     */
    private fun listWithOneFailedRead(cache: LibraryCards.CacheFile?): Triple<File, LibraryCards, List<String>> {
        val dir = folder.newFolder()
        AtomicJson.write(dir, "a.json", Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val file = File(dir, "a.json")
        val aside = File(folder.root, "aside-${dir.name}.json")
        val time = file.lastModified()
        var fail = true
        val cards = cards {
            if (fail) {
                fail = false
                assertTrue(file.renameTo(aside))
            }
            time + 5_000L
        }
        val first = cards.list(dir, cache, unlimited).map { it.id }
        assertTrue(aside.renameTo(file))
        assertEquals(time, file.lastModified())
        return Triple(dir, cards, first)
    }

    @Test
    fun aReadThatFailsForAnIoErrorIsNotRememberedInThisProcess() {
        val (dir, cards, first) = listWithOneFailedRead(null)
        // Left out of the list that failed, as the light listing did.
        assertTrue(first.isEmpty())
        assertEquals(listOf("a"), cards.list(dir, null, unlimited).map { it.id })
    }

    @Test
    fun aReadThatFailsForAnIoErrorIsNotWrittenToTheCacheFile() {
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val (dir, _, _) = listWithOneFailedRead(cache)
        // A new process, starting from the cache file.
        assertEquals(listOf("a"), cards { now + 60_000L }.list(dir, cache, unlimited).map { it.id })
    }

    @Test
    fun aRestoreDropsEveryCard() {
        val dir = folder.newFolder("meetings")
        AtomicJson.write(dir, "a.json", Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val file = File(dir, "a.json")
        var restores = 0L
        val cards = LibraryCards({ false }, { restores })
        assertEquals("Plan A", cards.list(dir, null, unlimited).single().title)
        // A restore replaces the file without AtomicJson, same length and time.
        val time = file.lastModified()
        file.writeText(Meeting(id = "a", title = "Plan B", createdAtMs = now).toJson().toString())
        file.setLastModified(time)
        restores++
        assertEquals("Plan B", cards.list(dir, null, unlimited).single().title)
    }

    @Test
    fun nothingReadDuringARestoreIsKept() {
        val dir = folder.newFolder("meetings")
        AtomicJson.write(dir, "a.json", Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val file = File(dir, "a.json")
        val cards = LibraryCards({ true }, { 1L })
        assertEquals("Plan A", cards.list(dir, null, unlimited).single().title)
        val time = file.lastModified()
        file.writeText(Meeting(id = "a", title = "Plan B", createdAtMs = now).toJson().toString())
        file.setLastModified(time)
        assertEquals("Plan B", cards.list(dir, null, unlimited).single().title)
    }

    @Test
    fun aDirectoryThatCannotBeListedKeepsTheCards() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 6)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        assertEquals(3, cards.list(dir, cache, unlimited).size)
        val saved = cache.file.readBytes()
        // Listing fails (here: the directory is away for that list).
        val aside = File(folder.root, "away")
        assertTrue(dir.renameTo(aside))
        assertTrue(cards.list(dir, cache, unlimited).isEmpty())
        assertTrue(aside.renameTo(dir))
        // Nothing was forgotten, here or on disk: no file is read again.
        assertTrue(saved.contentEquals(cache.file.readBytes()))
        assertEquals(3, cards.list(dir, cache, unlimited).size)
        assertEquals(0, cards.lastRead)
    }

    /** Writes "a" as "Plan A", lists it into [cache] at [readAfterMs] past its time, then damages it unseen. */
    private fun cachedThenDamaged(readAfterMs: Long, build: Long = 1L): Pair<File, File> {
        val dir = folder.newFolder()
        val cache = File(folder.root, "cards-$readAfterMs-$build")
        AtomicJson.write(dir, "a.json", Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        val file = File(dir, "a.json")
        val time = file.lastModified()
        cards { time + readAfterMs }.list(dir, LibraryCards.CacheFile(cache, build), unlimited)
        // Same length and time, content no reader can parse.
        file.writeText("x".repeat(file.length().toInt()))
        file.setLastModified(time)
        return dir to cache
    }

    @Test
    fun aCardFromTheCacheFileIsTrustedOnlyWhenReadWellAfterItsFileChanged() {
        val (oldDir, oldCache) = cachedThenDamaged(5_000L)
        // A new process: the card from the cache file is used, the file not read.
        assertEquals(
            "Plan A",
            cards().list(oldDir, LibraryCards.CacheFile(oldCache, 1L), unlimited).single().title
        )
        val (racyDir, racyCache) = cachedThenDamaged(500L)
        // Read within the file's second: never kept on disk, so the file is read again.
        assertTrue(cards().list(racyDir, LibraryCards.CacheFile(racyCache, 1L), unlimited).isEmpty())
    }

    @Test
    fun aCacheFileFromAnotherBuildIsNotUsed() {
        val (dir, cache) = cachedThenDamaged(5_000L, build = 7L)
        assertNotNull(LibraryCards.decode(cache.readBytes(), 7L))
        // The app was updated since: the file is read again (and is damaged now).
        assertTrue(cards { now * 2 }.list(dir, LibraryCards.CacheFile(cache, 8L), unlimited).isEmpty())
        // Written again for this build, with what the file says now.
        assertNull(LibraryCards.decode(cache.readBytes(), 8L)!!.getValue("a.json").card)
        assertNull(LibraryCards.decode(cache.readBytes(), 7L))
    }

    @Test
    fun cacheFileRoundTripsAndRefusesDamage() {
        val card = LibraryCards.Card("a", "Tïtle", 5L, true, listOf("x", "y"), null, 42L, 3, 2, true, false)
        val entries = mapOf(
            "a.json" to LibraryCards.Entry(LibraryCards.Stamp(7L, 10L, 20L), 30L, card),
            "b.json" to LibraryCards.Entry(LibraryCards.Stamp(7L, 11L, 21L), 31L, null)
        )
        val bytes = LibraryCards.encode(entries, 99L)
        val back = LibraryCards.decode(bytes, 99L)!!
        assertEquals(setOf("a.json", "b.json"), back.keys)
        val a = back.getValue("a.json")
        assertEquals(LibraryCards.Stamp(LibraryCards.FROM_DISK, 10L, 20L), a.stamp)
        assertEquals(30L, a.readAtMs)
        val m = a.card!!.toMeeting(1L, "a.json")
        assertEquals("Tïtle", m.title)
        assertEquals(listOf("x", "y"), m.tags)
        assertEquals(42L, m.transcriptResumeMs)
        assertNull(m.audioFile)
        assertEquals(3, m.lineCount())
        assertEquals(2, m.speakerCount())
        assertNull(back.getValue("b.json").card)
        // Another build's file is not read.
        assertNull(LibraryCards.decode(bytes, 98L))
        for (i in bytes.indices) {
            val damaged = bytes.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertNull("byte $i", LibraryCards.decode(damaged, 99L))
        }
        assertNull(LibraryCards.decode(bytes.copyOf(bytes.size - 1), 99L))
    }

    @Test
    fun trustOnDiskNeedsTwoSecondsAfterTheFileTime() {
        fun entry(generation: Long, readAt: Long) =
            LibraryCards.Entry(LibraryCards.Stamp(generation, 10L, 1_000L), readAt, null)
        val now = LibraryCards.Stamp(3L, 10L, 1_000L)
        assertTrue(LibraryCards.valid(entry(3L, 1_001L), now))
        assertFalse(LibraryCards.valid(entry(2L, 9_000L), now))
        assertFalse(LibraryCards.valid(entry(LibraryCards.FROM_DISK, 2_999L), now))
        assertTrue(LibraryCards.valid(entry(LibraryCards.FROM_DISK, 3_000L), now))
        assertFalse(LibraryCards.valid(entry(3L, 1_001L), now.copy(length = 11L)))
        assertFalse(LibraryCards.valid(entry(3L, 1_001L), now.copy(modifiedMs = 1_001L)))
    }

    @Test
    fun aCardReadWithinItsFilesSecondDoesNotRewriteTheCacheFile() {
        val dir = folder.newFolder("meetings")
        val m = Meeting(id = "a", title = "Plan A", createdAtMs = now)
        AtomicJson.write(dir, "a.json", m.toJson().toString())
        AtomicJson.write(dir, "b.json", Meeting(id = "b", title = "Other", createdAtMs = now).toJson().toString())
        val file = File(dir, "a.json")
        var readAt = now
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { readAt }
        fun save(title: String, at: Long) {
            m.title = title
            AtomicJson.write(dir, "a.json", m.toJson().toString())
            file.setLastModified(at)
            File(dir, "b.json").setLastModified(now - 60_000L)
        }
        save("Plan A", now - 60_000L)
        cards.list(dir, cache, unlimited)
        assertEquals(2, LibraryCards.decode(cache.file.readBytes(), 1L)!!.size)
        // Saved again (a recording does it every few seconds) and listed within the second.
        save("Plan B", now)
        readAt = now + 500L
        cards.list(dir, cache, unlimited)
        // Its trusted card left the file.
        assertEquals(setOf("b.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        cache.file.setLastModified(1_000L)
        save("Plan C", now + 1_000L)
        readAt = now + 1_500L
        assertEquals("Plan C", cards.list(dir, cache, unlimited).first { it.id == "a" }.title)
        // Nothing a save would write changed: the cache file was not written again.
        assertEquals(1_000L, cache.file.lastModified())
    }

    @Test
    fun erasingDropsCardsFromTheCacheFileAndItsTempFile() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 4)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        cards.list(dir, cache, unlimited)
        assertEquals(3, LibraryCards.decode(cache.file.readBytes(), 1L)!!.size)
        // A save cut off by a process death left its temp file: an erase
        // removes it even when it has no card to drop.
        cache.tmp.writeBytes(cache.file.readBytes())
        cards.forgetMissing(dir, cache)
        assertFalse(cache.tmp.exists())
        File(dir, "m1.json").delete()
        cards.forgetMissing(dir, cache)
        assertEquals(setOf("m0.json", "m2.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        assertFalse(cache.tmp.exists())
    }

    /**
     * A list begun before a restore keeps in memory what it reads while the
     * restore runs (its own save refuses). An erase or a delete after the
     * restore, before the next list, must not write those cards to the cache
     * file, which a new process would trust.
     */
    @Test
    fun anEraseOrDeleteAfterARestoreDoesNotSaveCardsReadWhileItRan() {
        val forgets = listOf<(LibraryCards, File, LibraryCards.CacheFile) -> Unit>(
            { cards, dir, cache -> cards.forgetMissing(dir, cache) },
            { cards, _, cache -> cards.forget("gone.json", cache) }
        )
        for ((round, forget) in forgets.withIndex()) {
            val dir = folder.newFolder("meetings$round")
            val cache = LibraryCards.CacheFile(File(folder.root, "cards$round"), 1L)
            val file = File(dir, "a.json")
            file.writeText(Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
            val time = file.lastModified()
            var restoring = false
            var restores = 0L
            var beginRestore = true
            lateinit var cards: LibraryCards
            cards = LibraryCards({ restoring }, { restores }, {
                if (beginRestore) {
                    // The restore begins while the list reads (BackupManager:
                    // count, flag, then forgetAll).
                    beginRestore = false
                    restores++
                    restoring = true
                    cards.forgetAll(cache.file)
                }
                time + 5_000L
            })
            assertEquals("Plan A", cards.list(dir, cache, unlimited).single().title)
            // The restore puts back a meeting of the same length and time, then ends.
            file.writeText(Meeting(id = "a", title = "Plan B", createdAtMs = now).toJson().toString())
            file.setLastModified(time)
            restoring = false
            forget(cards, dir, cache)
            // A new process starts from the cache file.
            val fresh = LibraryCards({ false }, { 0L }, { time + 60_000L })
            assertEquals("round $round", "Plan B", fresh.list(dir, cache, unlimited).single().title)
        }
    }

    @Test
    fun aDeletedMeetingsCardLeavesTheCacheFile() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 6)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        cards.list(dir, cache, unlimited)
        assertEquals(3, LibraryCards.decode(cache.file.readBytes(), 1L)!!.size)
        // A save cut off by a process death left its temp file.
        cache.tmp.writeBytes(cache.file.readBytes())
        // MeetingStore.delete or deleteReturning: the file goes, then its card.
        File(dir, "m1.json").delete()
        cards.forget("m1.json", cache)
        assertEquals(setOf("m0.json", "m2.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        assertFalse(cache.tmp.exists())
        // First thing in a process, before any list: read from the cache file, dropped there.
        File(dir, "m2.json").delete()
        cards { now * 2 }.forget("m2.json", cache)
        assertEquals(setOf("m0.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        // Not written while a restore runs (it deletes the file itself).
        val restoring = LibraryCards({ true }, { 0L }, { now * 2 })
        restoring.forget("m0.json", cache)
        assertEquals(setOf("m0.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        // With no cache file named, only the cards held here go.
        File(dir, "m0.json").delete()
        val written = cache.file.lastModified()
        cards.forget("m0.json", null)
        assertEquals(written, cache.file.lastModified())
        cards.list(dir, cache, unlimited)
        assertTrue(LibraryCards.decode(cache.file.readBytes(), 1L)!!.isEmpty())
    }

    @Test
    fun aCacheFileThatCannotBeWrittenAgainGoesWithTheTitlesInIt() {
        val drops = listOf<(LibraryCards, File, LibraryCards.CacheFile) -> Unit>(
            { cards, dir, cache -> cards.forgetMissing(dir, cache) },
            { cards, _, cache -> cards.forget("m1.json", cache) },
            { cards, dir, cache -> cards.list(dir, cache, unlimited) }
        )
        for ((round, drop) in drops.withIndex()) {
            val dir = folder.newFolder("meetings$round")
            library(dir, 3, 4)
            val cache = LibraryCards.CacheFile(File(folder.root, "cards$round"), 1L)
            val cards = cards { now * 2 }
            cards.list(dir, cache, unlimited)
            assertEquals(3, LibraryCards.decode(cache.file.readBytes(), 1L)!!.size)
            // As on a full phone, no save can write its temporary file.
            assertTrue(File(cache.tmp, "in the way").mkdirs())
            File(dir, "m1.json").delete()
            drop(cards, dir, cache)
            assertFalse("round $round", cache.file.exists())
            cards.list(dir, cache, unlimited)
            assertFalse("round $round", cache.file.exists())
            // With room again the next list writes the cards it has, though no meeting changed.
            assertTrue(cache.tmp.deleteRecursively())
            assertEquals(setOf("m0", "m2"), cards.list(dir, cache, unlimited).map { it.id }.toSet())
            assertEquals(0, cards.lastRead)
            assertEquals(setOf("m0.json", "m2.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        }
    }

    @Test
    fun cardsThatCouldNotBePutInPlaceAreWrittenByTheNextList() {
        val dir = folder.newFolder("meetings")
        library(dir, 2, 4)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        assertTrue(File(cache.file, "in the way").mkdirs())
        assertEquals(2, cards.list(dir, cache, unlimited).size)
        assertFalse(cache.tmp.exists())
        assertTrue(cache.file.deleteRecursively())
        cards.list(dir, cache, unlimited)
        assertEquals(0, cards.lastRead)
        assertEquals(2, LibraryCards.decode(cache.file.readBytes(), 1L)!!.size)
    }

    @Test
    fun aMeetingMovedOutLeavesTheCacheFileAtTheNextList() {
        val dir = folder.newFolder("meetings")
        library(dir, 3, 15)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        cards.list(dir, cache, unlimited)
        assertEquals(setOf("m0.json", "m1.json", "m2.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
        // Moved to Recently deleted (MeetingStore.moveOut: a rename out of the library).
        val trash = folder.newFolder("trash")
        assertTrue(File(dir, "m1.json").renameTo(File(trash, "m1.json")))
        assertEquals(setOf("m0", "m2"), cards.list(dir, cache, unlimited).map { it.id }.toSet())
        assertEquals(setOf("m0.json", "m2.json"), LibraryCards.decode(cache.file.readBytes(), 1L)!!.keys)
    }

    @Test
    fun aRestoreForgetsTheCacheFileAndItsTempFile() {
        val dir = folder.newFolder("meetings")
        library(dir, 2, 8)
        val cache = LibraryCards.CacheFile(File(folder.root, "cards"), 1L)
        val cards = cards { now * 2 }
        cards.list(dir, cache, unlimited)
        cache.tmp.writeBytes(cache.file.readBytes())
        cards.forgetAll(cache.file)
        assertFalse(cache.file.exists())
        assertFalse(cache.tmp.exists())
        // Every file is read again.
        cards.list(dir, null, unlimited)
        assertEquals(2, cards.lastRead)
    }

    @Test
    fun theBriefAndFollowUpsKeepTheOrderTheFullListingGave() {
        val dir = folder.newFolder("meetings")
        // Dated on four days, so most dates tie, with a few of another series on the same days.
        library(dir, 40, 14)
        for (i in 0 until 6) {
            val other = Meeting(id = "x$i", title = "Budget review", createdAtMs = now - (i % 3) * 86_400_000L).apply {
                actionItems.add(ActionItem("check the numbers", "Ben", i % 2 == 0))
            }
            assertTrue(AtomicJson.write(dir, "x$i.json", other.toJson().toString()))
        }
        val fields = MeetingStore.ACTION_FIELDS + MeetingStore.NOTICE_FIELDS
        // What MeetingStore.listPartial gave them: every file read, then a stable sort by date.
        val read = ArrayList<Meeting>()
        MeetingFiles.forEach(MeetingFiles.list(dir), fields + "id") { m, _ -> read.add(m) }
        val listed = read.sortedByDescending { it.createdAtMs }
        val scan: ((Meeting, Int) -> Unit) -> Unit = { visit ->
            MeetingFiles.forEach(MeetingFiles.list(dir), fields + "id", visit)
        }
        val open = listed.filter { m -> m.actionItems.any { !it.done } }
        assertTrue(open.size in 5 until listed.size)
        assertEquals(open.map { it.id }, FollowUpsActivity.withOpenItems(scan).map { it.id })
        val untitled = MeetingGroups.Untitled({ "Recording $it" })
        val key = MeetingGroups.normalizeTitle("Weekly sync 1")
        val series = listed.filter { MeetingGroups.normalizeTitle(it.title) == key }
        assertTrue(series.size in 5 until listed.size)
        val brief = PreMeetingBriefActivity.seriesIn(key, untitled) { read, _, visit ->
            assertEquals(fields, read)
            scan(visit)
        }
        assertEquals(series.map { it.id }, brief.map { it.id })
    }

    @Test
    fun homeSearchFindsWhatTheKeptBlobsFound() {
        val dir = folder.newFolder("meetings")
        library(dir, 50, 9)
        val light = listLightAsBefore(dir)
        val cards = cards().list(dir, null, unlimited)
        val load = { card: Meeting -> MeetingFiles.read(MeetingFiles.fileOf(dir, card)!!, null) }
        for (typed in listOf("budget", "ana: zebra", "weekly sync 1", "send", "nothing like this")) {
            val query = HomeSearch.normalizeQuery(typed)
            val moments = HashMap<String, HomeSearch.Moment>()
            val matched = light.filter { m ->
                val indexed = HomeSearch.index(m)
                HomeSearch.matches(indexed.blob, query).also {
                    if (it) HomeSearch.moment(m, indexed, query)?.let { mo -> moments[m.id] = mo }
                }
            }
            for (budget in listOf(0L, 20_000L, unlimited)) {
                val texts = SearchTexts(budget)
                repeat(2) {
                    val result = texts.search(cards, query, load) { false }!!
                    assertEquals(matched.map { it.id }, result.matched.map { it.id })
                    assertEquals(moments, result.moments)
                }
            }
        }
    }

    private fun card(m: Meeting, readNumber: Long, fileName: String = "${m.id}.json") =
        LibraryCards.Card.of(m).toMeeting(readNumber, fileName)

    @Test
    fun homeSearchReadsAgainOnlyWhatChangedOrDidNotFit() {
        val rnd = Random(2)
        val meetings = (0 until 5).map { meeting("m$it", now, rnd) }
        val byId = meetings.associateBy { it.id }
        var loads = 0
        val load = { card: Meeting -> loads++; byId[card.id] }
        val texts = SearchTexts(unlimited)
        val cards = meetings.map { card(it, 1L) }
        texts.search(cards, "budget", load) { false }
        assertEquals(5, loads)
        texts.search(cards, "plan", load) { false }
        assertEquals(5, loads)
        // m2 was read again by the list: its kept text is out of date.
        val changed = cards.toMutableList().also { it[2] = card(meetings[2], 2L) }
        texts.retain(changed)
        texts.search(changed, "plan", load) { false }
        assertEquals(6, loads)
        // Nothing fits: every search reads every meeting.
        val none = SearchTexts(0L)
        loads = 0
        none.search(cards, "budget", load) { false }
        none.search(cards, "budget", load) { false }
        assertEquals(10, loads)
        // A newer search stops this one.
        assertNull(none.search(cards, "budget", load) { true })
    }

    @Test
    fun homeSearchKeepsTextByTheFileItsCardCameFrom() {
        // Two cards with one id: no list gives them (MeetingFiles.own), and neither text would answer for the other.
        val a = Meeting(id = "x", title = "alpha", createdAtMs = now)
        val b = Meeting(id = "x", title = "beta", createdAtMs = now)
        val cards = listOf(card(a, 1L, "a.json"), card(b, 2L, "b.json"))
        var loads = 0
        val byFile = mapOf("a.json" to a, "b.json" to b)
        val load = { card: Meeting -> loads++; byFile[card.listed!!.fileName] }
        val texts = SearchTexts(unlimited)
        assertEquals(listOf("alpha"), texts.search(cards, "alpha", load) { false }!!.matched.map { it.title })
        assertEquals(listOf("beta"), texts.search(cards, "beta", load) { false }!!.matched.map { it.title })
        assertEquals(2, loads)
        // And the store reads the card's own file.
        val dir = folder.newFolder("meetings")
        assertEquals(File(dir, "b.json"), MeetingFiles.fileOf(dir, cards[1]))
        assertEquals(File(dir, "x.json"), MeetingFiles.fileOf(dir, a))
        assertNull(MeetingFiles.fileOf(dir, card(a, 1L, "../a.json")))
    }

    @Test
    fun theListsReadsFillTheSearchTextsWithinTheBudget() {
        val dir = folder.newFolder("meetings")
        library(dir, 20, 12)
        val texts = SearchTexts(unlimited)
        val list = cards()
        val cards = list.list(dir, null, unlimited) { card, read -> texts.offer(card, read) }
        assertEquals(20, list.lastRead)
        var loads = 0
        val load = { card: Meeting -> loads++; MeetingFiles.read(MeetingFiles.fileOf(dir, card)!!, null) }
        assertEquals(0, texts.prefill(cards, load) { false })
        texts.search(cards, "budget", load) { false }
        assertEquals(0, loads)
        // A budget that holds a few of them: the rest is read at every search.
        val one = MeetingFiles.read(MeetingFiles.fileOf(dir, cards.first())!!, null)
        val small = SearchTexts(5 * SearchTexts.costOf(one, HomeSearch.index(one)))
        val again = cards().list(dir, null, unlimited) { card, read -> small.offer(card, read) }
        small.search(again, "budget", load) { false }
        val unkept = loads
        assertTrue(unkept in 1..19)
        small.search(again, "budget", load) { false }
        assertEquals(2 * unkept, loads)
    }

    @Test
    fun prefillKeepsNewestFirstWithinTheBudgetAndStopsWhenCancelled() {
        // Listed newest first, all the same size.
        val meetings = (0 until 10).map { meeting("p$it", now - it * 1_000L, Random(4)) }
        val byId = meetings.associateBy { it.id }
        val cards = meetings.map { card(it, 1L) }
        val cost = SearchTexts.costOf(meetings[0], HomeSearch.index(meetings[0]))
        assertTrue(meetings.all { SearchTexts.costOf(it, HomeSearch.index(it)) == cost })
        val loaded = ArrayList<String>()
        val load = { card: Meeting -> loaded.add(card.id); byId[card.id] }
        // Room for three: the three newest are kept, and the fourth, read to
        // find that it does not fit, ends the prefill.
        val texts = SearchTexts(3 * cost + cost / 2)
        assertEquals(4, texts.prefill(cards, load) { false })
        assertEquals(listOf("p0", "p1", "p2", "p3"), loaded)
        loaded.clear()
        texts.search(cards.take(3), "budget", load) { false }
        assertTrue(loaded.isEmpty())
        // Stopped by a search (or the screen going) before the next file.
        val other = SearchTexts(unlimited)
        var left = 2
        loaded.clear()
        assertEquals(2, other.prefill(cards, load) { left-- <= 0 })
        assertEquals(listOf("p0", "p1"), loaded)
    }

    @Test
    fun prefillReadsEachFileOncePerReadOfItByTheListAndAgainAfterADrop() {
        val rnd = Random(5)
        val meetings = (0 until 6).map { meeting("q$it", now - it * 1_000L, rnd) }
        val byId = meetings.associateBy { it.id }
        var cards = meetings.map { card(it, 1L) }
        var loads = 0
        val load = { card: Meeting -> loads++; byId[card.id] }
        val texts = SearchTexts(unlimited)
        assertEquals(6, texts.prefill(cards, load) { false })
        // Read already: a later prefill (the next resume) reads nothing.
        assertEquals(0, texts.prefill(cards, load) { false })
        // Android asked for memory back (on Android 14 and later, about a
        // minute after the app left the screen): dropped, and the next
        // prefill, after the next list, reads it all again.
        texts.clear()
        loads = 0
        assertEquals(6, texts.prefill(cards, load) { false })
        texts.search(cards, "budget", load) { false }
        assertEquals(6, loads)
        // A search before that prefill reads what it needs and keeps it,
        // and the prefill then has nothing left to read.
        texts.clear()
        loads = 0
        texts.search(cards, "budget", load) { false }
        texts.search(cards, "plan", load) { false }
        assertEquals(6, loads)
        assertEquals(0, texts.prefill(cards, load) { false })
        // A meeting read again by the list (it changed) is read again.
        cards = cards.toMutableList().also { it[4] = card(meetings[4], 2L) }
        texts.retain(cards)
        assertEquals(1, texts.prefill(cards, load) { false })
    }

    @Test
    fun thePrefillLeavesFilesOverItsLimitToTheSearches() {
        val dir = folder.newFolder("meetings")
        library(dir, 5, 13)
        val cards = cards().list(dir, null, unlimited)
        val sizes = cards.associate { it.id to File(dir, it.listed!!.fileName).length() }
        val limit = sizes.values.max() - 1
        val over = sizes.filterValues { it > limit }.keys
        assertTrue(over.isNotEmpty() && over.size < cards.size)
        for (card in cards) {
            val read = MeetingFiles.readListed(dir, card, limit)
            if (card.id in over) assertNull(read) else assertEquals(card.id, read!!.id)
            // With no limit (the searches) every one is read.
            assertEquals(card.id, MeetingFiles.readListed(dir, card)!!.id)
        }
        // The prefill reads every file but those, and the first search reads only those.
        val texts = SearchTexts(unlimited)
        texts.prefill(cards, { MeetingFiles.readListed(dir, it, limit) }) { false }
        val searched = ArrayList<String>()
        texts.search(cards, "budget", { searched.add(it.id); MeetingFiles.readListed(dir, it) }) { false }
        assertEquals(over, searched.toSet())
        assertEquals(over.size, searched.size)
    }

    /**
     * The kept texts in [soft], held weakly. In a function of its own, so
     * that no local variable of the test holds on to them.
     */
    private fun textsIn(soft: java.lang.ref.SoftReference<*>): java.lang.ref.WeakReference<Any> {
        val held = soft.get()!!
        val kept = held.javaClass.getDeclaredField("kept").apply { isAccessible = true }
        return java.lang.ref.WeakReference(kept.get(held))
    }

    @Test
    fun searchTextGivesWayBeforeTheMemoryRunsOut() {
        val meetings = (0 until 6).map { meeting("s$it", now - it * 1_000L, Random(6)) }
        val byId = meetings.associateBy { it.id }
        val cards = meetings.map { card(it, 1L) }
        var loads = 0
        val load = { card: Meeting -> loads++; byId[card.id] }
        val texts = SearchTexts(meetings.sumOf { SearchTexts.costOf(it, HomeSearch.index(it)) })
        val found = texts.search(cards, "budget", load) { false }!!
        assertEquals(6, loads)
        assertTrue(found.matched.isNotEmpty())
        // All that is kept hangs on one soft reference, which the runtime clears before memory runs out.
        val fields = SearchTexts::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        val soft = fields.single { it.type == java.lang.ref.SoftReference::class.java }.apply { isAccessible = true }
        assertEquals(setOf("budgetBytes", "lock"), (fields - soft).map { it.name }.toSet())
        // Cleared while a search reads: it finds what it found, and what it read since is kept.
        loads = 0
        var gone = false
        val clearing = { card: Meeting ->
            if (++loads == 3) {
                val kept = soft.get(texts) as java.lang.ref.SoftReference<*>
                val weak = textsIn(kept)
                kept.clear()
                for (attempt in 1..20) {
                    System.gc()
                    gone = weak.get() == null
                    if (gone) break
                    Thread.sleep(20)
                }
            }
            byId[card.id]
        }
        (soft.get(texts) as java.lang.ref.SoftReference<*>).clear()
        val again = texts.search(cards, "budget", clearing) { false }!!
        assertEquals(6, loads)
        assertEquals(found.matched, again.matched)
        assertEquals(found.moments, again.moments)
        // The search held on to nothing of it while the file was read, so
        // the runtime can take it back there. Not asked of the prefill: the
        // JVM keeps its local variable alive for longer than a phone does.
        assertTrue(gone)
        loads = 0
        assertEquals(2, texts.prefill(cards, load) { false })
        // The room of what went is free again: all six fit once more.
        texts.search(cards, "budget", load) { false }
        assertEquals(2, loads)
    }

    @Suppress("DEPRECATION") // Levels older releases still report.
    @Test
    fun searchTextIsDroppedOnlyWhenAndroidAsksForMemoryBack() {
        assertFalse(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(SearchTexts.dropsOnTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun twoLargeReadsNeverOverlap() {
        val dir = folder.newFolder("meetings")
        val file = File(dir, "a.json")
        file.writeText(Meeting(id = "a", title = "Plan A", createdAtMs = now).toJson().toString())
        // Another large read is under way.
        MeetingFiles.largeReads.acquireUninterruptibly()
        val done = java.util.concurrent.CountDownLatch(1)
        try {
            Thread {
                MeetingFiles.read(file, null, gateAbove = 0L)
                done.countDown()
            }.start()
            assertFalse(done.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))
            // A small file does not wait.
            assertEquals("Plan A", MeetingFiles.read(file, null, gateAbove = file.length()).title)
        } finally {
            MeetingFiles.largeReads.release()
        }
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS))
    }

    /** Whether [work] waits for the large read under way here to end; it is over when this returns. */
    private fun waitsForItsTurn(work: () -> Unit): Boolean {
        val turn = MeetingFiles.largeReads
        val done = java.util.concurrent.CountDownLatch(1)
        val failed = java.util.concurrent.atomic.AtomicReference<Throwable>()
        turn.acquireUninterruptibly()
        val waited = try {
            Thread {
                try {
                    work()
                } catch (t: Throwable) {
                    failed.set(t)
                } finally {
                    done.countDown()
                }
            }.start()
            while (done.count > 0 && !turn.hasQueuedThreads()) Thread.sleep(2)
            turn.hasQueuedThreads()
        } finally {
            turn.release()
        }
        assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS))
        failed.get()?.let { throw it }
        return waited
    }

    /** Three meeting files in [dir]: of a few letters, of very many, and of few letters but very many small values. */
    private fun shortLongAndDense(dir: File): List<File> {
        // A hundred and twenty-eighth of the memory the app may have.
        val most = Runtime.getRuntime().maxMemory() / 128
        assertEquals(most, MeetingFiles.LARGE_READ_BYTES)
        val short = File(dir, "short.json")
        short.writeText(Meeting(id = "short", title = "Plan A", createdAtMs = now).toJson().toString())
        val long = File(dir, "long.json")
        long.writeText(Meeting(id = "long", title = "Plan B", createdAtMs = now, notes = "n".repeat(most.toInt())).toJson().toString())
        val dense = File(dir, "dense.json")
        dense.writeText(
            "{\"id\":\"dense\",\"title\":\"Plan C\",\"createdAtMs\":$now,\"attachments\":[{}" + ",{}".repeat((most / 160).toInt()) + "]}"
        )
        assertTrue(dense.length() < most / 40)
        return listOf(short, long, dense)
    }

    @Test
    fun whatTakesMuchMemoryIsReadInTurn_howeverShortItsFile() {
        val (short, long, dense) = shortLongAndDense(folder.newFolder("meetings"))
        val title = java.util.concurrent.atomic.AtomicReference<String>()
        assertFalse(waitsForItsTurn { title.set(MeetingFiles.read(short, null).title) })
        assertEquals("Plan A", title.get())
        assertTrue(waitsForItsTurn { title.set(MeetingFiles.read(long, null).title) })
        assertEquals("Plan B", title.get())
        assertTrue(waitsForItsTurn { title.set(MeetingFiles.read(dense, null).title) })
        assertEquals("Plan C", title.get())
        // What is left out takes nothing.
        assertFalse(waitsForItsTurn { title.set(MeetingFiles.read(dense, MeetingStore.HEADER_FIELDS).title) })
        assertEquals("Plan C", title.get())
    }

    @Test
    fun everyReaderOfTheWholeLibraryTakesItsTurn() {
        val dir = folder.newFolder("meetings")
        val trash = Trash.Folder(folder.newFolder("trash"))
        val none = File(folder.root, "none")
        val files = shortLongAndDense(dir)
        val card = { file: File -> Meeting(id = file.nameWithoutExtension, title = "", createdAtMs = now) }
        for ((i, file) in files.withIndex()) {
            for (other in files) if (other != file) other.renameTo(File(folder.root, other.name))
            val readers = mapOf<String, () -> Unit>(
                "home list" to { assertEquals(1, cards().list(dir, null, unlimited).size) },
                "home search" to { assertNotNull(MeetingFiles.readListed(dir, card(file))) },
                "scans" to { MeetingFiles.forEach(MeetingFiles.list(dir), null) { m, _ -> assertEquals(file.nameWithoutExtension, m.id) } },
                "clean-up of files" to { assertNotNull(OrphanFiles.references(dir, none)) },
                "Recently deleted" to {
                    val entry = Trash.Entry(file.nameWithoutExtension, now)
                    file.copyTo(trash.fileOf(entry))
                    assertNotNull(trash.read(entry))
                }
            )
            for ((name, read) in readers) assertEquals("$name: ${file.name}", i > 0, waitsForItsTurn(read))
            for (other in files) if (other != file) File(folder.root, other.name).renameTo(other)
        }
    }

    @Test
    fun aLongMeetingsSearchTextIsMadeInTurn() {
        val most = MeetingFiles.LARGE_READ_BYTES.toInt()
        val texts = SearchTexts(unlimited)
        for ((length, waits) in listOf(1_000 to false, most + 1 to true)) {
            val long = Meeting(id = "m$length", title = "Plan", createdAtMs = now, notes = "n".repeat(length))
            assertEquals(waits, waitsForItsTurn { assertTrue(texts.offer(card(long, 1L), long)) })
        }
    }

    @Test
    fun aHomeListCopyCountsWhatItDoesNotHold() {
        val full = meeting("x", now, Random(1), lines = 9)
        val card = card(full, 1L)
        assertTrue(card.segments.isEmpty())
        assertEquals(full.segments.size, card.lineCount())
        assertEquals(full.segments.mapNotNull { it.speaker }.distinct().size, card.speakerCount())
        assertEquals(full.notes.isNotBlank(), card.hasNotes())
        assertEquals(full.summary.isNotBlank(), card.hasSummary())
        assertNotNull(card.listed)
        assertNull(full.listed)
    }

    @Test
    fun aReadWithoutTheTrashLockIsReadOnceMoreThenUnderTheLock() {
        val lock = Any()
        var changes = 0L
        var reads = 0
        val held = ArrayList<Boolean>()
        // Reads "r1", "r2", ..., noting whether the lock is held; moves
        // something while the first [overlapped] reads run.
        fun read(overlapped: Int): () -> String = {
            reads++
            held.add(Thread.holdsLock(lock))
            if (reads <= overlapped) changes++
            "r$reads"
        }
        // Nothing moved meanwhile: the first read is used.
        assertEquals("r1", MeetingTrash.readUnchanged(lock, { changes }, read(0)))
        assertEquals(listOf(false), held)
        // A move overlapped the first read only: read once more, without the lock.
        reads = 0
        held.clear()
        assertEquals("r2", MeetingTrash.readUnchanged(lock, { changes }, read(1)))
        assertEquals(listOf(false, false), held)
        // Overlapped twice: the third read holds the lock, as all of them used to.
        reads = 0
        held.clear()
        assertEquals("r3", MeetingTrash.readUnchanged(lock, { changes }, read(2)))
        assertEquals(listOf(false, false, true), held)
        // A meeting that cannot be read: null, and not read again.
        reads = 0
        assertNull(MeetingTrash.readUnchanged<String>(lock, { changes }) { reads++; null })
        assertEquals(1, reads)
    }

    @Test
    fun aNullReadThatAMoveOverlappedIsReadAgain() {
        val lock = Any()
        var changes = 0L
        var reads = 0
        // The first read gives null because a move landed while it ran (a
        // listed file moved away): that is no verdict, and it is read again.
        val value = MeetingTrash.readUnchanged(lock, { changes }) {
            reads++
            if (reads == 1) {
                changes++
                null
            } else {
                "r$reads"
            }
        }
        assertEquals("r2", value)
        assertEquals(2, reads)
    }

    @Test
    fun aMeetingMovedToRecentlyDeletedDuringTheReadIsReadAgain() {
        val meetings = folder.newFolder("meetings")
        val trash = folder.newFolder("trash")
        for (id in listOf("m1", "m2")) {
            AtomicJson.write(meetings, "$id.json", Meeting(id = id, title = id, createdAtMs = now).toJson().toString())
        }
        val lock = Any()
        var changes = 0L
        var moveAfterListing = true
        // The library is listed, then m2 is moved to Recently deleted before
        // it is read (a rename under the lock that counts, as moveToTrash).
        val listedThenMoved = object : File(meetings.path) {
            override fun listFiles(): Array<File>? {
                val listed = super.listFiles()
                if (moveAfterListing) {
                    moveAfterListing = false
                    synchronized(lock) {
                        assertTrue(File(meetings, "m2.json").renameTo(File(trash, Trash.fileName("m2", now)!!)))
                        changes++
                    }
                }
                return listed
            }
        }
        val refs = MeetingTrash.readUnchanged(lock, { changes }) { OrphanFiles.references(listedThenMoved, trash) }
        assertNotNull("an overlapped move was taken as an unreadable meeting", refs)
        assertEquals(setOf("m1", "m2"), refs!!.ids)
    }

    @Test
    fun aMeetingRestoredDuringTheReadIsReadAgain() {
        val meetings = folder.newFolder("meetings")
        val trash = folder.newFolder("trash")
        AtomicJson.write(meetings, "m1.json", Meeting(id = "m1", title = "m1", createdAtMs = now).toJson().toString())
        val trashName = Trash.fileName("m2", now)!!
        File(trash, trashName).writeText(Meeting(id = "m2", title = "m2", createdAtMs = now).toJson().toString())
        val lock = Any()
        var changes = 0L
        var restoreAfterListing = true
        // The library has been read; Recently deleted is listed, then m2 is
        // restored into the library before it is read (a counted rename).
        val listedThenRestored = object : File(trash.path) {
            override fun list(): Array<String>? {
                val listed = super.list()
                if (restoreAfterListing) {
                    restoreAfterListing = false
                    synchronized(lock) {
                        assertTrue(File(trash, trashName).renameTo(File(meetings, "m2.json")))
                        changes++
                    }
                }
                return listed
            }
        }
        val refs = MeetingTrash.readUnchanged(lock, { changes }) { OrphanFiles.references(meetings, listedThenRestored) }
        assertNotNull("an overlapped restore was taken as an unreadable meeting", refs)
        assertEquals(setOf("m1", "m2"), refs!!.ids)
    }
}
