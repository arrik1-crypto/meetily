package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What TranscriptCheckActivity does once a check is applied: "Delete the
 * recording?" (UnkeptAudio), then "Generate them again?", then the meeting,
 * which is built from what is stored by then. Neither question is lost or
 * asked twice when the screen is rotated, or when Android ends its process.
 */
class AfterApplyTest {

    /** Unit tests run from the module directory; the others are fallbacks. The code alone, on one line. */
    private val screen: String by lazy {
        val path = "src/main/java/com/meetily/mobile/TranscriptCheckActivity.kt"
        listOf(path, "app/$path", "android/app/$path").map(::File).first { it.isFile }.readText()
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().joinToString(" ") { it.substringBefore("// ").trim() }
            .replace(Regex(" +"), " ")
    }

    /** The code from [header] up to [next], the function after it. */
    private fun function(header: String, next: String): String {
        assertEquals(header, 2, screen.split(header).size)
        assertTrue(next, next in screen.substringAfter(header))
        return screen.substringAfter(header).substringBefore(next)
    }

    /** [parts] stand in [code], in this order. */
    private fun assertInOrder(code: String, vararg parts: String) {
        var from = 0
        for (part in parts) {
            val at = code.indexOf(part, from)
            assertTrue("\"$part\" is not in, or not after the one before it: $code", at >= 0)
            from = at + part.length
        }
    }

    private fun count(call: String): Int = screen.split(call).size - 1

    @Test
    fun theRecordingComesFirstThenTheSummaryAndTheMeetingLast() {
        assertEquals(AfterApply.RECORDING, AfterApply.next(asksRecording = true, hasSummary = true))
        assertEquals(AfterApply.RECORDING, AfterApply.next(asksRecording = true, hasSummary = false))
        // Answered, or nothing to ask: what comes after it, never it again.
        assertEquals(AfterApply.SUMMARY, AfterApply.next(asksRecording = false, hasSummary = true))
        assertEquals(AfterApply.MEETING, AfterApply.next(asksRecording = false, hasSummary = false))
    }

    @Test
    fun everyAppliedCheckTakesTheseSteps() {
        val applied = function("private fun onApplied(outcome: Applied) {", "private fun goOn(")
        assertInOrder(
            applied, "is Applied.Done -> { meeting = outcome.meeting " +
                "goOn(outcome.meeting, UnkeptAudio.asksAbout(this, outcome.meeting)) }"
        )
        assertEquals(
            " askingRecording = false when (AfterApply.next(asksRecording, m.summary.isNotBlank())) { " +
                "AfterApply.RECORDING -> askAboutRecording(m) AfterApply.SUMMARY -> offerRegenerate(m) " +
                "AfterApply.MEETING -> openMeeting(m.id) } } ",
            function("private fun goOn(m: Meeting, asksRecording: Boolean) {", "private class ApplyJob(")
        )
        // No step is taken past it: each function, its call there, and for
        // the summary the question asked again after a rotation and its
        // three answers.
        assertEquals(2, count("askAboutRecording("))
        assertEquals(3, count("offerRegenerate("))
        assertEquals(5, count("openMeeting("))
        // A check that was not applied, or was thrown away, asks nothing.
        assertFalse("asksAbout" in function("private fun discardDraft() {", "private fun playFrom("))
        assertEquals(2, count("UnkeptAudio.asksAbout("))
    }

    @Test
    fun eachAnswerIsTakenAsItIsMeant() {
        val asked = function("private fun askAboutRecording(m: Meeting) {", "private fun deleteRecording(")
        assertInOrder(
            asked,
            // Nothing of the check is left behind it to tap.
            "askingRecording = true verdictPanel.visibility = View.GONE reviewPanel.visibility = View.GONE",
            "val bytes = AudioStore.bytesWithCopy(this, name)",
            // Which meeting: nothing else on the screen says so.
            "val title = com.meetily.mobile.data.LibraryCards.shortTitle(m.title)",
            "val day = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.createdAtMs))",
            "getString(R.string.check_delete_audio_body, title, day)",
            "R.string.storage_remove_audio_message, Formatter.formatShortFileSize(this, bytes)",
            "if (bytes > AudioStore.fileFor(this, name).length()) {",
            "message += \"\\n\\n\" + resources.getQuantityString(R.plurals.clearvoice_remove_audio_note, 1, 1)",
            ".setTitle(R.string.check_delete_audio_title)", ".setMessage(message)",
            "setPositiveButton(R.string.check_delete_audio_confirm) { _, _ -> deleteRecording(m.id) }",
            "setNegativeButton(R.string.check_delete_audio_keep) { _, _ -> UnkeptAudio.unmark(this, m.id) " +
                "goOn(m, asksRecording = false) }",
            // Back, or a tap beside it: on, with nothing noted.
            ".setOnCancelListener { goOn(m, asksRecording = false) }",
            // A meeting is behind it, and "Hide content from screenshots" covers it.
            ".showSecure()"
        )
        assertFalse("setCancelable" in asked)
        // Told apart by their words alone: one deletes, the other keeps.
        val path = "src/main/res/values/strings.xml"
        val texts = listOf(path, "app/$path", "android/app/$path").map(::File).first { it.isFile }.readText()
        assertTrue("<string name=\"check_delete_audio_title\">Delete the recording?</string>" in texts)
        assertTrue("<string name=\"check_delete_audio_confirm\">Delete recording</string>" in texts)
        assertTrue("<string name=\"check_delete_audio_keep\">Keep it</string>" in texts)
        // Which meeting it is, and what goes with the recording for good.
        val body = texts.substringAfter("<string name=\"check_delete_audio_body\">").substringBefore("</string>")
        assertTrue(body, "the recording of “%1\$s” (%2\$s) was to stay only until" in body)
        assertTrue(body, body.endsWith("Anything you left out can\\'t be brought back without the recording."))
    }

    @Test
    fun theRecordingIsGoneBeforeTheNextStep() {
        assertInOrder(
            function("private fun deleteRecording(id: String) {", "private fun offerRegenerate("),
            "if (applying) return",
            "askingRecording = false",
            // The screen's own player lets go of the file first.
            "releasePlayer()",
            // The bar shows, the buttons are off and Back is held.
            "setApplying(true)",
            "val job = ApplyJob(deletes = true) job.listener = applyListener applyJobs[id] = job",
            "Thread {",
            "try { UnkeptAudio.delete(app, id) } catch (_: Throwable) { UnkeptAudio.Removal.NOT_SAVED }",
            "mainHandler.post { job.complete(id, Applied.Recording(removal)) }"
        )
        assertInOrder(
            function("private fun setApplying(on: Boolean) {", "private fun compare("),
            "applying = on", "applyBackGuard.isEnabled = on",
            "loading.visibility = if (on) View.VISIBLE else View.GONE", "setButtonsEnabled(!on)"
        )
        assertInOrder(
            function("private val applyBackGuard = object : OnBackPressedCallback(false) {", "private var askingRecording"),
            "if (deletes) R.string.check_delete_audio_wait else R.string.check_applying_wait"
        )
        // What became of it is said, and then it goes on without the question.
        assertInOrder(
            function("private fun onApplied(outcome: Applied) {", "private fun goOn("),
            "setApplying(false)",
            "is Applied.Recording -> {",
            "UnkeptAudio.Removal.REMOVED -> R.string.storage_audio_removed",
            "UnkeptAudio.Removal.NEEDED -> R.string.check_delete_audio_later",
            "UnkeptAudio.Removal.NOT_SAVED -> R.string.check_delete_audio_not_yet",
            "UnkeptAudio.Removal.KEPT -> R.string.check_delete_audio_kept",
            "UnkeptAudio.Removal.GONE -> R.string.storage_audio_already_gone",
            "Toast.makeText(this, message, Toast.LENGTH_LONG).show()",
            "if (m == null) finish() else goOn(m, asksRecording = false)"
        )
    }

    /**
     * Part-way before, and with the check's draft: either would hold the
     * recording back. The first still does when nothing was taken of what
     * the check heard past where the first pass stopped: the transcript
     * stops there as before, and the rest is only in the recording.
     */
    @Test
    fun anAppliedCheckLeavesNothingElseThatNeedsTheRecording() {
        assertInOrder(
            function("private fun buildMerge(", "private fun askAboutRecording("),
            "TranscriptReconcile.merge(",
            "resumeMs = fresh.transcriptResumeMs?.let { stoppedAt -> TranscriptReconcile.resumeAfter( " +
                "fresh.segments.toList(), pending.segments, liveBlocks, accepted, " +
                "stoppedAt, fresh.createdAtMs ) } )"
        )
        assertEquals(3, count("transcriptResumeMs"))
        assertInOrder(
            function("private fun applyOnWorker(", "private sealed interface Built {"),
            "onDisk.transcriptResumeMs = onDisk.transcriptResumeMs?.let { built.resumeMs }",
            "if (!store.save(onDisk)) return@exclusive Applied.SaveFailed",
            "if (committed is Applied.Done) TranscriptDraft.delete(this, meetingId)"
        )
        // The meeting's page is built anew: the one beneath still has the recording.
        val opened = function("private fun openMeeting(", "private fun discardDraft(")
        assertTrue("FLAG_ACTIVITY_CLEAR_TOP" in opened)
        assertFalse("SINGLE_TOP" in opened)
    }

    @Test
    fun aScreenThatIsMadeAgainGoesOnWhereItWas() {
        assertInOrder(
            function("override fun onSaveInstanceState(outState: Bundle) {", "companion object {"),
            "outState.putBoolean(STATE_OFFER_REGENERATE, offeringRegenerate || askRegenerate)",
            "outState.putBoolean(STATE_PAST_APPLY, applying || askingRecording || pastApply)"
        )
        assertInOrder(
            function("override fun onCreate(savedInstanceState: Bundle?) {", "private fun onRead("),
            "askRegenerate = savedInstanceState.getBoolean(STATE_OFFER_REGENERATE, false)",
            "pastApply = savedInstanceState.getBoolean(STATE_PAST_APPLY, false)",
            "if (applyJobs.containsKey(id)) applyBackGuard.isEnabled = true"
        )
        // The summary's question first: the recording's was answered by then.
        // A job of the screen before it is joined, not started over. With
        // neither, the stored meeting and its marks say what comes next.
        assertInOrder(
            function("private fun onRead(loaded: Meeting?, pending: TranscriptDraft.Draft?) {", "private fun attachJob("),
            "if (loaded != null && askAgain) {", "offerRegenerate(loaded) return }",
            "val job = meetingId?.let { applyJobs[it] }",
            "val applied = pastApply && pending == null && job == null pastApply = false",
            "if (loaded != null && applied) { meeting = loaded loading.visibility = View.GONE " +
                "goOn(loaded, UnkeptAudio.asksAbout(this, loaded)) return }",
            "R.string.check_nothing_to_review",
            "if (job != null) attachJob(job)",
            "!offeringRegenerate && !askingRecording) { compare(loaded, pending)"
        )
        // Taken down with the screen, which is no answer.
        assertInOrder(
            function("override fun onDestroy() {", "private inner class DiffAdapter"),
            "regenerateDialog?.dismiss()", "recordingDialog?.dismiss()", "job.listener = null"
        )
    }
}
