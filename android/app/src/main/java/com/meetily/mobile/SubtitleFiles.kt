package com.meetily.mobile

import android.content.Context
import android.net.Uri
import com.meetily.mobile.data.ForeignSource
import com.meetily.mobile.data.ImportBatch
import com.meetily.mobile.data.ImportIntake
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.SubtitleImport
import com.meetily.mobile.whisper.MediaOpen
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Turns a WebVTT or SRT caption file (a Zoom or Teams transcript) into a
 * meeting of its own: the captions are its transcript, and it has no audio,
 * so there is nothing to play, transcribe again or check. SubtitleImport
 * does the reading; this reads the file and saves the meeting.
 */
object SubtitleFiles {

    sealed class Outcome {
        /**
         * [skipped]: caption blocks whose timings could not be read.
         * [bytes] and [lines]: the file's size, counted against what one
         * launch may add together (ImportBatch.MAX_CAPTION_BYTES and
         * MAX_CAPTION_LINES).
         */
        class Imported(
            val meetingId: String,
            val title: String,
            val skipped: Int,
            val bytes: Long,
            val lines: Int
        ) : Outcome()

        /** [reason] says why, for the user. Nothing was saved. */
        class Failed(val reason: String) : Outcome()

        /** More than this launch may still add; nothing was saved. */
        object OverBatchLimit : Outcome()

        /** Cancel came while it was read; nothing was saved. */
        object Cancelled : Outcome()

        /** The app that has the file stopped answering; nothing was saved. */
        object Silent : Outcome()
    }

    /**
     * Reads [uri] (named [fileName]) and saves it as a new meeting. Blocking.
     * [maxBytes] and [maxLines] are what the launch still has room for
     * (ImportBatch.captionAllowance); a file over either, but not over what
     * a file may have by itself, is [Outcome.OverBatchLimit]. [cancelled] is
     * asked while the file is read and parsed, and once more before the
     * meeting is saved.
     *
     * Everything done with the file happens inside ImportIntake.guarded: it
     * is someone else's, and whatever handling it throws, running out of
     * memory included, the answer is that it could not be read.
     */
    fun import(
        context: Context,
        uri: Uri,
        fileName: String,
        maxBytes: Long = SubtitleImport.MAX_BYTES.toLong(),
        maxLines: Int = SubtitleImport.MAX_LINES,
        cancelled: () -> Boolean = { false }
    ): Outcome {
        val app = context.applicationContext
        val unreadable = Outcome.Failed(app.getString(R.string.import_sub_unreadable))
        return ImportIntake.guarded<Outcome>(unreadable) {
            importFile(app, uri, fileName, maxBytes, maxLines, cancelled) ?: unreadable
        }
    }

    /** [import]'s work; null when the file cannot be opened. */
    private fun importFile(
        app: Context,
        uri: Uri,
        fileName: String,
        maxBytes: Long,
        maxLines: Int,
        cancelled: () -> Boolean
    ): Outcome? {
        // A file another app's provider serves, and nothing else.
        if (MediaOpen.sourceOf(uri.scheme, uri.path, emptyList()) != MediaOpen.Source.CONTENT) {
            return null
        }
        // Read up to what a file may have by itself, not only to what the
        // launch has room for: one over that is too large, and is not to be
        // added again on its own (SubtitleImport.parse tells them apart).
        val bytes = read(app, uri, SubtitleImport.MAX_BYTES.toLong(), cancelled) ?: return null
        if (bytes === CANCELLED) return Outcome.Cancelled
        if (bytes === SILENT) return Outcome.Silent
        if (bytes === TOO_LARGE) return Outcome.Failed(reasonFor(app, SubtitleImport.Problem.TOO_LARGE))
        return when (val parsed = SubtitleImport.parse(bytes, maxLines, maxBytes, cancelled)) {
            is SubtitleImport.Result.Cancelled -> Outcome.Cancelled
            is SubtitleImport.Result.OverAllowance -> Outcome.OverBatchLimit
            is SubtitleImport.Result.Failed -> Outcome.Failed(reasonFor(app, parsed.problem))
            is SubtitleImport.Result.Ok -> {
                val meeting = SubtitleImport.toMeeting(
                    UUID.randomUUID().toString(),
                    ImportBatch.titleFor(fileName),
                    parsed.cues,
                    System.currentTimeMillis()
                )
                if (cancelled()) return Outcome.Cancelled
                if (MeetingStore(app).save(meeting)) {
                    Outcome.Imported(
                        meeting.id, meeting.title, parsed.skipped, bytes.size.toLong(), parsed.lines
                    )
                } else {
                    Outcome.Failed(app.getString(R.string.import_sub_save_failed))
                }
            }
        }
    }

    fun reasonFor(context: Context, problem: SubtitleImport.Problem): String =
        context.getString(
            when (problem) {
                SubtitleImport.Problem.EMPTY -> R.string.import_sub_empty
                SubtitleImport.Problem.NOT_CAPTIONS -> R.string.import_sub_not_captions
                SubtitleImport.Problem.NO_CUES -> R.string.import_sub_no_cues
                SubtitleImport.Problem.TOO_LARGE -> R.string.import_sub_too_large
            }
        )

    /** Stands for a file over the limit it was read with; never parsed. */
    private val TOO_LARGE = ByteArray(0)

    /** Stands for a read that Cancel ended; told apart by identity, like [TOO_LARGE]. */
    private val CANCELLED = ByteArray(0)

    /** Stands for a read whose app stopped answering, likewise. */
    private val SILENT = ByteArray(0)

    /**
     * The file's bytes; [TOO_LARGE] once there are more than [limit];
     * [CANCELLED] when [cancelled] turned true, without waiting for the app
     * that has the file (ForeignSource); [SILENT] when that app stopped
     * answering; null when the file cannot be opened or read.
     */
    private fun read(app: Context, uri: Uri, limit: Long, cancelled: () -> Boolean): ByteArray? {
        val end = ForeignSource.shared.run(cancelled) { step ->
            MediaOpen.stream(app, uri, step).use {
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = it.stream.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) return@run TOO_LARGE
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        }
        return when (end) {
            is ForeignSource.End.Done -> end.value
            ForeignSource.End.Cancelled -> CANCELLED
            ForeignSource.End.Silent -> SILENT
            is ForeignSource.End.Failed -> null
        }
    }
}
