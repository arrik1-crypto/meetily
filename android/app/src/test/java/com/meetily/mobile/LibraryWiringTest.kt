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

    /**
     * A removal that an earlier process did not finish deletes a recording
     * unless something names it by now: a meeting, one in Recently deleted,
     * or work under way, such as a passage being cut out of it.
     */
    @Test
    fun aRemovalFinishedLaterSparesWhatWorkUnderWayNames() {
        val sweep = source("OrphanSweep.kt")
        val settle = body(sweep, "private fun settleRemovals(app: Context, prefs: SharedPreferences, due: Boolean)")
        assertTrue(settle, "AudioRemoval.settlePending(app) { named(app) }" in settle)
        val named = body(sweep, "private fun named(app: Context): Trash.Held?").lines().map { it.trim() }
        assertEquals(
            listOf(
                "{",
                "val claims = claims(app, JobQueue.raw(app)) ?: return null",
                "val refs = MeetingTrash(app).references() ?: return null",
                "return Trash.Held(refs.held.audio + claims.names, refs.held.photos, refs.held.attachments)"
            ),
            named
        )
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
        val refused = restore.indexOf("if (statesAnother(folder, entry)) return Restore.FAILED")
        val moved = restore.indexOf("store.moveIn(file, entry.id)")
        assertTrue(restore, refused >= 0 && moved > refused)
    }

    @Test
    fun whatRunsBesideTheHomeListReadsOneMeetingAtATime() {
        // The reminder pass, the nudge, and the first start after an update.
        val reminders = source("reminders/Reminders.kt")
        val receiver = source("reminders/ReminderReceiver.kt")
        for (all in listOf(".list()", ".listLight(", ".listPartial(", ".listCards(")) {
            assertFalse(all, all in reminders || all in receiver)
        }
        val pass = body(reminders, "private fun rearmItems(context: Context, sweep: Boolean)")
        assertTrue(
            pass,
            "            MeetingStore(context).forEachPartial(MeetingStore.ACTION_FIELDS) { meeting, index ->\n" +
                "                upcoming.add(meeting, index)\n" in pass
        )
        assertTrue(pass, "upcoming.items(), record.armed, settlingCodes(now), now, MAX_ARMED, sweep, upcoming.more\n" in pass)
        val keys = body(receiver, "private fun librarySeriesKeys(")
        assertTrue(keys, "MeetingStore(context).forEachPartial(MeetingStore.HEADER_FIELDS, visit)" in keys)
        // Asked once, for every event starting now.
        assertTrue("val seriesKeys by lazy { librarySeriesKeys(context, candidates.map { it.title }) }\n" in receiver)
        val trashed = body(source("data/MeetingTrash.kt"), "fun remindedTasks(): Sequence<Pair<String, List<String>>>")
        assertTrue(trashed, "folder.all().asSequence().map { entry ->" in trashed)
    }

    @Test
    fun aReminderPassThatEndsEarlyIsRunAgain() {
        // Whatever ended it, running out of memory too: nothing thrown there may end the process at every start.
        val reminders = source("reminders/Reminders.kt")
        val all = body(reminders, "    fun rescheduleAll(context: Context)")
        val failed = all.substringAfter("            rearmItems(context, sweep = true)\n        } catch (_: Throwable) {\n", "")
        assertTrue(all, ".putBoolean(KEY_STALE, true)\n" in failed.substringBefore("        } finally {\n"))
        val topUp = body(reminders, "    fun topUp(context: Context)")
        assertTrue(topUp, "rearmItems(context, sweep = false)\n        } catch (_: Throwable) {\n" in topUp)
    }

    @Test
    fun aReminderPassPostsNoMoreLateOnesThanItArms() {
        val pass = body(source("reminders/Reminders.kt"), "private fun rearmItems(context: Context, sweep: Boolean)")
        val counted = pass.indexOf("if (++late > MAX_ARMED) break")
        assertTrue(pass, counted >= 0 && pass.indexOf("postActionItem(") > counted)
        // The rest is due at the next pass.
        assertTrue(pass, "stale = plan.unsettled || done.failed || late > MAX_ARMED\n" in pass)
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
        assertTrue(prefill, "store.loadListed(it, SearchTexts.PREFILL_FILE_BYTES)" in prefill)
        assertEquals(Runtime.getRuntime().maxMemory() / 32, com.meetily.mobile.search.SearchTexts.PREFILL_FILE_BYTES)
        // The searches read every file.
        val search = body(main, "private fun applyFilter()")
        assertTrue(search, "SearchTexts.shared.search(candidates, query, { store.loadListed(it) })" in search)
        // And the limit reaches the read that refuses a longer file.
        val store = source("data/MeetingStore.kt")
        val load = store.substringAfter("fun loadListed(card: Meeting, maxBytes: Long", "")
            .substringBefore("\n\n")
        assertTrue(load, "MeetingFiles.readListed(dir, card, maxBytes)" in load)
    }

    @Test
    fun aMeetingFilesTextIsReadInOnePlace() {
        val readers = listOf("MeetingFiles", "MeetingStore", "Trash", "OrphanFiles", "BackupManager").map { source("data/$it.kt") }
        assertEquals(
            // Neither is a meeting file: the recording marker, and a passage removal's.
            listOf("activeMarker.readText()", "PassageSwap.markerNames(file.readText()"),
            readers.flatMap { Regex("[\\w.(]+\\.readText\\(\\)").findAll(it).map { found -> found.value }.toList() }
        )
    }

    /** What stands in the parentheses of [text] that open at [open], on one line. */
    private fun arguments(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == '(') depth++
            if (text[i] == ')' && --depth == 0) {
                return text.substring(open + 1, i).trim().replace(Regex("\\s+"), " ")
            }
        }
        return ""
    }

    /**
     * What a screen keeps for its next self, and what it hands to another
     * screen, a service or another app, passes through Android, which ends
     * an app that hands it much more than a megabyte. A restored meeting's
     * title can be longer than that, so it goes in the length a list shows.
     */
    @Test
    fun aMeetingsTitleIsHandedToAndroidInTheLengthAListShows() {
        val root = moduleFile("src/main/java/com/meetily/mobile")
        val handing = Regex("""\b(?:putExtra|putString|putCharSequence|newRawUri|newPlainText)\(""")
        val titles = root.walkTopDown().filter { it.extension == "kt" }.sortedBy { it.path }.flatMap { file ->
            val text = file.readText()
            handing.findAll(text).map { "${file.name}: ${arguments(text, it.range.last)}" }
                .filter { Regex("[tT]itle").containsMatchIn(it) }.toList()
        }.toList()
        val (short, asItIs) = titles.partition { "LibraryCards.shortTitle(" in it }
        assertEquals(
            listOf(
                "AskLibraryActivity.kt: MeetingDetailActivity.EXTRA_TITLE, LibraryCards.shortTitle(hit.meeting.title)",
                "ContinueTranscription.kt: ImportService.EXTRA_NAME, LibraryCards.shortTitle(m.title)",
                "JobGate.kt: ImportService.EXTRA_NAME, LibraryCards.shortTitle(meeting.title)",
                "MeetingDetailActivity.kt: STATE_TITLE, " +
                    "LibraryCards.shortTitle(meeting?.title ?: titleView.text.toString())",
                "MeetingDetailActivity.kt: Intent.EXTRA_SUBJECT, " +
                    "getString(R.string.actions_share_subject, LibraryCards.shortTitle(m.title))",
                "MeetingDetailActivity.kt: Intent.EXTRA_SUBJECT, LibraryCards.shortTitle(m.title)",
                "MeetingDetailActivity.kt: LibraryCards.shortTitle(m.title), uri",
                "MeetingDetailActivity.kt: ImportService.EXTRA_NAME, LibraryCards.shortTitle(m.title)"
            ),
            short
        )
        // The rest are short already. Two are texts of the app, the home
        // list's cards carry the title a list shows, the brief is given the
        // part that tells a series, the playback controls name no meeting,
        // and a calendar event's title, which a recording can begin with, is
        // cut when it is read (CalendarHelper.cleanTitle).
        assertEquals(
            listOf(
                "DigestActivity.kt: Intent.EXTRA_SUBJECT, getString(R.string.digest_title)",
                "FollowUpsActivity.kt: Intent.EXTRA_SUBJECT, getString(R.string.followups_title)",
                "MainActivity.kt: MeetingDetailActivity.EXTRA_TITLE, meeting.title",
                "MainActivity.kt: MeetingDetailActivity.EXTRA_TITLE, meeting.title",
                "MeetingDetailActivity.kt: PreMeetingBriefActivity.EXTRA_QUERY, " +
                    "com.meetily.mobile.search.MeetingGroups.keyedPart(it.title)",
                "PlaybackService.kt: MediaMetadata.METADATA_KEY_TITLE, text.title",
                "PlaybackService.kt: MediaMetadata.METADATA_KEY_DISPLAY_TITLE, text.title",
                "PlaybackService.kt: MediaMetadata.METADATA_KEY_ARTIST, text.subtitle",
                "RecordingService.kt: EXTRA_INITIAL_TITLE, initialTitle",
                "ReminderReceiver.kt: RecordingActivity.EXTRA_NUDGE_TITLE, event.title",
                "ReminderReceiver.kt: com.meetily.mobile.PreMeetingBriefActivity.EXTRA_QUERY, event.title"
            ),
            asItIs
        )
    }
}
