package com.meetily.mobile.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Speaker attributions proposed by the LLM, held aside until the user has
 * looked at them.
 *
 * The analysis now runs in a service the user can walk away from, so its
 * result has to outlive the screen that asked for it. Suggestions are never
 * applied on arrival: manual tags win over model output everywhere else in
 * the app, and a run that finished while the user was in another app is
 * exactly when a silent rewrite would be least welcome.
 *
 * Written whole at the end of a run, so the file existing means the run
 * finished.
 */
object SpeakerSuggestions {

    private fun dir(context: Context): File =
        File(context.filesDir, "speaker-suggestions").apply { mkdirs() }

    private fun fileFor(context: Context, meetingId: String): File = fileFor(dir(context), meetingId)

    private fun fileFor(dir: File, meetingId: String): File = SafeFiles.child(dir, "$meetingId.json")

    /**
     * Identity of the transcript a set of suggestions was computed against.
     *
     * Suggestions are stored as raw segment INDICES, and an index only means
     * anything against the exact list it was derived from. Deleting a line,
     * splitting one in two, or accepting an accuracy check renumbers
     * everything after the edit — and the staged suggestions then named the
     * wrong speakers on the wrong lines, silently, at review time.
     */
    private fun fingerprint(segments: List<TranscriptSegment>): String {
        var hash = 17
        for (segment in segments) hash = hash * 31 + segment.text.hashCode()
        return "${segments.size}:$hash"
    }

    /** The anchor for [segments], for a caller staging a fresh set. */
    fun anchorFor(segments: List<TranscriptSegment>): String = fingerprint(segments)

    /** Cheap enough for the main thread: one file-exists test. */
    fun isPending(context: Context, meetingId: String): Boolean =
        fileFor(context, meetingId).exists()

    fun save(
        context: Context,
        meetingId: String,
        suggestions: List<Pair<Int, String>>,
        segments: List<TranscriptSegment> = emptyList()
    ) {
        if (suggestions.isEmpty()) {
            delete(context, meetingId)
            return
        }
        val arr = JSONArray()
        for ((line, name) in suggestions) {
            arr.put(JSONObject().put("line", line).put("speaker", name))
        }
        val obj = JSONObject()
            .put("meetingId", meetingId)
            .put("suggestions", arr)
            .put("transcript", fingerprint(segments))
        try {
            write(dir(context), meetingId, obj.toString())
        } catch (_: Exception) {
        }
    }

    /**
     * Writes [json] into [dir]; a write that fails leaves the file there
     * was, and no temporary one. A run that finishes after its meeting was
     * deleted must not leave attendee names behind for a meeting that no
     * longer exists: asked and written in one hold of the lock a deletion
     * is remembered under, as TranscriptDraft.write.
     */
    internal fun write(
        dir: File,
        meetingId: String,
        json: String,
        deleted: () -> Boolean = { MeetingStore.wasDeleted(meetingId) }
    ): Boolean = AtomicJson.exclusive {
        !deleted() && AtomicJson.write(dir, fileFor(dir, meetingId).name, json)
    }

    /** The transcript identity these suggestions were computed against. */
    fun anchorOf(context: Context, meetingId: String): String? = try {
        val file = fileFor(context, meetingId)
        if (!file.exists()) null
        else JSONObject(file.readText()).optString("transcript").takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    fun load(context: Context, meetingId: String): List<Pair<Int, String>> {
        val file = fileFor(context, meetingId)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONObject(file.readText()).optJSONArray("suggestions") ?: JSONArray()
            val out = mutableListOf<Pair<Int, String>>()
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val name = entry.optString("speaker", "")
                if (name.isNotBlank()) out.add(entry.optInt("line", -1) to name)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun delete(context: Context, meetingId: String) {
        try {
            delete(dir(context), meetingId)
        } catch (_: Exception) {
        }
    }

    /** The suggestions, and the temporary file of a save the process did not live to finish. */
    internal fun delete(dir: File, meetingId: String) {
        val file = fileFor(dir, meetingId)
        file.delete()
        File(dir, "${file.name}.tmp").delete()
    }

    /** Deletes what such saves left for any meeting; see MeetingStore.dropTempLeftovers. */
    fun dropTempLeftovers(context: Context): Int = MeetingStore.dropTempLeftovers(dir(context))

    /**
     * The suggestions still worth showing: a line that is in range and has no
     * speaker yet. Re-checked against the meeting as it stands at review
     * time, because the user may have tagged some of those lines themselves
     * while the analysis was running — and their tag wins.
     */
    fun applicable(
        suggestions: List<Pair<Int, String>>,
        segments: List<TranscriptSegment>
    ): List<Pair<Int, String>> =
        suggestions
            .distinctBy { it.first }
            .filter { (index, _) ->
                index in segments.indices && segments[index].speaker.isNullOrBlank()
            }

    /**
     * Whether the stored suggestions still refer to THIS transcript.
     *
     * Deliberately separate from [applicable], which is a pure filter and is
     * unit-tested as one. Folding the check into it meant a caller that
     * forgot the new argument silently got nothing back — the same shape of
     * quiet failure this whole change is meant to remove.
     *
     * False when the transcript has changed since the run, or when the file
     * predates anchors: in both cases the stored indices point into a
     * numbering that no longer exists, and applying them would tag the wrong
     * lines.
     */
    fun stillMatch(
        context: Context,
        meetingId: String,
        segments: List<TranscriptSegment>
    ): Boolean = anchorOf(context, meetingId) == fingerprint(segments)
}
