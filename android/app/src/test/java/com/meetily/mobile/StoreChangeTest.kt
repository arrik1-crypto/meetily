package com.meetily.mobile

import android.content.ContextWrapper
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * One tap's change to a stored meeting (AtomicJson.change, MeetingStore.mutate
 * and mutateIf) when the phone has too little memory for it: the change is
 * not made, and Recap goes on. A meeting of very many hours can be read for
 * a list and still be too large to rewrite, and so can one from a crafted
 * backup.
 */
class StoreChangeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "m1.json") }

    private fun write(text: String): Boolean = AtomicJson.write(folder.root, file.name, text)

    private fun source(name: String): String =
        listOf("src/main/java/com/meetily/mobile/$name", "app/src/main/java/com/meetily/mobile/$name")
            .map(::File).firstOrNull { it.exists() }?.readText()
            ?: throw IllegalStateException("$name not found from ${File(".").absolutePath}")

    @Test
    fun aChangeThatRunsOutOfMemoryBeforeItsWriteLeavesTheFileAsItWas() {
        write("old")
        assertFalse(AtomicJson.change(file) { throw OutOfMemoryError("made up") })
        assertEquals("old", file.readText())
        // The next one goes through, and says what its write said.
        assertTrue(AtomicJson.change(file) { write("new") })
        assertEquals("new", file.readText())
        assertFalse(AtomicJson.change(file) { false })
    }

    /** False would let a caller delete a photo or a recording that the meeting on disk now names. */
    @Test
    fun aChangeThatRunsOutOfMemoryOnceItsWriteHasBegunIsNotToldAsNotMade() {
        write("old")
        val error = OutOfMemoryError("made up")
        try {
            AtomicJson.change(file) {
                write("new")
                throw error
            }
            fail("told as not made")
        } catch (e: OutOfMemoryError) {
            assertSame(error, e)
        }
        assertEquals("new", file.readText())
        assertTrue(AtomicJson.change(file) { write("newer") })
    }

    @Test
    fun anyOtherErrorIsNotSwallowed() {
        for (error in listOf(StackOverflowError("made up"), IllegalStateException("made up"))) {
            try {
                AtomicJson.change(file) { throw error }
                fail("swallowed ${error.javaClass.simpleName}")
            } catch (e: Throwable) {
                assertSame(error, e)
            }
        }
    }

    /** Read, change and write with no other writer in between, as under AtomicJson.exclusive. */
    @Test
    fun changesFromManyThreadsAreAllKept() {
        write("0")
        val threads = List(8) {
            Thread {
                repeat(25) { AtomicJson.change(file) { write("${file.readText().toInt() + 1}") } }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals("200", file.readText())
    }

    @Test
    fun aMeetingTooLargeToRewriteKeepsWhatItHad() {
        val context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = folder.root
            override fun getCacheDir(): File? = null
        }
        val store = MeetingStore(context)
        assertTrue(store.save(Meeting(id = "a", title = "Sync", createdAtMs = 1L)))
        val stored = File(folder.root, "meetings/a.json")
        val before = stored.readText()
        assertFalse(
            store.mutate("a") {
                it.starred = true
                throw OutOfMemoryError("made up")
            }
        )
        assertFalse(
            store.mutateIf("a") {
                it.starred = true
                throw OutOfMemoryError("made up")
            }
        )
        assertEquals(before, stored.readText())
        // Changed, nothing to change, and no such meeting.
        assertTrue(store.mutate("a") { it.starred = true })
        assertTrue(store.load("a")!!.starred)
        val starred = stored.readText()
        assertTrue(
            store.mutateIf("a") {
                it.starred = false
                false
            }
        )
        assertEquals(starred, stored.readText())
        assertFalse(store.mutate("gone") { fail("called without a meeting") })
        assertFalse(store.mutateIf("../a") { true })
    }

    /** Making the bytes takes as much memory again as the text, so it comes before the write counts as begun. */
    @Test
    fun aWriteBeginsOnlyOnceItsBytesAreMade() {
        val write = source("data/AtomicJson.kt").substringAfter("    fun write(").substringBefore("\n    }\n")
        val made = write.indexOf("json.toByteArray(")
        assertTrue(made in 0 until write.indexOf("generations[file.path] = "))
    }

    /** What could not be stored is not told as done, nor as somebody else's doing. */
    @Test
    fun aChangeThatIsNotStoredIsToldAsAFailure() {
        val align = source("AlignService.kt")
        assertTrue(
            align.contains(
                "        if (!written && store.exists(meetingId)) throw java.io.IOException(\"not saved\")\n" +
                    "        return if (written) count else 0\n"
            )
        )
        assertTrue(align.contains("                if (written) saved = held\n"))
        assertTrue(
            source("ClearVoiceService.kt").contains(
                "            return if (!saved && store.exists(meetingId)) Result.FAILED else Result.GONE\n"
            )
        )
        val topics = source("MeetingDetailActivity.kt").substringAfter("    private fun detectTopics(")
            .substringBefore("\n    }\n")
        val told = topics.substringAfterLast("                when {\n").trimStart().lines()
            .first { !it.trimStart().startsWith("//") }.trim()
        assertEquals("!saved -> Toast.makeText(", told)
    }

    /** An error in a summary, notes or speakers run ends the run, not Recap and a recording that goes on beside it. */
    @Test
    fun everyRunOfTheSummaryServiceEndsAsFailedAtAnError() {
        val service = source("SummaryService.kt")
        val threads = service.split("        Thread {\n").size - 1
        assertEquals(3, threads)
        assertEquals(
            threads, service.split("            failOnError(this, meetingId)\n            start()\n").size - 1
        )
        val handler = service.substringAfter("    private fun failOnError(").substringBefore("\n    }\n")
        assertTrue(
            handler.contains(
                "        thread.setUncaughtExceptionHandler { _, error ->\n" +
                    "            if (error is OutOfMemoryError) lastFailure = getString(R.string.platform_error_memory)\n" +
                    "            main.post { finishRun(meetingId, failed = true) }\n"
            )
        )
    }
}
