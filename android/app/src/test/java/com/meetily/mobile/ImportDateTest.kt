package com.meetily.mobile

import com.meetily.mobile.data.ImportDate
import com.meetily.mobile.data.Retention
import com.meetily.mobile.data.SubtitleImport
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * An imported recording reads as having just ended, by the length its file
 * states, but no file dates itself more than a day back.
 */
class ImportDateTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    /** What a file can state, and what comes back when it states nothing. */
    private val stated = listOf(
        Long.MIN_VALUE, -1L, 0L, 1L, hour, day - 1, day, day + 1, 30 * hour, 21 * day,
        5 * 365 * day, now, now + 1, Long.MAX_VALUE
    )

    /** As AudioFileImporter dates the meeting. */
    private fun dated(lengthMs: Long) = ImportDate.startedAt(now, lengthMs) ?: now

    @Test
    fun aRecordingReadsAsHavingJustEnded() {
        assertEquals(now - 1, ImportDate.startedAt(now, 1L))
        assertEquals(now - 2 * hour, ImportDate.startedAt(now, 2 * hour))
        assertEquals(now - day, ImportDate.startedAt(now, day))
    }

    @Test
    fun aLengthOfMoreThanADayCountsAsUnknown() {
        for (length in stated.filter { it > day || it <= 0L }) {
            assertNull("$length", ImportDate.startedAt(now, length))
        }
        for (length in stated) assertTrue("$length", dated(length) in now - day..now)
    }

    @Test
    fun aRecordingAndItsCaptionsAreDatedAlike() {
        for (length in stated.filter { it in 1..day }) {
            val captions = listOf(SubtitleImport.Cue(0L, length, "Hi"))
            assertEquals(
                SubtitleImport.toMeeting("id", "t", captions, now).createdAtMs, dated(length)
            )
        }
    }

    @Test
    fun noCleanUpRuleReachesARecordingEarlierForWhatItsFileStates() {
        for (days in Retention.DAY_CHOICES) {
            for (mode in listOf(Retention.Mode.AUDIO, Retention.Mode.MEETINGS)) {
                for (length in stated) {
                    val imported = Retention.Candidate(
                        id = "$length",
                        createdAtMs = dated(length),
                        modifiedMs = now,
                        starred = false,
                        audioBytes = 1L,
                        hasFutureReminder = false,
                        hasTranscript = true
                    )
                    fun reachedAfter(ms: Long) = Retention.select(
                        Retention.Rule(mode, days), listOf(imported), emptySet(), now + ms
                    ).isNotEmpty()
                    // Of the rule's days, a file can take one.
                    assertFalse("$length, $days days", reachedAfter((days - 1) * day))
                    assertTrue("$length, $days days", reachedAfter(days * day + 1))
                }
            }
        }
    }

    @Test
    fun linesSortAndCountFromTheStartWhateverTheDate() {
        for (length in stated) {
            val base = dated(length)
            // As the importer stamps them: 40 hours of a recording.
            val lines = (0L..40L).map {
                TranscriptSegment(
                    timestampMs = base + it * hour, text = "$it", audioMs = it * hour
                )
            }
            assertEquals(lines, lines.shuffled(java.util.Random(7)).sortedBy { it.timestampMs })
            for (line in lines) {
                assertEquals(
                    line.audioMs,
                    com.meetily.mobile.data.ElapsedTime.offsetMs(line.copy(audioMs = null), base)
                )
            }
        }
    }

    /**
     * The importer dates the meeting before it writes anything, and once more
     * at its end when nothing was written yet and the file had stated no
     * length before. Both go by the rule, and nothing else is taken off the
     * clock for a length.
     */
    @Test
    fun theImporterDatesByThisRuleOnly() {
        val file = File("src/main/java/com/meetily/mobile/whisper/AudioFileImporter.kt")
        assertTrue(file.exists())
        val text = file.readText()
        val calls = Regex("""ImportDate\.startedAt\(([^()]*(?:\(\))?[^()]*)\)""")
            .findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(listOf("now, probedMs", "System.currentTimeMillis(), durationMs"), calls)
        // With no length to go by it is dated at its import, and lines that
        // are written already keep the date they were stamped by.
        assertTrue(text.contains("ImportDate.startedAt(now, probedMs) ?: now\n"))
        assertTrue(text.contains("if (!recheck && newBase != null && !persisted) {\n"))
        assertTrue(
            text.indexOf("ImportDate.startedAt(now, probedMs)") < text.indexOf("createdAtMs = baseMs")
        )
        assertEquals(
            listOf("startedAtMs"),
            Regex("""currentTimeMillis\(\)\s*-\s*(\w+)""").findAll(text)
                .map { it.groupValues[1] }.distinct().toList()
        )
    }
}
