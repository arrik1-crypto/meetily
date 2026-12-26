package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.Chapter
import com.meetily.mobile.data.FollowsEvent
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.data.SavedSummary
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.search.HomeSearch
import com.meetily.mobile.search.SearchTexts
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier
import java.util.IdentityHashMap

/**
 * The text kept for the home list's search stays within what the app sets
 * aside for it, whatever the meetings are made of: a restored backup brings
 * what its files say.
 */
class LibraryMemoryTest {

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
}
