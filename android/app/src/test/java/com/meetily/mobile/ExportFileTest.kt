package com.meetily.mobile

import com.meetily.mobile.export.ExportFile
import com.meetily.mobile.security.BackupCrypto
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * And an export that was not written never takes that document with it.
 */
class ExportFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val before = "the export before this one, which was longer"
    private val after = "this export"

    private val refuses: (RandomAccessFile) -> Unit = { throw IOException("cannot be shortened") }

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
        /** What comes of shortening the file once it is open. */
        private val shorten: (RandomAccessFile) -> Unit = { it.setLength(0) }
    ) {
        val asked = ArrayList<String>()
        val opened = ArrayList<Document>()

        fun open(mode: String): Document? {
            asked.add(mode)
            if (mode !in takes) {
                refusal(mode)?.let { throw it }
                return null
            }
            return Document(file, cuts && 't' in mode, shorten).also { opened.add(it) }
        }
    }

    private class Document(
        file: File,
        cut: Boolean,
        private val shorten: (RandomAccessFile) -> Unit
    ) : ExportFile.Opened {
        private val raw = RandomAccessFile(file, "rw").apply { if (cut) setLength(0) }
        var closed = false
            private set

        override fun size(): Long = raw.length()
        override fun empty() = shorten(raw)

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
        // Its provider says so, or says nothing and the old bytes are there.
        for (shorten in listOf<(RandomAccessFile) -> Unit>(refuses, {})) {
            for (takes in listOf(setOf("w"), setOf("rwt", "w"), setOf("wt", "rwt", "w"))) {
                val file = document()
                val provider = Provider(file, takes, cuts = false, shorten = shorten)
                assertNull(ExportFile.openEmpty(provider::open))
                assertEquals(before, file.readText())
                assertEquals(takes.size, provider.opened.size)
                assertTrue(provider.opened.all { it.closed })
            }
        }
    }

    @Test
    fun aFileThatCannotBeShortenedButIsEmptyIsWritten() {
        // The document the picker has just made.
        val file = folder.newFile()
        val provider = Provider(file, takes = setOf("w"), shorten = refuses)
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
        assertFalse(emptied)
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

    // --- What may be deleted when no export was written -----------------------------

    private fun isEmpty(size: Long?, firstByte: () -> Int?): Boolean =
        ExportFile.isEmpty({ size }, firstByte)

    @Test
    fun onlyADocumentThatHoldsNothingIsEmpty() {
        // The one the picker has just made: 0 bytes, or no size and nothing to read.
        assertTrue(isEmpty(0L) { -1 })
        assertTrue(isEmpty(null) { -1 })
        assertTrue(isEmpty(-1L) { -1 })
        // One that was there before, whether its size is stated or not.
        assertFalse(isEmpty(null) { 0 })
        assertFalse(isEmpty(-1L) { 'P'.code })
        // A provider that states 0 for a size it does not know.
        assertFalse(isEmpty(0L) { 'P'.code })
    }

    @Test
    fun aStatedSizeSettlesItWithoutReading() {
        for (size in listOf(1L, 22L, Long.MAX_VALUE)) {
            // Noted, not thrown: what a read throws only means "cannot be read".
            var read = false
            assertFalse(isEmpty(size) { read = true; -1 })
            assertFalse("read a document of $size bytes", read)
        }
    }

    @Test
    fun aDocumentThatCannotBeReadIsEmptyOnlyWhenItsSizeSaysSo() {
        val unreadable = listOf<() -> Int?>(
            { null },
            { throw IOException("gone") },
            { throw SecurityException("no longer allowed") },
            { throw OutOfMemoryError("a made-up size") }
        )
        for (read in unreadable) {
            assertTrue(isEmpty(0L, read))
            assertFalse(isEmpty(null, read))
            assertFalse(isEmpty(-1L, read))
            assertFalse(ExportFile.isEmpty({ throw IllegalStateException("no answer") }, read))
        }
    }

    @Test
    fun aDocumentWrittenWhileItWasReadIsNotEmpty() {
        var size = 0L
        val slow = {
            size = 4_096L
            -1
        }
        assertFalse(ExportFile.isEmpty({ size }, slow))
        size = 0L
        assertFalse(ExportFile.isEmpty({ size }, { size = 4_096L; throw IOException("timed out") }))
    }

    @Test
    fun writingHasBegunWithTheFirstByte() {
        val file = java.io.ByteArrayOutputStream()
        var begun = false
        val out = ExportFile.Watched(file) { begun = true }
        out.flush()
        out.write(ByteArray(0))
        out.write(ByteArray(8), 4, 0)
        assertFalse(begun)
        out.write("PK".toByteArray())
        assertTrue(begun)
        out.write('3'.code)
        out.write("x45x".toByteArray(), 1, 2)
        assertEquals("PK345", file.toString("UTF-8"))
        // Also when that is written on its own.
        begun = false
        ExportFile.Watched(file) { begun = true }.write('6'.code)
        assertTrue(begun)
        assertEquals("PK3456", file.toString("UTF-8"))

        // An encrypted backup turned down for its passphrase has written nothing.
        begun = false
        try {
            BackupCrypto.encryptingStream("short".toCharArray(), ExportFile.Watched(file) { begun = true })
            fail("taken")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse(begun)
        BackupCrypto.encryptingStream("long enough for one".toCharArray(), ExportFile.Watched(file) { begun = true })
        assertTrue(begun)
    }

    @Test
    fun cancellingABackupKeepsAFileThatHoldsSomething() {
        val cancel = body(source("SettingsActivity.kt"), "private fun abandonEncryptedBackup(")
        val worker = cancel.indexOf("Thread {")
        val kept = cancel.indexOf("!ExportFile.isEmpty(app, destination) -> R.string.backup_cancelled_kept")
        val deleted = cancel.indexOf("deleteDocument(app, destination) -> R.string.backup_cancelled\n")
        assertTrue(cancel, worker >= 0)
        assertTrue(cancel, kept > worker)
        assertTrue(cancel, deleted > kept)
        // Cancel, and Back or a tap outside.
        val prompt = body(source("SettingsActivity.kt"), "private fun promptExportPassphrase(")
        assertEquals(2, prompt.split("abandonEncryptedBackup(destination)").size - 1)
        assertFalse(prompt, "deleteDocument(" in prompt)
    }

    @Test
    fun aFailedBackupDeletesOnlyWhatItBeganOrAnEmptyFile() {
        val write = body(source("SettingsActivity.kt"), "private fun writeBackup(")
        assertTrue(write, "val out = ExportFile.Watched(it) { begun = true }" in write)
        assertTrue(write, "BackupManager.exportEncrypted(app, out, passphrase)" in write)
        assertTrue(write, "BackupManager.export(app, out)" in write)
        val rule = write.indexOf(
            "val leftover = error != null && (begun || ExportFile.isEmpty(app, uri))"
        )
        val deleted = write.indexOf("leftover && deleteDocument(app, uri)")
        assertTrue(write, rule >= 0)
        assertTrue(write, deleted > rule)
        // A file that was there before is not called incomplete.
        assertTrue(write, "removed || !leftover -> app.getString(R.string.backup_failed, error)" in write)
    }

    @Test
    fun noDocumentIsDeletedWithoutThatRule() {
        val callers = sources().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { "deleteDocument(" in it.readText() }
            .map { it.name }
            .toSortedSet()
        assertEquals(sortedSetOf("LibraryExportRunner.kt", "SettingsActivity.kt"), callers)
        // Settings: its own function and the two calls tested above.
        val settings = source("SettingsActivity.kt").replace("DocumentsContract.deleteDocument(", "")
        assertEquals(3, settings.split("deleteDocument(").size - 1)
        val write = body(source("LibraryExportRunner.kt"), "private fun writeFile(")
        val rule = write.indexOf("if (opened || ExportFile.isEmpty(app, document))")
        assertTrue(write, rule >= 0)
        assertTrue(write, write.indexOf("DocumentsContract.deleteDocument(") > rule)
        assertTrue(write, write.indexOf("opened = true") > write.indexOf("ExportFile.open("))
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
        val descriptor = Regex("open(Asset|TypedAsset)?FileDescriptor\\(")
        val offenders = sources().walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                val text = file.readText()
                // Elsewhere a descriptor is only ever asked for to read.
                val toWrite = descriptor.findAll(text).any { call ->
                    "\"r\"" !in text.substring(call.range.last, minOf(text.length, call.range.last + 120))
                }
                "openOutputStream(" in text || toWrite && file.name != "ExportFile.kt"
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

    /** An error that leaves an export's thread ends the process, and a recording with it. */
    @Test
    fun anExportThereIsNoMemoryForIsSaidAndEndsNothing() {
        val handler = "} catch (_: OutOfMemoryError) {"
        for ((file, header) in listOf(
            "MeetingDetailActivity.kt" to "private fun runExport(",
            "HomeSelection.kt" to "private fun writeExportZip(",
            "FollowUpsActivity.kt" to "private fun writeIcs("
        )) {
            val export = body(source(file), header)
            val caught = export.indexOf(handler)
            assertTrue("$file $header", caught >= 0)
            assertTrue("$file $header", export.indexOf("R.string.platform_error_memory", caught) > caught)
        }
        val calendarSaid = body(source("FollowUpsActivity.kt"), "private fun writeIcs(").substringAfter("if (error == null) {", "")
        assertTrue(calendarSaid, "getString(R.string.export_failed, error)" in calendarSaid.substringAfter("} else {", ""))
        // What is written is made inside: from the reading of the library on,
        // so that a library which could not be read is not "no action items",
        // and a calendar's text not on the main thread, where nothing catches it.
        val followUps = body(source("FollowUpsActivity.kt"), "private fun writeIcs(")
        val calendar = body(source("MeetingDetailActivity.kt"), "private fun writeActionItemsIcs(")
        for ((export, steps) in listOf(
            followUps to listOf("val error = try {\n", "val items = openItemsOf(withOpenItems(store), ticked)\n", "TaskExport.ics(", "ExportFile.open(", handler),
            calendar to listOf("openActionItems(m)", "runExport {\n", "TaskExport.ics(", "ExportFile.open(")
        )) {
            val at = steps.map { export.indexOf(it) }
            assertTrue("$at in $export", at.first() >= 0)
            assertEquals(export, at.sorted(), at)
        }
        // When only the meetings of the items on the screen could not be read,
        // that is said too.
        val nothing = followUps.substringAfter("if (items.isEmpty()) {\n", "").substringBefore("return@execute")
        val either = listOf(
            "if (isFinishing || isDestroyed) return@runOnUiThread\n", "if (openItems().isEmpty()) {\n",
            "R.string.no_action_items,", "} else {\n", "R.string.followups_failed,"
        ).map { nothing.indexOf(it) }
        assertTrue("$either in $nothing", either.first() >= 0)
        assertEquals(nothing, either.sorted(), either)
        // The library's own: the meetings are listed before the first is read.
        val library = body(source("LibraryExportRunner.kt"), "private fun run(")
        val outer = library.substringAfter("\n        try {\n").substringBefore("\n        } finally {\n")
        assertTrue(outer, outer.indexOf("store.listPartial(") in 0 until outer.indexOf("\n        $handler\n"))
        assertEquals(outer, "memoryFailed = true", outer.substringAfter("\n        $handler\n").trim().lines().last().trim())
        assertTrue(library, "folderFailed, memoryFailed\n" in library)
        // However it ended, the folder is given back and another export can start.
        val ended = library.substringAfter("\n        } finally {\n").substringBefore("\n        }").lines().map { it.trim() }
        assertEquals(library, "if (held) releaseFolder(app, tree)", ended.first())
        assertEquals(library, "main.post { finish(app, result) }", ended.last())
        val finished = body(source("LibraryExportRunner.kt"), "private fun finish(").substringBefore("if (")
        assertTrue(finished, "State(running = false, " in finished && "        state = next\n" in finished)
        val message = body(source("LibraryExportRunner.kt"), "fun message(")
        val said = message.indexOf("result.memoryFailed -> context.getString(\n")
        assertTrue(message, said in 0 until message.indexOf("result.folderFailed ->"))
        assertTrue(message, message.indexOf("R.string.platform_error_memory") in said until message.indexOf("result.folderFailed ->"))
        // Said as what it is, also when it came in the middle of a page.
        val pdf = body(source("export/MeetingExporter.kt"), "fun writePdf(")
        val closed = pdf.substringAfterLast("} finally {").trimEnd().lines().takeLast(3).map { it.trim() }
        assertEquals(listOf("writer.finishPage()", "doc.close()", "}"), closed)
    }

    /**
     * In an export of the whole library, a meeting too large for the phone
     * counts as not written. Reading it takes more than writing it out does,
     * so all of it is inside; the others are still written, however many of
     * the large ones come one after another.
     */
    @Test
    fun aMeetingTooLargeToExportCostsTheLibrarysExportThatMeeting() {
        val each = body(source("LibraryExportRunner.kt"), "private fun run(")
            .substringAfter("for ((index, id) in ids.withIndex()) {").substringBefore("\n            }\n")
        val steps = listOf(
            "} else {\n                    try {\n", "store.load(id)", "LibraryExport.document(",
            ".toByteArray(Charsets.UTF_8)", "if (writeFile(app, folder, name, bytes)) {",
            "} catch (_: OutOfMemoryError) {\n", "val done = index + 1\n"
        ).map { each.indexOf(it) }
        assertTrue("$steps in $each", steps.first() >= 0)
        assertEquals(each, steps.sorted(), steps)
        val caught = each.substring(steps[5], steps[6])
        assertTrue(caught, "failed++\n" in caught)
        assertFalse(caught, "failuresInARow" in caught || "break" in caught)
    }

    @Test
    fun onlyAnotherAppsDocumentIsWrittenToOrLookedInto() {
        val refused = "if (!ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) return "
        val open = body(source("export/ExportFile.kt"), "fun open(context: Context, uri: Uri)")
        val written = open.indexOf(refused + "null\n")
        assertTrue(open, written >= 0)
        assertTrue(open, open.indexOf("openFileDescriptor(") > written)
        val isEmpty = body(source("export/ExportFile.kt"), "fun isEmpty(context: Context, uri: Uri)")
        val looked = isEmpty.indexOf(refused + "false\n")
        assertTrue(isEmpty, looked >= 0)
        assertTrue(isEmpty, isEmpty.indexOf("resolver.query(") > looked)
        assertTrue(isEmpty, isEmpty.indexOf("PickedFile.open(context, uri)") > looked)
    }

    @Test
    fun theRulesAreToldWhatTheDocumentItselfSays() {
        // The half that needs Android; the rules themselves are tested above.
        val file = source("export/ExportFile.kt")
        val open = body(file, "fun open(context: Context, uri: Uri)")
        assertTrue(
            open, "openEmpty { mode -> resolver.openFileDescriptor(uri, mode)?.let { Descriptor(it) } }" in open
        )
        // The file's own size, the file itself shortened, and a stream that
        // closes it, which is when its app is given the whole of it.
        val opened = body(file, "private class Descriptor(private val pfd: ParcelFileDescriptor) : Opened {\n")
        assertEquals(
            listOf(
                "override fun size(): Long = pfd.statSize",
                "override fun empty() = Os.ftruncate(pfd.fileDescriptor, 0L)",
                "override fun stream(): OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(pfd)",
                "override fun close() = pfd.close()"
            ),
            opened.lines().map { it.trim() }
        )
        // No size stated is not a size of 0, and a byte counts only once read.
        val isEmpty = body(file, "fun isEmpty(context: Context, uri: Uri)")
        assertTrue(isEmpty, "row.moveToFirst() && !row.isNull(size)) row.getLong(size) else null" in isEmpty)
        assertTrue(isEmpty, "firstByte = { PickedFile.open(context, uri)?.use { it.read() } }" in isEmpty)
    }
}
