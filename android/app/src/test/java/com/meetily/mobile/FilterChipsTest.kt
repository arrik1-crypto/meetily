package com.meetily.mobile

import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.search.FilterChips
import com.meetily.mobile.search.MeetingGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The home screen's filter chips and tag lines: what they always were for
 * an ordinary library, and never more than can be shown.
 */
class FilterChipsTest {

    private fun meeting(id: Int, vararg tags: String): Meeting =
        Meeting(id = "m$id", title = "t", createdAtMs = 1_800_000_000_000L - id).apply { this.tags.addAll(tags) }

    /** The chips from before there was a limit: every tag. */
    private fun everyTag(meetings: List<Meeting>): List<String> =
        meetings.flatMap { it.tags }
            .groupBy { it.lowercase() }
            .map { (_, variants) -> variants.first() }
            .sortedBy { it.lowercase() }

    /** How many meetings have each tag, by its lowercased name. */
    private fun meetingsByTag(meetings: List<Meeting>): Map<String, Int> =
        meetings.flatMap { m -> m.tags.map { it.lowercase() }.distinct() }.groupingBy { it }.eachCount()

    @Test
    fun anOrdinaryLibraryKeepsEveryChipInItsOrder() {
        val rnd = Random(4)
        val names = listOf(
            "Budget", "budget", "HIRING", "hiring", "client-1", "client 2", "Ärzte", "ärzte", "Straße", "STRASSE",
            "İstanbul", "istanbul", "ıstanbul", "Ω", "ω", "日本", "\uD83D\uDE00", "#5", "a", "B", "c", "Z"
        )
        repeat(300) {
            val meetings = (0 until rnd.nextInt(40)).map { id ->
                meeting(id, *Array(rnd.nextInt(6)) { names.random(rnd) })
            }
            assertEquals(everyTag(meetings), FilterChips.tags(meetings, null))
            assertEquals(everyTag(meetings), FilterChips.tags(meetings, names.random(rnd)))
        }
        // As many as there is room for.
        val full = listOf(meeting(0, *Array(FilterChips.MAX_TAG_CHIPS) { "Tag ${100 - it}" }))
        assertEquals(everyTag(full), FilterChips.tags(full, null))
        assertEquals(FilterChips.MAX_TAG_CHIPS, FilterChips.tags(full, "gone").size)
        assertTrue(FilterChips.tags(emptyList(), "gone").isEmpty())
    }

    @Test
    fun withManyTagsThoseOnMostMeetingsAreOffered() {
        val rnd = Random(9)
        repeat(50) {
            val meetings = (0 until 80).map { id ->
                // Some twice on one meeting, in another spelling: still one meeting.
                val tags = List(rnd.nextInt(12)) { "tag ${(rnd.nextDouble() * rnd.nextDouble() * 200).toInt()}" }
                meeting(id, *(tags + tags.filter { rnd.nextInt(3) == 0 }.map { it.uppercase() }).shuffled(rnd).toTypedArray())
            }
            val counts = meetingsByTag(meetings)
            assertTrue(counts.size > FilterChips.MAX_TAG_CHIPS)
            val expected = counts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(FilterChips.MAX_TAG_CHIPS).map { it.key }.toSet()
            // In the usual order, each written as on the first meeting that has it.
            assertEquals(everyTag(meetings).filter { it.lowercase() in expected }, FilterChips.tags(meetings, null))
        }
    }

    @Test
    fun amongTagsOnAsManyMeetingsTheFirstByNameAreOffered() {
        val names = (0 until 80).map { "Tag ${100 + it}" }
        val meetings = names.shuffled(Random(1)).mapIndexed { id, name -> meeting(id, name) }
        assertEquals(names.take(FilterChips.MAX_TAG_CHIPS), FilterChips.tags(meetings, null))
    }

    @Test
    fun theSelectedTagKeepsItsChip() {
        val names = (0 until 80).map { "Tag ${100 + it}" }
        val meetings = names.mapIndexed { id, name -> meeting(id, name) }
        val first = names.take(FilterChips.MAX_TAG_CHIPS)
        // One that would not be offered, in its place in the order, and one more than the limit.
        val rare = meetings + meeting(80, "aaa") + names.mapIndexed { id, name -> meeting(100 + id, name) }
        assertEquals(first, FilterChips.tags(rare, null))
        assertEquals(listOf("aaa") + first, FilterChips.tags(rare, "aaa"))
        assertEquals(first + "Tag 179", FilterChips.tags(meetings, "tAG 179"))
        // One that is there already, or that no meeting has any more.
        assertEquals(first, FilterChips.tags(meetings, "tag 100"))
        assertEquals(first, FilterChips.tags(meetings, "Tag 999"))
    }

    @Test
    fun theFirstSeriesAndTheSelectedOneAreOffered() {
        val all = (0 until 70).map { MeetingGroups.Series("key $it", "Series $it", emptyList()) }
        val some = all.take(FilterChips.MAX_SERIES_CHIPS)
        assertEquals(some, FilterChips.series(some, null))
        assertEquals(some, FilterChips.series(some, "key 3"))
        assertEquals(some, FilterChips.series(all, null))
        assertEquals(some, FilterChips.series(all, "key 3"))
        assertEquals(some + all[62], FilterChips.series(all, "key 62"))
        assertEquals(some, FilterChips.series(all, "gone"))
        assertTrue(FilterChips.series(emptyList(), "gone").isEmpty())
    }

    @Test
    fun aRowNamesTheTagsThatFitOnItsLine() {
        assertEquals("#budget #Hiring plan", FilterChips.tagLine(listOf("budget", "Hiring plan")))
        // Exactly full.
        val fits = listOf("a".repeat(100), "b".repeat(100), "c".repeat(95))
        val line = fits.joinToString(" ") { "#$it" }
        assertEquals(FilterChips.MAX_TAG_LINE_CHARS, line.length)
        assertEquals(line, FilterChips.tagLine(fits))
        assertEquals("$line …", FilterChips.tagLine(fits + "d"))
        assertEquals("$line …", FilterChips.tagLine(fits + List(100_000) { "d" }))
    }

    /**
     * As many tags as three thousand cards hold, all different: takes well
     * under a second, and minutes if each were compared with the others.
     */
    @Test(timeout = 30_000)
    fun hundredsOfThousandsOfTagsAreCountedOnceEach() {
        val meetings = (0 until 3_000).map { id ->
            meeting(id, *Array(LibraryCards.MAX_TAGS) { "TAG ${(id * LibraryCards.MAX_TAGS + it).toString().padStart(80, '0')}" })
        }
        val last = meetings.last().tags.last()
        val offered = FilterChips.tags(meetings, last)
        assertEquals(meetings.first().tags.take(FilterChips.MAX_TAG_CHIPS) + last, offered)
    }
}
