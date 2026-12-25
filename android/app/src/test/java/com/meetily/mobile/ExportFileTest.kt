package com.meetily.mobile

import com.meetily.mobile.export.ExportFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * An export written over a document that exists already is all that document
 * holds afterwards, whatever its provider makes of the mode it is opened in.
 */
class ExportFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val before = "the export before this one, which was longer"
    private val after = "this export"

    /** The document as the export before left it. */
    private fun document(): File = folder.newFile().apply { writeText(before) }

    /**
     * A provider that keeps its documents in real files, opened as Android 10
     * and later open them: at the start, with their old bytes, unless [cuts].
     */
    private class Provider(
        private val file: File,
        /** The modes it takes. */
        private val takes: Set<String>,
        /** What it does with a mode it does not take; null: gives no document. */
        private val refusal: (String) -> Exception? = { FileNotFoundException("mode $it") },
        /** Whether it empties the file when the mode asks for that. */
        private val cuts: Boolean = true,
        /** Whether the file can be shortened once it is open. */
        private val shortens: Boolean = true
    ) {
        val asked = ArrayList<String>()
        val opened = ArrayList<Document>()

        fun open(mode: String): Document? {
            asked.add(mode)
            if (mode !in takes) {
                refusal(mode)?.let { throw it }
                return null
            }
            return Document(file, cuts && 't' in mode, shortens).also { opened.add(it) }
        }
    }

    private class Document(file: File, cut: Boolean, private val shortens: Boolean) : ExportFile.Opened {
        private val raw = RandomAccessFile(file, "rw").apply { if (cut) setLength(0) }
        var closed = false
            private set

        override fun size(): Long = raw.length()
        override fun empty() {
            if (!shortens) throw IOException("cannot be shortened")
            raw.setLength(0)
        }

        override fun stream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) = raw.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = raw.write(b, off, len)
            override fun close() = this@Document.close()
        }

        override fun close() {
            closed = true
            raw.close()
        }
    }

    /** Writes [after] the way every export does: opens, writes, closes. */
    private fun export(provider: Provider) {
        val opened = ExportFile.openEmpty(provider::open)
        assertNotNull("no document", opened)
        opened!!.stream().use { it.write(after.toByteArray()) }
        assertTrue(provider.opened.all { it.closed })
    }

    @Test
    fun aProviderThatEmptiesTheFileIsAskedOnce() {
        val file = document()
        val provider = Provider(file, takes = setOf("wt", "rwt", "w"))
        export(provider)
        assertEquals(after, file.readText())
        assertEquals(listOf("wt"), provider.asked)
    }

    @Test
    fun aModeTheProviderDoesNotTakeLeadsToTheNext() {
        val refusals = listOf<(String) -> Exception?>(
            { FileNotFoundException("mode $it") },
            { IllegalArgumentException("Bad mode: $it") },
            { UnsupportedOperationException("mode $it") },
            { SecurityException("mode $it") },
            { IllegalStateException("mode $it") },
            // No document: what a provider's own crash comes back as.
            { null }
        )
        for (refusal in refusals) {
            val second = document()
            val takesReading = Provider(second, takes = setOf("rwt", "w"), refusal = refusal)
            export(takesReading)
            assertEquals(after, second.readText())
            assertEquals(listOf("wt", "rwt"), takesReading.asked)

            // Plain writing only: the file is emptied before the first byte.
            val third = document()
            val plain = Provider(third, takes = setOf("w"), refusal = refusal)
            export(plain)
            assertEquals(after, third.readText())
            assertEquals(listOf("wt", "rwt", "w"), plain.asked)
        }
    }

    @Test
    fun oldBytesAProviderLeavesInTheFileAreRemoved() {
        // It takes "wt" and opens the file as it is all the same.
        val file = document()
        val provider = Provider(file, takes = setOf("wt", "rwt", "w"), cuts = false)
        export(provider)
        assertEquals(after, file.readText())
        assertEquals(listOf("wt"), provider.asked)
    }

    @Test
    fun aFileThatCannotBeEmptiedIsRefusedAndStaysAsItWas() {
        for (takes in listOf(setOf("w"), setOf("rwt", "w"), setOf("wt", "rwt", "w"))) {
            val file = document()
            val provider = Provider(file, takes, cuts = false, shortens = false)
            assertNull(ExportFile.openEmpty(provider::open))
            assertEquals(before, file.readText())
            assertEquals(takes.size, provider.opened.size)
            assertTrue(provider.opened.all { it.closed })
        }
    }

    @Test
    fun aFileThatCannotBeShortenedButIsEmptyIsWritten() {
        // The document the picker has just made.
        val file = folder.newFile()
        val provider = Provider(file, takes = setOf("w"), shortens = false)
        export(provider)
        assertEquals(after, file.readText())
    }

    @Test
    fun aPipeIsWrittenAsItIs() {
        val sent = java.io.ByteArrayOutputStream()
        var emptied = false
        val pipe = object : ExportFile.Opened {
            override fun size() = -1L
            override fun empty() {
                emptied = true
                throw IOException("a pipe")
            }
            override fun stream() = sent
            override fun close() = fail("closed before it was written")
        }
        val asked = ArrayList<String>()
        val opened = ExportFile.openEmpty { mode ->
            asked.add(mode)
            if (mode == "w") pipe else throw IllegalArgumentException("Bad mode: $mode")
        }
        assertSame(pipe, opened)
        opened!!.stream().use { it.write(after.toByteArray()) }
        assertEquals(after, sent.toString("UTF-8"))
        assertEquals(false, emptied)
        assertEquals(listOf("wt", "rwt", "w"), asked)
    }

    @Test
    fun whatTheProviderSaidLastIsTheFailure() {
        // Plain writing is asked for last, so the message is the one it gave.
        val provider = Provider(document(), takes = emptySet())
        val failure = try {
            ExportFile.openEmpty(provider::open)
            null
        } catch (e: FileNotFoundException) {
            e.message
        }
        assertEquals("mode w", failure)
        // No document in any mode, or only a refusal before the last one.
        assertNull(ExportFile.openEmpty<Document> { null })
        assertNull(ExportFile.openEmpty<Document> { if (it == "w") null else throw IOException(it) })
    }

    // --- Where exports open their file -----------------------------------------------

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun sources(): File {
        val candidates = listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: run {
                fail("sources not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun source(name: String): String = File(sources(), "com/meetily/mobile/$name").readText()

    /** The body of the function that starts with [header], indented by [indent]. */
    private fun body(source: String, header: String, indent: String = "    "): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n$indent}\n")
    }

    @Test
    fun noDocumentIsOpenedForWritingAnywhereElse() {
        val offenders = sources().walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                val text = file.readText()
                "openOutputStream(" in text ||
                    "openFileDescriptor(" in text && file.name != "ExportFile.kt"
            }
            .map { it.name }
            .toList()
        assertEquals("use ExportFile instead", emptyList<String>(), offenders)
    }

    @Test
    fun everyExportOpensItsFileHereAndFailsWithoutOne() {
        val exports = listOf(
            "MeetingDetailActivity.kt" to "private fun writeActionItemsIcs(",
            "MeetingDetailActivity.kt" to "private fun writeExport(",
            "MeetingDetailActivity.kt" to "private fun writeDocx(",
            "MeetingDetailActivity.kt" to "private fun writeSubtitles(",
            "FollowUpsActivity.kt" to "private fun writeIcs(",
            "HomeSelection.kt" to "private fun writeExportZip(",
            "SettingsActivity.kt" to "private fun writeBackup(",
            "LibraryExportRunner.kt" to "private fun writeFile("
        )
        for ((file, header) in exports) {
            val write = body(source(file), header)
            val open = write.indexOf("ExportFile.open(")
            assertTrue("$file $header", open >= 0)
            assertTrue("$file $header", write.indexOf("?: throw ", open) > open)
        }
    }

    @Test
    fun onlyAnotherAppsDocumentIsWrittenTo() {
        val open = body(source("export/ExportFile.kt"), "fun open(context: Context, uri: Uri)")
        val check = open.indexOf(
            "if (!ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) return null"
        )
        assertTrue(open, check >= 0)
        assertTrue(open, open.indexOf("openFileDescriptor(") > check)
    }
}
