package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.LibraryScan
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.StorageUsage
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.search.MeetingGroups
import com.meetily.mobile.summarize.WeeklyDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/**
 * Storage, the weekly digest and the pre-meeting brief read from the home
 * list's cards (LibraryCards.forEach) and say what they said when each read
 * every meeting file, and they read no file whose card is enough.
 */
class LibraryScanTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    /** Files longer than this have no card here; the largest meetings below are longer. */
    private val limit = 12_000L

    private val untitled = MeetingGroups.Untitled({ "Recording $it" })
    private val key = MeetingGroups.normalizeTitle("Weekly sync 1")

    private fun titleFor(rnd: Random, createdAtMs: Long): String = when (rnd.nextInt(8)) {
        0 -> ""
        1 -> "   "
        2 -> untitled.defaultTitle(createdAtMs)
        3 -> "Budget review"
        else -> "Weekly sync ${rnd.nextInt(3)}"
    }

    private fun meeting(id: String, rnd: Random): Meeting {
        // Few dates, so that most tie; some old, one to come.
        val createdAtMs = now - (rnd.nextInt(6) - 1) * 2 * day
        return Meeting(id = id, title = titleFor(rnd, createdAtMs), createdAtMs = createdAtMs).apply {
            if (rnd.nextInt(3) > 0) audioFile = "$id.m4a"
            if (rnd.nextInt(3) == 0) transcriptResumeMs = rnd.nextInt(3) * 60_000L
            if (rnd.nextInt(3) > 0) transcriptModel = "model-${rnd.nextInt(4)}"
            if (rnd.nextBoolean()) {
                summary = "- decided ${rnd.nextInt(100)}"
                summaryTemplate = listOf("general", "clinical").random(rnd)
                summaryModel = "local:x"
            }
            repeat(rnd.nextInt(4)) { actionItems.add(ActionItem("send $it", "Ana", rnd.nextBoolean())) }
            // Up to about four times the limit, and none at all for a recording not transcribed yet.
            val lines = listOf(0, 1, 5, 200).random(rnd)
            for (i in 0 until lines) {
                segments.add(
                    TranscriptSegment(
                        timestampMs = createdAtMs + i * 1000L, text = "line $i with a \"quote\" and { a brace",
                        audioMs = i * 1000L, words = listOf(WordStamp(i * 1000L, "line"))
                    )
                )
            }
        }
    }

    /** A mixed library of [count] meetings in [dir], with files that cannot be read, or only in part. */
    private fun library(dir: File, count: Int, rnd: Random) {
        for (i in 0 until count) {
            val written = meeting("m$i", rnd)
            val text = written.toJson().toString()
            assertTrue(AtomicJson.write(dir, "m$i.json", text))
            when (rnd.nextInt(12)) {
                // Cut off, as by a full disk.
                0 -> File(dir, "cut$i.json").writeText(text.substring(0, rnd.nextInt(text.length)))
                // Whole reads refuse it, a read without its transcript or items does not.
                1 -> File(dir, "part$i.json").writeText(
                    written.copy(id = "part$i").toJson().toString()
                        .replaceFirst("\"segments\":[", "\"segments\":[7,").replaceFirst("[7,]", "[7]")
                )
                2 -> File(dir, "items$i.json").writeText(
                    written.copy(id = "items$i").toJson().toString()
                        .replaceFirst("\"actionItems\":[", "\"actionItems\":[7,").replaceFirst("[7,]", "[7]")
                )
                // Nested deeper than any read goes.
                3 -> File(dir, "deep$i.json").writeText("{\"id\":\"deep$i\",\"x\":" + "[".repeat(500) + "]".repeat(500) + "}")
                // A second file with the same id and other content, which no reader gives out.
                4 -> File(dir, "copy$i.json").writeText(meeting("m$i", rnd).toJson().toString())
                // Without title and date, a resume point before the start.
                5 -> File(dir, "bare$i.json")
                    .writeText("{\"id\":\"bare$i\",\"audioFile\":\"b$i.m4a\",\"transcriptResumeMs\":-5,\"transcriptModel\":\"m\"}")
            }
        }
        File(dir, "empty.json").writeText("")
        File(dir, "notes.txt").writeText("not a meeting")
    }

    private fun cardScan(cards: LibraryCards, dir: File, cache: LibraryCards.CacheFile? = null): LibraryScan =
        { fields, needsFile, visit -> cards.forEach(dir, cache, limit, fields + "id", needsFile, visit) }

    private fun load(dir: File, id: String): Meeting? =
        File(dir, "$id.json").takeIf { it.isFile }?.let { LightJson.orNull { MeetingFiles.read(it, null) } }

    /** What the readers said when each of them read every file: MeetingStore.listPartial and forEachPartial. */
    private class Before(private val dir: File) {
        fun list(fields: Set<String>): List<Meeting> {
            val out = ArrayList<Meeting>()
            MeetingFiles.forEach(MeetingFiles.list(dir), fields + "id") { m, _ -> out.add(m) }
            return out.sortedByDescending { it.createdAtMs }
        }
    }

    private val sizeOf: (String) -> Long = { name -> if (name.endsWith(".m4a")) 1_000L + name.hashCode() % 7 else 0L }

    private fun rowsBefore(dir: File): List<StorageUsage.MeetingAudio> =
        Before(dir).list(MeetingStore.HEADER_FIELDS + setOf("audioFile", "segments", "transcriptResumeMs"))
            .filter { it.audioFile != null }
            .map { m ->
                StorageUsage.MeetingAudio(
                    m.id, m.title, sizeOf(m.audioFile!!), m.segments.isNotEmpty(), m.transcriptResumeMs,
                    sizeOf(com.meetily.mobile.data.ClearVoice.copyNameFor(m.audioFile!!))
                )
            }

    /** All three readers over [scan] against a pass over every file of [dir]. */
    private fun assertAsBefore(dir: File, scan: LibraryScan) {
        val before = Before(dir)
        assertEquals(rowsBefore(dir), StorageScan.audioRows(scan, sizeOf))

        val unfinished = before.list(setOf("transcriptModel", "transcriptResumeMs", "audioFile"))
        for (hasAudio in listOf<(Meeting) -> Boolean>({ true }, { it.audioFile != null }, { it.id.hashCode() % 2 == 0 })) {
            assertEquals(
                StorageUsage.modelsToContinue(unfinished, hasAudio),
                StorageUsage.modelsToContinue(StorageScan.unfinished(scan), hasAudio)
            )
        }

        val dated = WeeklyDigest.dated(scan)
        val datedBefore = before.list(setOf("createdAtMs"))
        assertEquals(datedBefore.map { it.id to it.createdAtMs }, dated.map { it.id to it.createdAtMs })
        assertEquals(
            WeeklyDigest.loadWeek(datedBefore, now) { load(dir, it) }, WeeklyDigest.loadWeek(dated, now) { load(dir, it) }
        )

        // Whole display copies compared: titles, dates, items and what decides the notices.
        assertEquals(
            before.list(MeetingStore.ACTION_FIELDS + MeetingStore.NOTICE_FIELDS).filter {
                MeetingGroups.normalizeTitle(it.title) == key && !untitled.isUntitled(it.title, it.createdAtMs)
            },
            PreMeetingBriefActivity.seriesIn(key, untitled, scan)
        )
    }

    @Test
    fun theReadersSayWhatTheySaidReadingEveryFile() {
        for (seed in 1..40) {
            val rnd = Random(seed)
            val dir = folder.newFolder()
            library(dir, rnd.nextInt(5, 40), rnd)
            val cache = LibraryCards.CacheFile(File(folder.root, "cards-$seed"), 1L)
            // Read well after the files' times, so the cache file keeps every card.
            val cards = LibraryCards({ false }, { 0L }, { System.currentTimeMillis() + 60_000L })
            assertAsBefore(dir, cardScan(cards, dir, cache))
            // From the cards kept, then from the cache file as another process would.
            assertAsBefore(dir, cardScan(cards, dir, cache))
            assertAsBefore(dir, cardScan(LibraryCards({ false }, { 0L }), dir, cache))
            // Meetings changed, deleted and added since.
            for (file in MeetingFiles.list(dir)) {
                when (rnd.nextInt(4)) {
                    0 -> file.delete()
                    1 -> AtomicJson.write(dir, file.name, meeting(file.name.removeSuffix(".json"), rnd).toJson().toString())
                }
            }
            AtomicJson.write(dir, "added.json", meeting("added", rnd).toJson().toString())
            assertAsBefore(dir, cardScan(cards, dir, cache))
        }
    }

    /** Replaces the content of [file] by nothing a reader can parse, its length and time as they were. */
    private fun damageUnseen(file: File) {
        val time = file.lastModified()
        file.writeText("x".repeat(file.length().toInt()))
        assertTrue(file.setLastModified(time))
    }

    @Test
    fun onlyTheFilesACardIsNotEnoughForAreRead() {
        val dir = folder.newFolder("meetings")
        val rnd = Random(7)
        for (i in 0 until 30) {
            val text = meeting("m$i", rnd).apply { while (segments.size > 5) segments.removeAt(5) }.toJson().toString()
            assertTrue(text.length < limit && AtomicJson.write(dir, "m$i.json", text))
        }
        val cards = LibraryCards({ false }, { 0L })
        val scan = cardScan(cards, dir)
        assertEquals(30, cards.list(dir, null, limit).size)
        val rows = rowsBefore(dir)
        val dated = Before(dir).list(setOf("createdAtMs")).map { it.id }
        val unfinished = Before(dir).list(setOf("transcriptResumeMs")).filter { it.transcriptResumeMs != null }.map { it.id }
        val series = PreMeetingBriefActivity.seriesIn(key, untitled, scan)
        val models = StorageScan.unfinished(scan).map { it.id to it.transcriptModel }
        assertTrue(rows.size in 5..25 && unfinished.size in 3..20 && series.size in 3..20)
        assertEquals(unfinished.toSet(), models.map { it.first }.toSet())

        // Any read of another file than those needed now loses its meeting.
        for (file in MeetingFiles.list(dir)) {
            if (file.name.removeSuffix(".json") !in unfinished) damageUnseen(file)
        }
        assertEquals(models, StorageScan.unfinished(scan).map { it.id to it.transcriptModel })
        for (file in MeetingFiles.list(dir)) damageUnseen(file)
        assertEquals(rows, StorageScan.audioRows(scan, sizeOf))
        assertEquals(dated, WeeklyDigest.dated(scan).map { it.id })
        // The models come from the files: a card never stands in for one that cannot be read.
        assertTrue(StorageScan.unfinished(scan).isEmpty())
        assertTrue(PreMeetingBriefActivity.seriesIn(key, untitled, scan).isEmpty())
        // The brief reads its series and nothing else.
        val read = ArrayList<String>()
        PreMeetingBriefActivity.seriesIn(key, untitled) { fields, needsFile, visit ->
            scan(fields, { card -> needsFile(card).also { if (it) read.add(card.id) } }, visit)
        }
        assertEquals(series.map { it.id }.toSet(), read.toSet())
    }

    @Test
    fun aFileTooLongForTheListIsStillReadForStorageDigestAndBrief() {
        val dir = folder.newFolder("meetings")
        val long = Meeting(id = "long", title = "Weekly sync 1", createdAtMs = now - day).apply {
            audioFile = "long.m4a"
            transcriptModel = "large"
            transcriptResumeMs = 60_000L
            actionItems.add(ActionItem("send the caption file"))
            segments.add(TranscriptSegment(timestampMs = createdAtMs, text = "x".repeat(limit.toInt())))
        }
        AtomicJson.write(dir, "long.json", long.toJson().toString())
        val cards = LibraryCards({ false }, { 0L })
        assertTrue(cards.list(dir, null, limit).isEmpty())
        assertEquals(1, cards.lastTooLarge)
        val scan = cardScan(cards, dir)
        val row = StorageScan.audioRows(scan, sizeOf).single()
        assertEquals("long", row.id)
        assertTrue(row.hasTranscript)
        assertEquals(60_000L, row.unfinishedAtMs)
        assertEquals("large", StorageScan.unfinished(scan).single().transcriptModel)
        assertEquals(listOf("long"), WeeklyDigest.dated(scan).map { it.id })
        assertEquals(
            "send the caption file", PreMeetingBriefActivity.seriesIn(key, untitled, scan).single().actionItems.single().task
        )
        // The home list's own numbers are its last list's, not these readers'.
        AtomicJson.write(dir, "short.json", Meeting(id = "short", title = "Short", createdAtMs = now).toJson().toString())
        StorageScan.audioRows(scan, sizeOf)
        assertEquals(0, cards.lastRead)
    }

    @Test
    fun anItemTickedAMomentAgoIsReadFromTheFile() {
        val dir = folder.newFolder("meetings")
        val m = Meeting(id = "a", title = "Weekly sync 1", createdAtMs = now).apply { actionItems.add(ActionItem("send it")) }
        AtomicJson.write(dir, "a.json", m.toJson().toString())
        val scan = cardScan(LibraryCards({ false }, { 0L }), dir)
        assertEquals(false, PreMeetingBriefActivity.seriesIn(key, untitled, scan).single().actionItems.single().done)
        m.actionItems[0] = m.actionItems[0].copy(done = true)
        AtomicJson.write(dir, "a.json", m.toJson().toString())
        assertEquals(true, PreMeetingBriefActivity.seriesIn(key, untitled, scan).single().actionItems.single().done)
    }

    /** The screens need a Context, which no unit test has: that they pass the cards is read from their source. */
    @Test
    fun theScreensReadTheCards() {
        fun source(name: String): String {
            val path = "src/main/java/com/meetily/mobile/$name"
            return listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }?.readText()
                ?: run { fail("$path not found"); "" }
        }
        val storage = source("StorageScan.kt")
        assertTrue("audioRows(MeetingStore(context)::forEachCard)" in storage)
        assertTrue("unfinished(MeetingStore(context)::forEachCard)" in storage)
        assertTrue("WeeklyDigest.dated(store::forEachCard)" in source("DigestActivity.kt"))
        val brief = source("PreMeetingBriefActivity.kt")
        assertTrue("seriesIn(key, untitled, store::forEachCard)" in brief)
        // What goes into a generated brief is still read whole and fresh.
        assertTrue("loadSeries(app, store, query).take(4).mapNotNull { store.loadLight(it.id) }" in brief)
        for (name in listOf("StorageScan.kt", "DigestActivity.kt", "PreMeetingBriefActivity.kt")) {
            assertTrue(name, ".listPartial(" !in source(name) && ".forEachPartial(" !in source(name))
        }
        val store = source("data/MeetingStore.kt").substringAfter("internal fun forEachCard(").substringBefore("\n\n")
        assertTrue(store, "LibraryCards.shared.forEach(dir, cardsCache, maxListedBytes(), fields + \"id\", needsFile, visit)" in store)
    }
}
