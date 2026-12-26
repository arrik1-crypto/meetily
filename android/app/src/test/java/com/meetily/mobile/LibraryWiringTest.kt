package com.meetily.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The library's rules are tested on directories in LibraryReadTest; this
 * checks the places that need a Context or a screen to call them, which no
 * unit test can run.
 */
class LibraryWiringTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun moduleFile(path: String): File {
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun source(name: String): String =
        moduleFile("src/main/java/com/meetily/mobile/$name").readText()

    /** The body of the function that starts with [header], indented by [indent]. */
    private fun body(source: String, header: String, indent: String = "    "): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n$indent}\n")
    }

    @Test
    fun theStoresDeletesDropTheCardAfterTheFile() {
        val store = source("data/MeetingStore.kt")
        for (header in listOf("fun delete(id: String)", "fun deleteReturning(id: String, fields: Set<String>)")) {
            val delete = body(store, header)
            val removed = delete.indexOf("file.delete()")
            val forgot = delete.indexOf("forgetCard(file)")
            assertTrue(delete, removed >= 0)
            assertTrue(delete, forgot > removed)
            // After the write lock, not inside it.
            assertTrue(delete, forgot > delete.lastIndexOf("\n        }\n"))
        }
        val forget = body(store, "private fun forgetCard(file: File)")
        assertTrue(forget, "LibraryCards.shared.forget(file.name, cardsCache)" in forget)
    }

    @Test
    fun theStoreGivesOutOnlyTheMeetingAFileIsNamedFor() {
        // What reads a file itself, not through MeetingFiles, which checks (LibraryReadTest).
        val readers = source("data/MeetingStore.kt").substringBefore("\n    companion object {\n")
        val parsed = Regex("(Meeting\\.fromJson|fromFields|fromHeader)\\(")
        val lines = readers.lines().filter { parsed.containsMatchIn(it) }
        // list, load, loadFields, loadHeader, deleteReturning, and loadStaged's header and whole.
        assertTrue(lines.toString(), lines.size >= 7)
        for (line in lines) assertTrue(line, "MeetingFiles.own(file, " in line)
    }

    @Test
    fun theHomeScreenMakesViewsOnlyOfTheTagsAndSeriesOffered() {
        val chips = body(source("MainActivity.kt"), "private fun rebuildFilterChips()")
        assertTrue(chips.trimStart(' ', '{', '\n').startsWith("val tags = try {\n            FilterChips.tags(allMeetings, selectedTag)\n"))
        assertTrue("val series = FilterChips.series(librarySeries, selectedSeriesKey)" in chips)
        val loops = Regex("for \\(.*\\) \\{").findAll(chips).map { it.value }.toList()
        assertEquals(listOf("for (tag in tags) {", "for (s in series) {"), loops)
        assertTrue("parts.add(FilterChips.tagLine(meeting.tags))" in source("MeetingAdapter.kt"))
    }

    @Test
    fun theAppStartDropsWhatCutOffSavesLeft() {
        val pass = body(source("OrphanSweep.kt"), "private fun pass(app: Context, nowMs: Long)")
        // At every pass, not only when one that deletes files is due.
        val every = pass.substringBefore("val due = ")
        for (store in listOf("MeetingStore(app).dropTempLeftovers()", "TranscriptDraft.dropTempLeftovers(app)", "SpeakerSuggestions.dropTempLeftovers(app)")) {
            assertTrue(store, "runCatching { $store }" in every)
        }
    }

    @Test
    fun whatIsStagedIsWrittenAndDeletedAsTestedOnFolders() {
        // StagedResultsTest runs these on folders.
        val draft = source("data/TranscriptDraft.kt")
        assertTrue("            write(dir(context), meetingId, obj.toString(), ready = complete && segments.isNotEmpty())\n" in draft)
        val names = source("data/SpeakerSuggestions.kt")
        assertTrue("            write(dir(context), meetingId, obj.toString())\n" in names)
        for (store in listOf(draft, names)) {
            assertTrue("            delete(dir(context), meetingId)\n" in store)
            assertTrue("fun dropTempLeftovers(context: Context): Int = MeetingStore.dropTempLeftovers(dir(context))" in store)
            // No other way to write a file.
            assertFalse("writeSynced" in store)
            assertFalse("renameTo" in store)
        }
        val byId = body(source("data/MeetingAssets.kt"), "fun deleteById(context: Context, meetingId: String)")
        assertTrue("        TranscriptDraft.delete(context, meetingId)\n" in byId)
        assertTrue("        SpeakerSuggestions.delete(context, meetingId)\n" in byId)
    }

    @Test
    fun recentlyDeletedPutsBackOnlyTheMeetingAFileIsNamedFor() {
        val restore = body(source("data/MeetingTrash.kt"), "fun restore(entry: Trash.Entry): Restore")
        val read = restore.indexOf("val stated = folder.read(entry, emptySet())?.id")
        val refused = restore.indexOf("if (stated != null && stated != entry.id) return Restore.FAILED")
        val moved = restore.indexOf("store.moveIn(file, entry.id)")
        assertTrue(restore, read >= 0 && refused > read && moved > refused)
    }

    @Test
    fun aSearchOnAnyHomeScreenStopsEveryPrefill() {
        // The prefill's stop turn is the process's, like the search thread,
        // not one home screen's: a search on a second home screen must stop
        // the prefill the first one started.
        val main = source("MainActivity.kt")
        val companion = "\n    companion object {\n"
        assertTrue(companion in main)
        assertTrue("private var searchTextsTurn = 0" in main.substringAfter(companion))
        assertFalse("private var searchTextsTurn" in main.substringBefore(companion))
        val prefill = body(main, "private fun prefillSearchTexts()")
        assertTrue(prefill, "turn != searchTextsTurn || isDestroyed" in prefill)
    }

    @Test
    fun thePrefillLeavesLargeFilesToTheSearches() {
        val main = source("MainActivity.kt")
        val prefill = body(main, "private fun prefillSearchTexts()")
        assertTrue(prefill, "store.loadListed(it, com.meetily.mobile.data.MeetingFiles.LARGE_READ_BYTES)" in prefill)
        // The searches read every file.
        val search = body(main, "private fun applyFilter()")
        assertTrue(search, "SearchTexts.shared.search(candidates, query, { store.loadListed(it) })" in search)
        // And the limit reaches the read that refuses a longer file.
        val store = source("data/MeetingStore.kt")
        val load = store.substringAfter("fun loadListed(card: Meeting, maxBytes: Long", "")
            .substringBefore("\n\n")
        assertTrue(load, "MeetingFiles.readListed(dir, card, maxBytes)" in load)
    }
}
