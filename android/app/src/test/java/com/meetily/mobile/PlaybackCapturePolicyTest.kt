package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Meeting audio Recap plays is closed to other apps' capture of what the
 * phone plays: every AudioAttributes it builds for playback says so. Without
 * it an app holding a screen-capture session records the meeting's sound
 * even while "Hide content from screenshots" blanks its picture.
 */
class PlaybackCapturePolicyTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun sources(): File {
        val candidates = listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: run {
                fail("sources not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun count(text: String, what: String): Int = text.split(what).size - 1

    @Test
    fun everyPlaybackAttributesBuilderLimitsCaptureToTheSystem() {
        val builders = sources().walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .map { it.name to it.readText() }
            .filter { (_, text) -> "AudioAttributes.Builder()" in text }
            .toList()
        // The meeting player and the transcript check's line player, and
        // any player added after them.
        val names = builders.map { it.first }
        assertTrue(names.toString(), "MeetingPlayback.kt" in names)
        assertTrue(names.toString(), "TranscriptCheckActivity.kt" in names)
        for ((name, text) in builders) {
            assertEquals(
                name,
                count(text, "AudioAttributes.Builder()"),
                count(text, "setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_SYSTEM)")
            )
            // The method is from Android 10; minSdk is 26.
            assertTrue(name, "Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q" in text)
        }
    }
}
