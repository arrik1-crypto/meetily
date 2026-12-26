package com.meetily.mobile

import com.meetily.mobile.data.PickedFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A photo, an attachment or a backup picked in another app is opened only as
 * a file of another app. The rule itself is tested in ImportIntakeTest; this
 * checks the places that need a Context to ask it, and that an odd name, an
 * odd picture or an app that does not answer costs no more than that file.
 */
class PickedFileTest {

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

    private fun count(text: String, part: String): Int = text.split(part).size - 1

    /** What stands between [from] and the next [to]; both have to be there. */
    private fun between(text: String, from: String, to: String): String {
        assertTrue("$from not in:\n$text", from in text)
        val rest = text.substringAfter(from)
        assertTrue("$to not in:\n$rest", to in rest)
        return rest.substringBefore(to)
    }

    @Test
    fun theAddressIsCheckedBeforeItIsOpened() {
        val open = source("data/PickedFile.kt").substringAfter("fun open(context: Context, uri: Uri)")
        val check = open.indexOf(
            "if (ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) {"
        )
        assertTrue(open, check >= 0)
        assertTrue(open, open.indexOf("context.contentResolver.openInputStream(uri)") > check)
        assertEquals(1, count(open, "openInputStream("))
    }

    @Test
    fun theAddressIsCheckedBeforeItsAppIsAskedForAName() {
        // The opening does not check it first: both are asked at once.
        val name = source("data/PickedFile.kt").substringAfter("fun displayName(context: Context, uri: Uri)")
        val check = name.indexOf(
            "if (ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) {"
        )
        assertTrue(name, check >= 0)
        assertTrue(name, name.indexOf("context.contentResolver.query(uri, ") > check)
        assertEquals(1, count(source("data/PickedFile.kt"), ".query("))
        // What it is told is what the file is called.
        assertTrue(name, "row.getColumnIndex(OpenableColumns.DISPLAY_NAME)" in name)
        assertTrue(name, "if (name >= 0 && row.moveToFirst()) row.getString(name) else null" in name)
    }

    @Test
    fun everyPickerOfAFileToReadIsOneTestedHere() {
        // A new one has to open what it is handed through PickedFile as well.
        val pickers = sources().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.name to count(it.readText(), "ActivityResultContracts.GetContent()") }
            .filterValues { it > 0 }
        assertEquals(mapOf("MeetingDetailActivity.kt" to 2, "SettingsActivity.kt" to 1), pickers)
    }

    @Test
    fun aPickedPhotoOrAttachmentIsOpenedAsAnotherAppsFile() {
        val detail = source("MeetingDetailActivity.kt")
        assertTrue("uri?.let { picked -> whenLoaded { importPhoto(picked) } }" in detail)
        assertTrue("uri?.let { picked -> whenLoaded { importAttachment(picked) } }" in detail)
        for (header in listOf("private fun importPhoto(uri: Uri)", "private fun importAttachment(uri: Uri)")) {
            val import = body(detail, header)
            assertTrue(import, "runCopy(\n            uri = uri,\n" in import)
        }
        val copy = body(detail, "private fun runCopy(")
        assertTrue(copy, "CopyAside.copy(open = { PickedFile.open(this, uri) }, target = target)" in copy)
        assertFalse("openInputStream(" in detail)
    }

    @Test
    fun theOtherAppIsAskedForNothingOnTheMainThread() {
        val detail = source("MeetingDetailActivity.kt")
        assertFalse("contentResolver.query(" in detail)
        // The name, and with it the file, where the copy asks for it: while
        // the file is being opened (CopyAsideTest).
        assertEquals(1, count(detail, "PickedFile.displayName("))
        val attach = body(detail, "private fun importAttachment(uri: Uri)")
        val target = between(attach, "            target = {\n", "\n            },\n")
        assertTrue(target, "display = PickedFile.displayName(this, uri)" in target)
        assertTrue(target, ".ifEmpty { getString(R.string.section_files) }" in target)
        assertTrue(target, "AttachmentStore.newFile(this, m.id, display)" in target)
        // It is recorded, and shown, under that name.
        assertTrue(attach, "to.attachmentsList.add(Attachment(file.name, display))" in attach)
        val copy = body(detail, "private fun runCopy(")
        val thread = copy.indexOf("Thread {")
        assertTrue(copy, thread >= 0)
        assertTrue(copy, copy.indexOf("CopyAside.copy(") > thread)
        assertTrue(copy, copy.indexOf("runOnUiThread {") > copy.indexOf("CopyAside.copy("))
        assertFalse(copy, "target()" in copy)
    }

    @Test
    fun aCopyThePhoneHasNoRoomForSaysSo() {
        val copy = body(source("MeetingDetailActivity.kt"), "private fun runCopy(")
        assertTrue(copy, "R.string.import_no_space" in between(copy, "else if (copied.noSpace) {", "}"))
        // It names no room of its own (above), so this is what it gets.
        assertTrue(
            "meterFor: (File?) -> ImportSpace.Meter = ImportSpace::meterFor\n" in source("data/CopyAside.kt")
        )
    }

    @Test
    fun aFileIsRecordedAlsoWhenItsScreenHasGoneMeanwhile() {
        // As the screen would have, on the meeting as it is stored.
        val copy = body(source("MeetingDetailActivity.kt"), "private fun runCopy(")
        val gone = between(copy, "if (isFinishing || isDestroyed || m == null) {\n", "return@runOnUiThread")
        assertTrue(gone, "if (!store.mutate(meetingId) { record(it, file) }) file.delete()" in gone)
    }

    @Test
    fun aPhotoIsNamedWhenItIsPicked() {
        // The time in its name says when it was added (PassagePlan), and a
        // download can take minutes.
        val import = body(source("MeetingDetailActivity.kt"), "private fun importPhoto(uri: Uri)")
        val named = import.indexOf("val file = PhotoStore.newPhotoFile(this, m.id)")
        assertTrue(import, named >= 0)
        assertTrue(import, import.indexOf("runCopy(") > named)
        assertTrue(import, "target = { file }," in import)
    }

    @Test
    fun everyPictureShownIsDecodedWithinTheLimit() {
        val decode = body(source("data/PhotoStore.kt"), "fun decodeForView(")
        assertEquals(decode, 1, count(decode, "inSampleSize = "))
        assertTrue(
            decode,
            "inSampleSize = PhotoSampling.withinLimit(bounds.outWidth, bounds.outHeight, sample)" in decode
        )
        // Nothing else decodes one, and what a screen shows comes from there.
        val decoders = sources().walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "BitmapFactory.decode" in it.readText() }
            .map { it.name }.toList()
        assertEquals(listOf("PhotoStore.kt"), decoders)
        val loader = source("PhotoThumbLoader.kt")
        assertEquals(2, count(loader, "PhotoStore.decodeForView("))
        assertFalse("decodeSampled(" in loader)
    }

    @Test
    fun aPictureThereIsNoMemoryForCostsOnlyItself() {
        // An error that leaves a worker's task ends the process.
        for ((name, tasks) in listOf("data/PhotoOcr.kt" to 1, "PhotoThumbLoader.kt" to 2)) {
            val work = source(name).split("worker.execute {").drop(1).map { it.substringBefore("main.post") }
            assertEquals(name, tasks, work.size)
            for (task in work) assertTrue(task, "} catch (_: OutOfMemoryError) {" in task)
        }
    }

    @Test
    fun aPictureWhoseTagsCannotBeReadCountsAsNotTurned() {
        // Android's reader, in any version, can run out of stack over
        // damaged ones, and no worker's handler takes that.
        val readers = sources().walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "ExifInterface(" in it.readText() }
            .map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("PhotoOcr.kt", "PhotoStore.kt"), readers)
        for (name in readers) {
            assertEquals(name, 1, count(source("data/$name"), "ExifInterface("))
            val read = body(source("data/$name"), "fun rotationDegrees(file: File): Int = try {")
            assertTrue(read, "ExifInterface(file.absolutePath)" in read)
            for (thrown in listOf("Exception", "StackOverflowError")) {
                val taken = between("$read\n    }", "} catch (_: $thrown) {\n", "\n    }")
                assertEquals("$name, $thrown", "0", taken.lines().last().trim())
            }
        }
    }

    @Test
    fun aNameIsShownAsItsAppGaveIt() {
        val names = listOf(
            "Quarterly report (final).pdf",
            "\u00dcbersicht 2026.docx",
            "\u5831\u544a.pdf",
            "notes",
            "\uD83D\uDCC4 plan.md"
        )
        for (name in names) assertEquals(name, PickedFile.nameFrom("12345") { name })
    }

    @Test
    fun aNameThatHidesOrReordersTextIsCleaned() {
        assertEquals("invoice fdp.exe", PickedFile.nameFrom(null) { "invoice\u202E fdp.exe" })
        assertEquals("a b c.pdf", PickedFile.nameFrom(null) { "\ta\nb\r\n\u2028c.pdf\u0000" })
        assertEquals("report.pdf", PickedFile.nameFrom(null) { "\uFEFFrep\u200Bort.pdf\u200F" })
        // As long as its app likes: cut, with the end kept.
        val long = PickedFile.nameFrom(null) { "x".repeat(1_000_000) + ".pdf" }
        assertTrue("${long.length}", long.length <= 200)
        assertTrue(long.endsWith("x.pdf"))
    }

    @Test
    fun withNoUsableNameTheAddressGivesOne() {
        val none = listOf<() -> String?>(
            { null },
            { "" },
            { " \n\u200E " },
            { throw SecurityException("not allowed") },
            { throw IllegalStateException("no such row") },
            { throw OutOfMemoryError("a made-up size") }
        )
        for (reported in none) {
            assertEquals("report.pdf", PickedFile.nameFrom("primary:Download/report.pdf", reported))
            assertEquals("a b", PickedFile.nameFrom("a\n\u202Eb", reported))
            // Neither: the caller has a word of its own for it.
            assertEquals("", PickedFile.nameFrom(null, reported))
            assertEquals("", PickedFile.nameFrom("Download/", reported))
        }
    }

    @Test
    fun aStartAndroidRefusesDoesNotLeaveTheImportPicker() {
        val picked = between(
            source("MainActivity.kt"), "registerForActivityResult(PickImports()) { uris ->", "\n        }\n"
        )
        val guarded = between(picked, "            try {\n", "\n            } catch (_: RuntimeException) {\n")
        assertEquals(picked, 2, count(guarded, "startActivity("))
        assertEquals(picked, 2, count(picked, "startActivity("))
        val handler = picked.substringAfter("} catch (_: RuntimeException) {\n")
        assertTrue(picked, "Toast.makeText(this, R.string.import_no_audio, Toast.LENGTH_LONG).show()" in handler)
    }

    @Test
    fun aBackupToRestoreIsOpenedAsAnotherAppsFileEachTime() {
        val settings = source("SettingsActivity.kt")
        val launcher = between(settings, "private val importBackup =", "\n        }\n")
        assertTrue(launcher, "uri?.let { readBackup(it) }" in launcher)
        // To see whether it is encrypted, then after the passphrase or the
        // question about a plain zip, and then to restore it.
        for (header in listOf("private fun readBackup(", "private fun doRestore(", "private fun runRestore(")) {
            val read = body(settings, header)
            val open = read.indexOf("PickedFile.open(this, uri)?.use")
            assertTrue(read, open >= 0)
            assertTrue(read, read.indexOf("?: throw RuntimeException(getString(R.string.platform_error_read_failed))") > open)
        }
        assertFalse("openInputStream(" in settings)
    }
}
