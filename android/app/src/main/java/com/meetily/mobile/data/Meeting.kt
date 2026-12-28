package com.meetily.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/** One word's start offset (ms) within its segment's audio chunk. */
data class WordStamp(
    val ms: Long,
    val text: String
)

/**
 * One occurrence of a calendar event, copied at the moment the user linked
 * it. [eventId] is kept for provenance only and is never re-resolved.
 *
 * There is deliberately no way to say "the series". A follow-up follows from
 * one specific earlier conversation, not from every Monday standup, so the
 * ambiguous choice simply cannot be expressed.
 */
data class FollowsEvent(
    val title: String,
    val beginMs: Long,
    val eventId: Long
)

data class TranscriptSegment(
    val timestampMs: Long,
    val text: String,
    val speaker: String? = null,
    val highlighted: Boolean = false,
    /** Acoustic diarization cluster ("Speaker N") when no name is known. */
    val clusterId: Int? = null,
    /** Offset into the meeting's audio file, for tap-to-play seek. */
    val audioMs: Long? = null,
    /** Word timings for word-level tap-to-seek; re-aligned when text is edited (WordRealign). */
    val words: List<WordStamp>? = null,
    /**
     * Where [words] came from, when known: estimated by an edit or measured
     * by "Re-time words" (WordTimes). Null is unknown: as the recogniser
     * timed them, or saved before this was recorded.
     */
    val wordTimes: WordTimes? = null
)

data class QaEntry(
    val question: String,
    val answer: String,
    /**
     * No answer came, and [answer] says why. Kept and shown under its
     * question like any other, but it is the app's own sentence: see
     * [isAnswer]. Stored when true, and ignored by versions before it. Those
     * stored the sentence alone, and reading a meeting recognises it by its
     * opening, the same in every one of them; so an answer that happens to
     * open the same way is stored with false.
     */
    val failed: Boolean = false
) {
    /**
     * Whether a model wrote [answer]. The history a follow-up question is
     * asked with takes only these: a failure sent along told the model that
     * it had already replied that way. Only these are offered for a report.
     */
    val isAnswer: Boolean get() = !failed

    companion object {
        /** How strings.xml's ask_failed opens, up to the reason. The app has it in English only. */
        const val FAILED_OPENING = "Couldn't get an answer: "
    }
}

data class ActionItem(
    val task: String,
    val owner: String? = null,
    val done: Boolean = false,
    /** When set, a reminder notification fires at this wall-clock time. */
    val remindAtMs: Long? = null
)

/** A file attached to a meeting: stored filename + original display name. */
data class Attachment(
    val file: String,
    val name: String
)

/**
 * A topical chapter within the transcript. Anchored by wall-clock start time
 * (not segment index) so transcript edits and splits can't orphan it: the
 * chapter renders above the first segment at or after [startMs].
 */
data class Chapter(
    val title: String,
    val startMs: Long
)

data class Meeting(
    val id: String,
    var title: String,
    val createdAtMs: Long,
    val segments: MutableList<TranscriptSegment> = mutableListOf(),
    var notes: String = "",
    /** Pre-enhancement notes, kept so "Enhance notes" is always revertable. */
    var notesOriginal: String = "",
    var summary: String = "",
    var attendees: MutableList<String> = mutableListOf(),
    val qa: MutableList<QaEntry> = mutableListOf(),
    var actionItems: MutableList<ActionItem> = mutableListOf(),
    var photos: MutableList<String> = mutableListOf(),
    /** Filename in AudioStore when the meeting's audio was kept. */
    var audioFile: String? = null,
    /** Free-form labels for filtering the library ("client-x", "1:1"…). */
    var tags: MutableList<String> = mutableListOf(),
    /** Detected topic chapters, ordered by startMs. */
    val chapters: MutableList<Chapter> = mutableListOf(),
    /** On-device OCR text per attached photo (filename → extracted text). */
    val photoTexts: MutableMap<String, String> = mutableMapOf(),
    /** Arbitrary file attachments (see AttachmentStore). */
    val attachmentsList: MutableList<Attachment> = mutableListOf(),
    /** Flagged for follow-up: the meeting is starred in the library list. */
    var starred: Boolean = false,
    /**
     * Key of the transcription model that produced the current segments, when
     * known. Written by imports and by the accuracy check so the second-pass
     * picker can say which model made this transcript.
     */
    var transcriptModel: String? = null,
    /**
     * Set when the transcript changed under an existing summary (an accepted
     * accuracy check), so the screen can say the summary is out of date
     * instead of silently regenerating or silently lying.
     */
    var summaryStale: Boolean = false,
    /**
     * Key of the template that produced [summary], and the engine and model
     * that wrote it ("local:<key>", "endpoint:<model>" or "extractive").
     * Written with every summary so its fixed disclaimer (AiDisclaimers)
     * follows the summary itself rather than whatever template is selected
     * now. Null for summaries saved before these fields existed.
     */
    var summaryTemplate: String? = null,
    var summaryModel: String? = null,
    /**
     * An earlier calendar event this conversation follows on from, asserted
     * by the user and never inferred.
     *
     * A DEAD SNAPSHOT, not a pointer: the calendar is read once, when the
     * link is made, and never dereferenced again. Permission revoked, event
     * deleted, event retitled, provider wiped, phone migrated — this still
     * renders, because rendering never touches a ContentResolver.
     */
    var followsEvent: FollowsEvent? = null,
    /**
     * Highlight taps from an audio-only recording, as offsets (ms) into its
     * audio. Nothing was transcribed yet to star, so the first transcript
     * stars the line each mark falls in; see HighlightMarks.
     */
    val highlightMarksMs: MutableList<Long> = mutableListOf(),
    /**
     * The spoken language ("de"), as Whisper detected it or as the user
     * pinned it for the run that made the transcript; see MeetingLanguage.
     * Null when nobody knows: meetings from before this field, the system
     * recognizer, and NeMo runs left on auto (NeMo reports no language).
     */
    var language: String? = null,
    /**
     * The transcript came from Whisper's translate task, so its text is
     * English whatever [language] says. Summaries follow the text.
     */
    var translated: Boolean = false,
    /**
     * Where an unfinished transcription stopped: the audio offset (ms) that
     * the next pass continues from, a cut the importer made at silence or
     * the start of a line accepted from an accuracy check (TranscriptResume).
     * The lines before it are final; any at or after it are made again. Null
     * when the transcript is complete, or was never made by the importer;
     * also in meetings saved before this field.
     */
    var transcriptResumeMs: Long? = null,
    /**
     * Filename in AudioStore of the clear-voice copy of [audioFile]: the
     * recording with background noise removed on the phone, for playback
     * and clips (ClearVoice). Written only once the copy is complete, and
     * playable only while it still belongs to [audioFile]
     * (ClearVoice.copyOf); the recording itself is never replaced.
     */
    var clearVoiceFile: String? = null,
    /**
     * When the active summary ([summary]) was written, 0 when unknown (saved
     * before this field), and the language its run asked for
     * (OutputLanguage.target), null when the run left it to the model or
     * nobody knows. They travel with the summary, like [summaryTemplate].
     */
    var summaryAtMs: Long = 0L,
    var summaryLanguage: String? = null,
    /**
     * Summaries made with other templates, kept so the user can switch back
     * without running a model again: at most one per template, never one
     * for the active summary's template (SummaryAlternatives). The active
     * summary stays in the top-level fields, so every reader, and an older
     * app restoring a backup, sees the one shown.
     */
    var summaries: MutableList<SavedSummary> = mutableListOf(),
    /**
     * The template key and the engine and model of the summary run that
     * wrote [actionItems]. Every run writes the items with its summary, but
     * switching the summary shown leaves the items as they are, so the items
     * keep their own record: a clinical run's drugs and doses keep the
     * clinical notice (AiDisclaimers) after a switch to plain minutes. Both
     * null for items saved before this was recorded, which the run that
     * wrote the summary shown wrote too.
     */
    var actionItemsTemplate: String? = null,
    var actionItemsModel: String? = null
) {
    /**
     * True for a copy read by MeetingStore's light listings, which leave out
     * word timings or whole fields. Such a copy is for display only:
     * MeetingStore.save refuses it, because writing it back would silently
     * strip what was never read. Not part of equality, not serialised.
     */
    var loadedPartially: Boolean = false

    /**
     * Set on the home list's copies (MeetingStore.listCards), which hold no
     * transcript, notes or summary: what the list shows of them. Null on
     * every other copy, whose own fields say it. Not part of equality, not
     * serialised, not copied by copy(), like [loadedPartially].
     */
    var listed: Listed? = null

    /** What the home list shows of a transcript, notes and summary it does not hold; see [listed]. */
    class Listed(
        val lines: Int,
        /** Distinct speaker names on the lines, as [speakerCount] counts them. */
        val speakers: Int,
        val hasNotes: Boolean,
        val hasSummary: Boolean,
        /**
         * New whenever the card is read from its file again, so a copy of
         * the meeting's text kept for searching (SearchTexts) can tell that
         * it is out of date.
         */
        val readNumber: Long,
        /** The meeting file the card was read from, in filesDir/meetings: the search reads that file. */
        val fileName: String
    )

    /** How many transcript lines it has, on a home-list copy too. */
    fun lineCount(): Int = listed?.lines ?: segments.size

    /** How many different speaker names its lines carry, on a home-list copy too. */
    fun speakerCount(): Int = listed?.speakers ?: segments.mapNotNull { it.speaker }.distinct().size

    /** Whether it has notes, on a home-list copy too. */
    fun hasNotes(): Boolean = listed?.hasNotes ?: notes.isNotBlank()

    /** Whether it has a summary, on a home-list copy too. */
    fun hasSummary(): Boolean = listed?.hasSummary ?: summary.isNotBlank()

    /** Raw transcript text, no speaker labels (used for snippets, word counts, extractive summary). */
    fun transcriptText(): String =
        segments.joinToString("\n") { it.text }

    /** Transcript with speaker labels where assigned (used for sharing and LLM summaries). */
    fun transcriptTextWithSpeakers(): String =
        segments.joinToString("\n") { seg ->
            val speaker = seg.speaker
            if (speaker.isNullOrBlank()) seg.text else "$speaker: ${seg.text}"
        }

    fun highlightedTexts(): List<String> =
        segments.filter { it.highlighted }.map { seg ->
            val speaker = seg.speaker
            if (speaker.isNullOrBlank()) seg.text else "$speaker: ${seg.text}"
        }

    fun attendeesText(): String = attendees.joinToString(", ")

    /** The language the transcript text is in, when known; see MeetingLanguage. */
    fun transcriptLanguage(): String? = MeetingLanguage.transcriptLanguage(language, translated)

    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("title", title)
        obj.put("createdAtMs", createdAtMs)
        obj.put("notes", notes)
        if (notesOriginal.isNotEmpty()) {
            obj.put("notesOriginal", notesOriginal)
        }
        obj.put("summary", summary)
        val attendeesArr = JSONArray()
        for (name in attendees) {
            attendeesArr.put(name)
        }
        obj.put("attendees", attendeesArr)
        val arr = JSONArray()
        for (seg in segments) {
            arr.put(segmentToJson(seg))
        }
        obj.put("segments", arr)
        val qaArr = JSONArray()
        for (entry in qa) {
            val q = JSONObject()
            q.put("q", entry.question)
            q.put("a", entry.answer)
            if (entry.failed || entry.answer.startsWith(QaEntry.FAILED_OPENING)) {
                q.put("failed", entry.failed)
            }
            qaArr.put(q)
        }
        obj.put("qa", qaArr)
        val actionsArr = JSONArray()
        for (item in actionItems) {
            val a = JSONObject()
            a.put("task", item.task)
            if (!item.owner.isNullOrBlank()) a.put("owner", item.owner)
            a.put("done", item.done)
            if (item.remindAtMs != null) a.put("remindAt", item.remindAtMs)
            actionsArr.put(a)
        }
        obj.put("actionItems", actionsArr)
        val photosArr = JSONArray()
        for (name in photos) {
            photosArr.put(name)
        }
        obj.put("photos", photosArr)
        if (!audioFile.isNullOrBlank()) {
            obj.put("audioFile", audioFile)
        }
        if (!clearVoiceFile.isNullOrBlank()) {
            obj.put("clearVoiceFile", clearVoiceFile)
        }
        if (tags.isNotEmpty()) {
            val tagsArr = JSONArray()
            for (tag in tags) tagsArr.put(tag)
            obj.put("tags", tagsArr)
        }
        if (chapters.isNotEmpty()) {
            val chaptersArr = JSONArray()
            for (chapter in chapters) {
                chaptersArr.put(
                    JSONObject().put("title", chapter.title).put("t", chapter.startMs)
                )
            }
            obj.put("chapters", chaptersArr)
        }
        if (photoTexts.isNotEmpty()) {
            val photoTextsObj = JSONObject()
            for ((name, text) in photoTexts) photoTextsObj.put(name, text)
            obj.put("photoTexts", photoTextsObj)
        }
        if (attachmentsList.isNotEmpty()) {
            val attachArr = JSONArray()
            for (attachment in attachmentsList) {
                attachArr.put(
                    JSONObject().put("f", attachment.file).put("n", attachment.name)
                )
            }
            obj.put("attachments", attachArr)
        }
        if (starred) {
            obj.put("starred", true)
        }
        if (!transcriptModel.isNullOrBlank()) {
            obj.put("transcriptModel", transcriptModel)
        }
        transcriptResumeMs?.let { obj.put("transcriptResumeMs", it) }
        if (summaryStale) {
            obj.put("summaryStale", true)
        }
        if (!summaryTemplate.isNullOrBlank()) {
            obj.put("summaryTemplate", summaryTemplate)
        }
        if (!summaryModel.isNullOrBlank()) {
            obj.put("summaryModel", summaryModel)
        }
        if (summaryAtMs > 0L) {
            obj.put("summaryAtMs", summaryAtMs)
        }
        if (!summaryLanguage.isNullOrBlank()) {
            obj.put("summaryLanguage", summaryLanguage)
        }
        if (summaries.isNotEmpty()) {
            obj.put("summaries", SummaryAlternatives.toJson(summaries))
        }
        if (!actionItemsTemplate.isNullOrBlank()) {
            obj.put("actionItemsTemplate", actionItemsTemplate)
        }
        if (!actionItemsModel.isNullOrBlank()) {
            obj.put("actionItemsModel", actionItemsModel)
        }
        if (highlightMarksMs.isNotEmpty()) {
            val marksArr = JSONArray()
            for (mark in highlightMarksMs) marksArr.put(mark)
            obj.put("highlightMarks", marksArr)
        }
        if (!language.isNullOrBlank()) {
            obj.put("language", language)
        }
        if (translated) {
            obj.put("translated", true)
        }
        followsEvent?.let { link ->
            obj.put(
                "followsEvent",
                JSONObject()
                    .put("title", link.title)
                    .put("beginMs", link.beginMs)
                    .put("eventId", link.eventId)
            )
        }
        return obj
    }

    companion object {
        /**
         * Segment (de)serialisation lives here rather than inline so the
         * staged second-pass transcript (TranscriptDraft) writes exactly the
         * same shape a stored meeting does.
         */
        fun segmentToJson(seg: TranscriptSegment): JSONObject {
            val s = JSONObject()
            s.put("t", seg.timestampMs)
            s.put("text", seg.text)
            if (!seg.speaker.isNullOrBlank()) {
                s.put("speaker", seg.speaker)
            }
            if (seg.highlighted) {
                s.put("highlighted", true)
            }
            if (seg.clusterId != null) {
                s.put("cluster", seg.clusterId)
            }
            if (seg.audioMs != null) {
                s.put("audioMs", seg.audioMs)
            }
            val words = seg.words
            if (!words.isNullOrEmpty()) {
                val wordsArr = JSONArray()
                for (word in words) {
                    wordsArr.put(JSONArray().put(word.ms).put(word.text))
                }
                s.put("words", wordsArr)
            }
            seg.wordTimes?.let { s.put("wordTimes", it.json) }
            return s
        }

        fun segmentFromJson(s: JSONObject): TranscriptSegment {
            val speaker = s.optString("speaker", "")
            return TranscriptSegment(
                timestampMs = s.optLong("t", 0L),
                text = s.optString("text", ""),
                speaker = speaker.ifBlank { null },
                highlighted = s.optBoolean("highlighted", false),
                clusterId = if (s.has("cluster")) s.optInt("cluster") else null,
                audioMs = if (s.has("audioMs")) s.optLong("audioMs") else null,
                words = s.optJSONArray("words")?.let { wordsArr ->
                    val out = mutableListOf<WordStamp>()
                    for (w in 0 until wordsArr.length()) {
                        val pair = wordsArr.optJSONArray(w) ?: continue
                        val text = pair.optString(1, "")
                        if (text.isNotBlank()) {
                            out.add(WordStamp(pair.optLong(0), text))
                        }
                    }
                    out.ifEmpty { null }
                },
                // Absent before it was recorded, and on every line a
                // recogniser timed: unknown. An unknown value reads the same.
                wordTimes = WordTimes.parse(s.optString("wordTimes", ""))
            )
        }

        fun parseAttendees(input: String): MutableList<String> =
            typedNames(input).distinct().toMutableList()

        private fun typedNames(input: String): List<String> =
            input.split(',', ';', '\n').map { it.trim() }.filter { it.isNotBlank() }

        /**
         * Whether a field that showed [names], as [attendeesText] writes
         * them, holds others by now. No edit: what it would be read as is
         * [names] already, or it still has what it showed. That can read
         * differently: a name with a comma in it (from a caption file) comes
         * back as two, and one that is there twice as one.
         */
        fun namesEdited(names: List<String>, field: String): Boolean =
            parseAttendees(field) != names &&
                typedNames(field) != typedNames(names.joinToString(", "))

        fun fromJson(obj: JSONObject): Meeting {
            val meeting = Meeting(
                id = obj.getString("id"),
                title = obj.optString("title", "Untitled meeting"),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                notes = obj.optString("notes", ""),
                notesOriginal = obj.optString("notesOriginal", ""),
                summary = obj.optString("summary", "")
            )
            val attendeesArr = obj.optJSONArray("attendees") ?: JSONArray()
            for (i in 0 until attendeesArr.length()) {
                val name = attendeesArr.optString(i, "")
                if (name.isNotBlank()) meeting.attendees.add(name)
            }
            val arr = obj.optJSONArray("segments") ?: JSONArray()
            for (i in 0 until arr.length()) {
                // Made already where a file is read within a limit (LightJson.parse).
                meeting.segments.add(arr.opt(i) as? TranscriptSegment ?: segmentFromJson(arr.getJSONObject(i)))
            }
            val qaArr = obj.optJSONArray("qa") ?: JSONArray()
            for (i in 0 until qaArr.length()) {
                val q = qaArr.getJSONObject(i)
                val question = q.optString("q", "")
                val answer = q.optString("a", "")
                if (question.isNotBlank()) {
                    val failed = q.optBoolean("failed", answer.startsWith(QaEntry.FAILED_OPENING))
                    meeting.qa.add(QaEntry(question, answer, failed))
                }
            }
            val actionsArr = obj.optJSONArray("actionItems") ?: JSONArray()
            for (i in 0 until actionsArr.length()) {
                val a = actionsArr.getJSONObject(i)
                val task = a.optString("task", "")
                if (task.isNotBlank()) {
                    val owner = a.optString("owner", "")
                    meeting.actionItems.add(
                        ActionItem(
                            task,
                            owner.ifBlank { null },
                            a.optBoolean("done", false),
                            if (a.has("remindAt")) a.optLong("remindAt") else null
                        )
                    )
                }
            }
            val photosArr = obj.optJSONArray("photos") ?: JSONArray()
            for (i in 0 until photosArr.length()) {
                val name = photosArr.optString(i, "")
                if (name.isNotBlank()) meeting.photos.add(name)
            }
            meeting.audioFile = obj.optString("audioFile", "").ifBlank { null }
            // Absent before clear voice existed: no copy, which is the truth.
            meeting.clearVoiceFile = obj.optString("clearVoiceFile", "").ifBlank { null }
            val tagsArr = obj.optJSONArray("tags") ?: JSONArray()
            for (i in 0 until tagsArr.length()) {
                val tag = tagsArr.optString(i, "")
                if (tag.isNotBlank()) meeting.tags.add(tag)
            }
            val chaptersArr = obj.optJSONArray("chapters") ?: JSONArray()
            for (i in 0 until chaptersArr.length()) {
                val c = chaptersArr.getJSONObject(i)
                val title = c.optString("title", "")
                if (title.isNotBlank()) {
                    meeting.chapters.add(Chapter(title, c.optLong("t", 0L)))
                }
            }
            val photoTextsObj = obj.optJSONObject("photoTexts")
            if (photoTextsObj != null) {
                for (key in photoTextsObj.keys()) {
                    // Blank is kept: it records "OCR ran and found no text",
                    // without which that photo was decoded and OCR'd again on
                    // every open of the meeting, forever.
                    meeting.photoTexts[key] = photoTextsObj.optString(key, "")
                }
            }
            val attachArr = obj.optJSONArray("attachments") ?: JSONArray()
            for (i in 0 until attachArr.length()) {
                val a = attachArr.getJSONObject(i)
                val file = a.optString("f", "")
                if (file.isNotBlank()) {
                    meeting.attachmentsList.add(
                        Attachment(file, a.optString("n", file))
                    )
                }
            }
            // Absent in meetings saved before these fields existed, which is
            // exactly the default either way.
            meeting.starred = obj.optBoolean("starred", false)
            meeting.transcriptModel = obj.optString("transcriptModel", "").ifBlank { null }
            // Absent in complete transcripts and in every meeting saved
            // before it existed; a negative value is not a place in audio.
            meeting.transcriptResumeMs = if (obj.has("transcriptResumeMs")) {
                obj.optLong("transcriptResumeMs", -1L).takeIf { it >= 0L }
            } else {
                null
            }
            meeting.summaryStale = obj.optBoolean("summaryStale", false)
            meeting.summaryTemplate = obj.optString("summaryTemplate", "").ifBlank { null }
            meeting.summaryModel = obj.optString("summaryModel", "").ifBlank { null }
            // Absent before several summaries were kept: one summary, of
            // unknown age and language, and nothing kept beside it.
            meeting.summaryAtMs = obj.optLong("summaryAtMs", 0L).coerceAtLeast(0L)
            meeting.summaryLanguage = MeetingLanguage.normalize(obj.optString("summaryLanguage", ""))
            meeting.summaries = SummaryAlternatives.fromJson(
                obj.optJSONArray("summaries"), SummaryAlternatives.active(meeting)
            )
            // Absent before the items kept their own record: the run that
            // wrote the summary shown wrote them (AiDisclaimers falls back).
            meeting.actionItemsTemplate = obj.optString("actionItemsTemplate", "").ifBlank { null }
            meeting.actionItemsModel = obj.optString("actionItemsModel", "").ifBlank { null }
            // Through normalize, so a hand-edited or future value that is
            // not a language code reads as unknown rather than reaching a
            // prompt or the engine.
            meeting.language = MeetingLanguage.normalize(obj.optString("language", ""))
            meeting.translated = obj.optBoolean("translated", false)
            val marksArr = obj.optJSONArray("highlightMarks") ?: JSONArray()
            for (i in 0 until marksArr.length()) {
                val mark = marksArr.optLong(i, -1L)
                if (mark >= 0L) meeting.highlightMarksMs.add(mark)
            }
            // opt* only, and a blank title prunes the whole link to null.
            // A throw here would not cost the link, it would cost the
            // MEETING: fromJson failures are swallowed by mapNotNull in
            // MeetingStore.list(), so the meeting would vanish with nothing
            // logged anywhere.
            obj.optJSONObject("followsEvent")?.let { link ->
                val title = link.optString("title", "")
                if (title.isNotBlank()) {
                    meeting.followsEvent = FollowsEvent(
                        title = title,
                        beginMs = link.optLong("beginMs", 0L),
                        eventId = link.optLong("eventId", 0L)
                    )
                }
            }
            return meeting
        }
    }
}
