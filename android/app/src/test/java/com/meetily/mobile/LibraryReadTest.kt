package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.search.LibrarySearch
import com.meetily.mobile.summarize.WeeklyDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/**
 * The library read one meeting at a time: the same meetings, order and
 * texts as the listings that held the whole library.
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

    /** What MeetingStore.listLight returned: every file read, then a stable sort on the date. */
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
        assertEquals(
            WeeklyDigest.buildLocal(week, "Unassigned", format),
            WeeklyDigest.buildLocal(reduced.map { it.meeting }, "Unassigned", format, words = reduced.sumOf { it.words })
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
}
