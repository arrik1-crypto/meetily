package com.meetily.mobile

import com.meetily.mobile.data.CalendarHelper
import com.meetily.mobile.data.ImportBatch
import com.meetily.mobile.data.ImportBatch.Kind
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.SubtitleImport
import com.meetily.mobile.whisper.VideoAudio
import com.meetily.mobile.whisper.VideoAudio.Keep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Files handed over together: what each one is, how many fit in the import
 * queue, what each meeting is called, what of a video is kept, and the
 * queued job's batch position.
 */
class ImportBatchTest {

    // --- What a file is ------------------------------------------------------

    @Test
    fun audioAndVideoAreMediaWhateverTheirName() {
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("video/mp4", "GMT20240115-150212_Recording_1920x1080.mp4"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("audio/mpeg", "memo"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("video/webm", "screen.webm"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("application/ogg", "talk.ogg"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("audio/mp4; codecs=mp4a", "a"))
    }

    @Test
    fun captionsAreKnownByTypeOrByExtensionWhenTheTypeSaysLittle() {
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("text/vtt", "call.vtt"))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("text/vtt; charset=utf-8", "document:42"))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("application/x-subrip", "1234"))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("text/plain", "Weekly sync.vtt"))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("application/octet-stream", "talk.SRT"))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf(null, "GMT20240115-150212_Recording.transcript.vtt"))
    }

    @Test
    fun aTypeThatSaysNothingIsTriedAsMediaAndOtherFilesAreNot() {
        assertEquals(Kind.MEDIA, ImportBatch.kindOf(null, "1234"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("application/octet-stream", "clip.mov"))
        assertEquals(Kind.MEDIA, ImportBatch.kindOf("text/plain", "meeting.m4a"))
        assertEquals(Kind.UNSUPPORTED, ImportBatch.kindOf("text/plain", "notes.txt"))
        assertEquals(Kind.UNSUPPORTED, ImportBatch.kindOf("application/pdf", "agenda.pdf"))
        assertEquals(Kind.UNSUPPORTED, ImportBatch.kindOf("image/jpeg", "whiteboard.jpg"))
    }

    @Test
    fun extensionsAreShortAndCaseless() {
        assertEquals("mp4", ImportBatch.extensionOf("Team sync.MP4"))
        assertEquals("", ImportBatch.extensionOf("v2.0 notes"))
        assertEquals("", ImportBatch.extensionOf(".hidden"))
        assertEquals("", ImportBatch.extensionOf("trailing."))
        assertEquals("vtt", ImportBatch.extensionOf("primary:Movies/zoom/call.vtt"))
    }

    // --- What each meeting is called -----------------------------------------

    @Test
    fun aMeetingIsNamedFromItsFile() {
        assertEquals("Weekly sync", ImportBatch.titleFor("Weekly sync.mp4"))
        assertEquals("GMT20240115-150212 Recording 1920x1080",
            ImportBatch.titleFor("GMT20240115-150212_Recording_1920x1080.mp4"))
        // Zoom's transcript is named after its recording.
        assertEquals("GMT20240115-150212 Recording",
            ImportBatch.titleFor("GMT20240115-150212_Recording.transcript.vtt"))
        assertEquals("GMT20240115-150212 Recording",
            ImportBatch.titleFor("GMT20240115-150212_Recording.cc.vtt"))
        assertEquals("Project kickoff", ImportBatch.titleFor("Project  kickoff .srt"))
        assertEquals("call", ImportBatch.titleFor("primary:Download/call.m4a"))
        assertEquals("v2.0 notes", ImportBatch.titleFor("v2.0 notes"))
        // Only a caption file's ".transcript" goes.
        assertEquals("talk.transcript", ImportBatch.titleFor("talk.transcript.mp4"))
    }

    @Test
    fun aNameThatLeavesNothingIsKeptAsItIs() {
        assertEquals("___.mp3", ImportBatch.titleFor("___.mp3"))
        assertEquals(".mp4", ImportBatch.titleFor(".mp4"))
    }

    @Test
    fun aTitleIsOneBoundedLine() {
        val long = ImportBatch.titleFor("a".repeat(5_000) + ".vtt")
        assertEquals(ImportBatch.MAX_TITLE_CHARS, long.length)
        assertEquals(120, ImportBatch.MAX_TITLE_CHARS)
        assertEquals("Board sync", ImportBatch.titleFor("Board\r\nsync\u0000.vtt"))
        assertEquals("Board sync", ImportBatch.titleFor("\u202EBoard\u2028sync\u200F.mp4"))
        // The fallback is held to the same line and length.
        assertEquals("_".repeat(120), ImportBatch.titleFor("_".repeat(300) + ".mp3"))
        assertEquals("", ImportBatch.titleFor("\u0000\u0001"))
    }

    @Test
    fun aFileNameReadsAsTheSameTitleFromTheCalendarWould() {
        // The Arabic letter mark would show the title as "Budget25-2024".
        val shared = "Budget\u061C 2024-25.mp3"
        assertEquals("Budget 2024-25", ImportBatch.titleFor(shared))
        assertEquals(CalendarHelper.cleanTitle("Budget\u061C 2024-25"), ImportBatch.titleFor(shared))
        assertEquals("Budget 2024-25.mp3", ImportBatch.cleanName(shared))
        assertEquals("Budget 2024-25.mp3", ImportBatch.cleanName("\u200BBudget\u2060 2024-25.mp3\uDB40\uDC41"))
    }

    // --- What each file is called --------------------------------------------

    @Test
    fun aFileNameIsKeptWhenItIsShortAndPlain() {
        assertEquals("Weekly sync.vtt", ImportBatch.cleanName("Weekly sync.vtt"))
        assertEquals("Réunion d'équipe.mp4", ImportBatch.cleanName("Réunion d'équipe.mp4"))
        assertEquals("", ImportBatch.cleanName(""))
        assertEquals("", ImportBatch.cleanName("\u0000\n\u202E"))
    }

    @Test
    fun aFileNameIsFlattenedToOneLine() {
        assertEquals("Board sync.vtt", ImportBatch.cleanName("Board\nsync.vtt"))
        assertEquals("a b c.srt", ImportBatch.cleanName("  a\r\nb\u2029c.srt  "))
        assertEquals("invoice.exe.vtt", ImportBatch.cleanName("invoice\u202E.exe\u202C.vtt"))
    }

    @Test(timeout = 10_000)
    fun aHugeFileNameIsCutButKeepsItsExtension() {
        val name = ImportBatch.cleanName("x".repeat(5_000) + ".vtt")
        assertEquals(ImportBatch.MAX_NAME_CHARS, name.length)
        assertEquals(200, ImportBatch.MAX_NAME_CHARS)
        assertEquals("vtt", ImportBatch.extensionOf(name))
        assertEquals(Kind.SUBTITLE, ImportBatch.kindOf("application/octet-stream", name))
        assertEquals(200, ImportBatch.cleanName("y".repeat(2_000_000) + ".mp4").length)
        assertTrue(ImportBatch.titleFor(name).length <= ImportBatch.MAX_TITLE_CHARS)
    }

    @Test
    fun aShortenedNameKeepsItsStartAndItsEnd() {
        assertEquals("abc", ImportBatch.shortName("abc", 30))
        assertEquals("a".repeat(30), ImportBatch.shortName("a".repeat(30), 30))
        val cut = ImportBatch.shortName("a".repeat(40) + "0123456789.transcript.vtt", 30)
        assertEquals(30, cut.length)
        assertEquals("a".repeat(9) + "\u202656789.transcript.vtt", cut)
        // A limit too small for a start still gives the end.
        assertEquals("\u2026.vtt", ImportBatch.shortName("abcdefgh.vtt", 5))
    }

    @Test
    fun aShortenedNameNeverHoldsHalfACharacter() {
        val face = "\uD83D\uDE00"
        // The start would end on the first half of a face.
        val head = ImportBatch.shortName("abcdefgh$face" + "z".repeat(40), 30)
        assertEquals("abcdefgh\u2026" + "z".repeat(20), head)
        // The end would begin on the second half of one.
        val tail = ImportBatch.shortName("a".repeat(40) + face + "z".repeat(19), 30)
        assertEquals("a".repeat(9) + "\u2026" + "z".repeat(19), tail)
    }

    // --- How many fit --------------------------------------------------------

    @Test
    fun theQueueTakesFilesInOrderUpToItsCap() {
        val all = ImportBatch.admit(25, queued = 0)
        assertEquals((0 until 20).toList(), all.admitted)
        assertEquals((20 until 25).toList(), all.leftOut)
        assertEquals(JobQueue.MAX_IMPORTS, all.admitted.size)

        val some = ImportBatch.admit(5, queued = 18)
        assertEquals(listOf(0, 1), some.admitted)
        assertEquals(listOf(2, 3, 4), some.leftOut)
    }

    @Test
    fun aFullQueueTakesNoneAndAnEmptyBatchLeavesNothingOut() {
        assertEquals(listOf(0, 1, 2), ImportBatch.admit(3, queued = 20).leftOut)
        assertTrue(ImportBatch.admit(3, queued = 27).admitted.isEmpty())
        val none = ImportBatch.admit(0, queued = 4)
        assertTrue(none.admitted.isEmpty() && none.leftOut.isEmpty())
        assertEquals(listOf(0, 1, 2), ImportBatch.admit(3, queued = 0).admitted)
        assertEquals(listOf(0), ImportBatch.admit(1, queued = 19).admitted)
    }

    // --- How much one launch may bring ---------------------------------------

    private val mb = 1024L * 1024

    @Test
    fun aLaunchReadsTwentyCaptionFilesAndSixteenMegabytesOfThem() {
        assertEquals(20, ImportBatch.MAX_CAPTION_FILES)
        assertEquals(16 * mb, ImportBatch.MAX_CAPTION_BYTES)
        // The first file may be as large as any one file may.
        assertEquals(SubtitleImport.MAX_BYTES.toLong(), ImportBatch.captionAllowance(1, 0L))
        assertEquals(4 * mb, ImportBatch.captionAllowance(4, 12 * mb))
        // What is left of the launch's total, once that is less.
        assertEquals(1 * mb, ImportBatch.captionAllowance(20, 15 * mb))
        assertEquals(1L, ImportBatch.captionAllowance(7, 16 * mb - 1))
        assertEquals(0L, ImportBatch.captionAllowance(7, 16 * mb))
        assertEquals(0L, ImportBatch.captionAllowance(7, 17 * mb))
        // The twenty-first is not read, however small the others were.
        assertEquals(SubtitleImport.MAX_BYTES.toLong(), ImportBatch.captionAllowance(20, 0L))
        assertEquals(0L, ImportBatch.captionAllowance(21, 0L))
    }

    @Test
    fun aLaunchReadsTwoHundredThousandLinesOfCaptions() {
        assertEquals(200_000, ImportBatch.MAX_CAPTION_LINES)
        assertEquals(SubtitleImport.MAX_LINES, ImportBatch.captionLineAllowance(1, 0))
        assertEquals(50_000, ImportBatch.captionLineAllowance(2, 150_000))
        assertEquals(1, ImportBatch.captionLineAllowance(2, 199_999))
        assertEquals(0, ImportBatch.captionLineAllowance(2, 200_000))
        assertEquals(0, ImportBatch.captionLineAllowance(2, 250_000))
        assertEquals(0, ImportBatch.captionLineAllowance(21, 0))
    }

    @Test
    fun aFileLeftOutSaysWhichLimitItMet() {
        assertEquals(ImportBatch.CaptionLimit.TOO_MUCH, ImportBatch.captionLimit(1))
        assertEquals(ImportBatch.CaptionLimit.TOO_MUCH, ImportBatch.captionLimit(20))
        assertEquals(ImportBatch.CaptionLimit.TOO_MANY, ImportBatch.captionLimit(21))
    }

    /**
     * Many files of many short lines each: small in bytes, large as
     * transcript. The lines are what the launch is held to.
     */
    @Test
    fun thirteenLongTranscriptsInOneLaunchBringTwoHundredThousandLinesAtMost() {
        val fileLines = 99_999
        val fileBytes = 1_200_000L
        var usedBytes = 0L
        var usedLines = 0
        var imported = 0
        for (ordinal in 1..13) {
            val bytes = ImportBatch.captionAllowance(ordinal, usedBytes)
            val lines = ImportBatch.captionLineAllowance(ordinal, usedLines)
            if (bytes <= 0L || lines <= 0) continue
            if (fileBytes > bytes || fileLines > lines) continue
            usedBytes += fileBytes
            usedLines += fileLines
            imported++
        }
        assertEquals(2, imported)
        assertTrue(usedLines <= ImportBatch.MAX_CAPTION_LINES)
        // By bytes alone all thirteen would have come in.
        assertTrue(13 * fileBytes <= ImportBatch.MAX_CAPTION_BYTES)
    }

    @Test
    fun summariesNameAFewFilesAndCountTheRest() {
        assertEquals("a, b" to 0, ImportBatch.nameList(listOf("a", "b")))
        assertEquals("a, b, c, d" to 2, ImportBatch.nameList(listOf("a", "b", "c", "d", "e", "f")))
        assertEquals("" to 0, ImportBatch.nameList(emptyList()))
    }

    @Test
    fun onlyABatchSaysWhichFileItIs() {
        assertTrue(ImportBatch.showsPosition(2, 5))
        assertFalse(ImportBatch.showsPosition(0, 0))
        assertFalse(ImportBatch.showsPosition(1, 1))
        assertFalse(ImportBatch.showsPosition(6, 5))
    }

    // --- What of a video is kept ---------------------------------------------

    @Test
    fun aVideosAacSoundIsRemuxedToM4a() {
        assertEquals(Keep.M4A, VideoAudio.plan(listOf("video/avc", "audio/mp4a-latm"), 26))
        // The first sound track, as the decoder reads it.
        assertEquals(
            Keep.M4A, VideoAudio.plan(listOf("video/hevc", "audio/mp4a-latm", "audio/ac3"), 34)
        )
        assertEquals(Keep.THREE_GPP, VideoAudio.plan(listOf("video/3gpp", "audio/3gpp"), 26))
        assertEquals(Keep.THREE_GPP, VideoAudio.plan(listOf("audio/amr-wb", "video/mp4v-es"), 26))
    }

    @Test
    fun webmSoundStaysWebmWhereTheMuxerTakesIt() {
        assertEquals(Keep.WEBM, VideoAudio.plan(listOf("video/x-vnd.on2.vp8", "audio/vorbis"), 26))
        assertEquals(Keep.WEBM, VideoAudio.plan(listOf("video/x-vnd.on2.vp9", "audio/opus"), 29))
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("video/x-vnd.on2.vp9", "audio/opus"), 28))
    }

    @Test
    fun soundAnMpeg4FileCannotHoldKeepsTheWholeFile() {
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("video/avc", "audio/mpeg"), 34))
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("video/avc", "audio/raw"), 34))
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("video/avc", "audio/eac3"), 34))
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("video/avc", "audio/flac"), 34))
    }

    @Test
    fun audioFilesAreCopiedAsBeforeAndFilesWithoutSoundAreRefused() {
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("audio/mp4a-latm"), 34))
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(listOf("audio/mpeg"), 34))
        // Could not be opened this way: copied and decoded as before.
        assertEquals(Keep.WHOLE_FILE, VideoAudio.plan(null, 34))
        assertEquals(Keep.NO_SOUND, VideoAudio.plan(listOf("video/avc"), 34))
        assertEquals(Keep.NO_SOUND, VideoAudio.plan(emptyList(), 34))
        assertEquals(Keep.NO_SOUND, VideoAudio.plan(listOf("application/x-subrip", "video/avc"), 34))
        assertFalse(Keep.WHOLE_FILE.remuxes)
        assertFalse(Keep.NO_SOUND.remuxes)
        assertTrue(Keep.M4A.remuxes && Keep.THREE_GPP.remuxes && Keep.WEBM.remuxes)
    }

    @Test
    fun theKeptSoundIsNamedForItsFormat() {
        assertEquals("Weekly sync.m4a", VideoAudio.storedName("Weekly sync.mp4", Keep.M4A))
        assertEquals("screen.webm", VideoAudio.storedName("screen.mkv", Keep.WEBM))
        assertEquals("clip.3gp", VideoAudio.storedName("clip", Keep.THREE_GPP))
        assertEquals("Weekly sync.mp4", VideoAudio.storedName("Weekly sync.mp4", Keep.WHOLE_FILE))
    }

    @Test
    fun onlyAnotherProcesssRemuxedFilesAreStale() {
        val mine = VideoAudio.extractName("aaa111", "id-1") + ".m4a"
        val theirs = VideoAudio.extractName("bbb222", "id-2") + ".m4a"
        assertFalse(VideoAudio.isStale(mine, "aaa111"))
        assertTrue(VideoAudio.isStale(theirs, "aaa111"))
        assertFalse(VideoAudio.isStale("queued-1234.m4a", "aaa111"))
        assertFalse(VideoAudio.isStale("3f2a-meeting.aac", "aaa111"))
        // A token that merely starts the same is not ours.
        assertTrue(VideoAudio.isStale(VideoAudio.extractName("aaa1112", "x"), "aaa111"))
    }

    // --- The queued job ------------------------------------------------------

    @Test
    fun aBatchFileKeepsItsPositionThroughTheQueue() {
        val job = JobQueue.Job(
            JobQueue.KIND_IMPORT, "", "small", queuedAtMs = 9L,
            stagedFile = "queued-1.m4a", sourceName = "Call.mp4", language = "de",
            batchIndex = 2, batchSize = 5
        )
        val single = JobQueue.Job(
            JobQueue.KIND_IMPORT, "", "small", queuedAtMs = 10L,
            stagedFile = "queued-2.m4a", sourceName = "Memo.m4a"
        )
        val jobs = listOf(job, single)
        assertEquals(jobs, JobQueue.decode(JobQueue.encode(jobs)))
        assertFalse(JobQueue.encode(listOf(single)).contains("batch"))
    }

    @Test
    fun anImportQueuedBeforeBatchesIsAFileOnItsOwn() {
        // A row exactly as 3.18.0 wrote it.
        val raw = """[{"kind":"import","meetingId":"","payload":"small","queuedAtMs":5,
            "interrupted":false,"stagedFile":"queued-9.m4a","sourceName":"Call.m4a",
            "chargingOnly":false,"firstTranscript":false,"required":false,"auto":false,
            "language":""}]"""
        val job = JobQueue.decode(raw).single()
        assertEquals(0, job.batchIndex)
        assertEquals(0, job.batchSize)
        assertEquals("queued-9.m4a", job.stagedFile)
        val bad = """[{"kind":"import","meetingId":"","batchIndex":-3,"batchSize":-1}]"""
        assertEquals(0, JobQueue.decode(bad).single().batchSize)
    }
}
