package com.meetily.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Title, notes and attendees typed during a recording reach the stored
 * meeting even when a snapshot cannot be written: on a full phone they
 * waited for one that worked, and were forgotten before it came.
 */
class OwedEditsTest {

    private val asked = ArrayList<String>()

    /** One snapshot that carries [changed] ("t", "n", "a") and is written, or is not. */
    private fun OwedEdits.snapshot(changed: String, written: Boolean) =
        write('t' in changed, 'n' in changed, 'a' in changed) { title, notes, attendees ->
            asked.add((if (title) "t" else "") + (if (notes) "n" else "") + (if (attendees) "a" else ""))
            written
        }

    @Test
    fun aWrittenSnapshotSettlesWhatItCarried() {
        val owed = OwedEdits()
        owed.snapshot("tn", written = true)
        owed.snapshot("", written = true)
        owed.snapshot("a", written = true)
        owed.snapshot("", written = true)
        assertEquals(listOf("tn", "", "a", ""), asked)
    }

    @Test
    fun aFailedOneLeavesItToTheNextOnesUntilOneIsWritten() {
        val owed = OwedEdits()
        owed.snapshot("n", written = false)
        owed.snapshot("", written = false)
        // Typed since: owed beside what already was.
        owed.snapshot("t", written = false)
        // Finish, with room again.
        owed.snapshot("", written = true)
        owed.snapshot("", written = true)
        assertEquals(listOf("n", "n", "tn", "tn", ""), asked)
    }

    @Test
    fun aThrowLeavesItOwedToo() {
        val owed = OwedEdits()
        try {
            owed.write(withTitle = false, withNotes = true, withAttendees = true) { _, _, _ ->
                throw OutOfMemoryError()
            }
            fail("not passed on")
        } catch (_: OutOfMemoryError) {
        }
        owed.snapshot("", written = true)
        assertEquals(listOf("na"), asked)
    }

    private val service by lazy {
        val path = "src/main/java/com/meetily/mobile/RecordingService.kt"
        listOf(path, "app/$path", "android/app/$path").map(::File)
            .firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun function(signature: String): String =
        service.substringAfter(signature, "").substringBefore("\n    }\n")
            .also { assertTrue("no $signature", it.isNotEmpty()) }

    @Test
    fun theServiceWritesEverySnapshotThroughIt() {
        val save = function("private fun saveNow(")
        // Taken on the main thread, so that a write still running for an
        // ended session never settles anything of the next one.
        val taken = save.indexOf("val owed = owedEdits")
        val handed = save.indexOf("saveExecutor.execute {")
        val written = save.indexOf(
            "owed.write(withTitle, withNotes, withAttendees) { title, notes, attendees ->"
        )
        assertTrue(save, taken in 0 until handed && handed < written)
        // The store's own answer is the lambda's: nothing follows the call.
        val call = save.substring(written).substringAfter("store.saveRecordingSnapshot(")
        assertTrue(save, "withTitle = title," in call && "withNotes = notes," in call)
        assertTrue(save, "withAttendees = attendees" in call)
        assertEquals("}", call.substringAfter("\n                    )\n").substringBefore("\n").trim())
        assertEquals(1, Regex("""\.saveRecordingSnapshot\(""").findAll(service).count())
    }

    @Test
    fun aSessionStartsAndADiscardEndsWithNothingOwed() {
        assertTrue("owedEdits = OwedEdits()" in function("private fun startSessionIfNeeded("))
        assertTrue("owedEdits = OwedEdits()" in function("fun discard() {"))
    }
}
