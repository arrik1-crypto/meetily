package com.meetily.mobile

import com.meetily.mobile.llm.LocalLlmModels
import com.meetily.mobile.whisper.AlignerModels
import com.meetily.mobile.whisper.NemoModels
import com.meetily.mobile.whisper.WhisperModels
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which file each catalogue entry means: the SHA-256 a download is held to
 * and, on Hugging Face, the commit it is fetched from. Also what the user is
 * told about a file that is another. The speaker models' own test is
 * DiarizationModelsTest.
 */
class ModelPinsTest {

    /** One file a catalogue offers; [url] is what is fetched. */
    private class Offered(val name: String, val url: String, val sha256: String?, val revision: String?)

    private val offered: List<Offered> =
        LocalLlmModels.ALL.map { Offered(it.key, it.downloadUrl, it.sha256, it.revision) } +
            WhisperModels.ALL.map { Offered(it.key, it.url, it.sha256, it.revision) } +
            NemoModels.ALL.flatMap { m ->
                m.files.map { Offered("${m.key}/${it.name}", m.urlFor(it), it.sha256, m.revision) }
            } +
            AlignerModels.ALL.map { Offered(it.key, it.url, it.sha256, null) }

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun main(path: String): String =
        listOf("src/main", "app/src/main", "android/app/src/main").map { File(it, path) }
            .firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")

    private fun source(name: String): String = main("java/com/meetily/mobile/$name")

    private fun text(name: String): String =
        Regex("""<string name="$name">([^<]*)</string>""").find(main("res/values/strings.xml"))!!.groupValues[1]

    @Test
    fun everyFileHasItsSha256() {
        for (f in offered) {
            assertTrue("${f.name}: ${f.sha256}", Regex("[0-9a-f]{64}").matches(f.sha256.orEmpty()))
        }
    }

    @Test
    fun everyHuggingFaceFileComesFromItsPinnedCommit() {
        for (f in offered) {
            if (f.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/")) {
                // A release asset: no part of its address names a version.
                continue
            }
            assertTrue(f.url, f.url.startsWith("https://huggingface.co/"))
            assertTrue("${f.name}: ${f.revision}", Regex("[0-9a-f]{40}").matches(f.revision.orEmpty()))
            assertTrue(f.url, "/resolve/${f.revision}/" in f.url)
            assertFalse(f.url, "/main/" in f.url)
        }
    }

    @Test
    fun noTwoFilesShareASha256() {
        // One put beside the wrong name would refuse the genuine file. Ultra
        // was trained further from v3 and kept its vocabulary.
        assertEquals(
            listOf(listOf("parakeet-tdt-v3/tokens.txt", "parakeet-ultra/tokens.txt")),
            offered.groupBy { it.sha256 }.values.filter { it.size > 1 }.map { same -> same.map { it.name } }
        )
    }

    @Test
    fun whatIsFetchedIsHeldToItsPin() {
        // These two download only with a Context, so their call is read.
        for ((file, url) in listOf(
            "whisper/WhisperModels.kt" to "model.url",
            "llm/LocalLlmModels.kt" to "model.downloadUrl"
        )) {
            val calls = source(file).split("ResumableDownload.download(").drop(1).map { it.substringBefore("\n        )") }
            assertEquals(file, 1, calls.size)
            assertTrue(calls.single(), "url = $url," in calls.single())
            assertTrue(calls.single(), "expectedSha256 = model.sha256," in calls.single())
        }
    }

    /** Also by a downloader this test does not know yet. */
    @Test
    fun noDownloadGoesWithoutItsPin() {
        val main = listOf("src/main", "app/src/main", "android/app/src/main")
            .map { File(it, "java/com/meetily/mobile") }.first { it.isDirectory }
        val calls = main.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            file.readText().split("ResumableDownload.download(").drop(1)
                .map { "${file.name}: ${it.substringBefore("cancelled")}" }
        }.toList()
        assertTrue("$calls", calls.size >= 5)
        for (call in calls) {
            assertTrue(call, Regex("""\n +expectedSha256 = (model\.sha256|expectedSha256),\n""").containsMatchIn(call))
        }
    }

    @Test
    fun theServiceSaysThatAFileWasNotTheExpectedOne() {
        val run = source("ModelDownloadService.kt")
            .substringAfter("private fun runDownload(", "").substringBefore("\n    private fun ")
        val branches = run.split("} catch (e: ").drop(1)
        val caught = branches.map { it.substringBefore(")") }
        val mismatch = caught.indexOf("ModelIntegrity.MismatchException")
        assertTrue("$caught", mismatch >= 0)
        // The first handler that fits is taken: none that also fits is before it.
        val general = listOf("ModelIntegrity.IntegrityException", "IOException", "java.io.IOException", "Exception", "Throwable")
        assertTrue("$caught", caught.indexOfFirst { it in general } > mismatch)
        assertTrue(
            branches[mismatch], "error = getString(R.string.download_error_changed)" in branches[mismatch]
        )
    }

    @Test
    fun theTextFitsAPopUpAndSaysWhatToDo() {
        // Android 12 and later cut a pop-up after two lines, about 75
        // characters at the usual text size.
        for (name in listOf("download_error_changed", "diarize_model_replaced")) {
            val shown = String.format(text("model_download_failed"), text(name))
            assertTrue("${shown.length}: $shown", shown.length <= 75)
        }
        for (part in listOf("Not the file Recap expects", "Update Recap", "try again")) {
            assertTrue(part, part in text("download_error_changed"))
        }
        assertTrue("Pick the newer model" in text("diarize_model_replaced"))
    }

    /** The notification has one line for it until it is opened: that shows all of it. */
    @Test
    fun theNotificationShowsAllOfAnError() {
        val post = source("ModelDownloadService.kt")
            .substringAfter("private fun postCompletionNotification() {", "").substringBefore("\n    }\n")
        assertTrue(post, ".setContentText(error)" in post)
        assertTrue(post, ".setStyle(NotificationCompat.BigTextStyle().bigText(error))" in post)
    }
}
