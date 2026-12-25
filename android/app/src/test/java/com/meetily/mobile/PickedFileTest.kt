package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A photo, an attachment or a backup picked in another app is opened only as
 * a file of another app. The rule itself is tested in ImportIntakeTest; this
 * checks the places that need a Context to ask it.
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
            assertTrue(import, "PickedFile.open(this, uri)?.use" in import)
        }
        assertFalse("openInputStream(" in detail)
    }

    @Test
    fun aBackupToRestoreIsOpenedAsAnotherAppsFileEachTime() {
        val settings = source("SettingsActivity.kt")
        val launcher = settings.substringAfter("private val importBackup =").substringBefore("\n        }\n")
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
