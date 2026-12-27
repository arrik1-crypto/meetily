package com.meetily.mobile.export

import android.content.Context
import com.meetily.mobile.data.SafeFiles
import java.io.File

/**
 * The file a long meeting is shared as (MeetingDetailActivity.shareMeeting):
 * the whole meeting as text, title, attendees, summary, notes and the
 * transcript with speakers, in cache/shares, which the FileProvider serves
 * as its "shares" path.
 *
 * Only the share target needs it, and only while it reads the link, so it
 * does not stay: every share the app starts first deletes every earlier
 * one ([clearAll], and [write] for this one), Delete permanently and Remove
 * a passage delete the meeting's ([deleteFor], from MeetingAssets.deleteAll
 * and PassageService, with or without audio), and the app's start-up
 * deletes any older than [MAX_AGE_MS] ([sweep]). That is what the privacy
 * policy promises. Left alone, Android trims the cache only when storage
 * runs low, so a deleted meeting's transcript stayed on the phone; and
 * with only a share that went as a file clearing it, a text, clip or audio
 * share left it there.
 *
 * Each share sits in a folder named after the meeting's id, so it can be
 * found again; the file keeps the title-based name the receiving app shows.
 */
object MeetingShareFile {

    /** Under the cache directory; file_paths.xml's cache-path "shares". */
    const val DIR = "shares"

    /**
     * The longest text a share hands over as text. A longer meeting goes as
     * a file; for a digest or a list of action items the screen says that it
     * is too long. Android passes the text on twice, and above about 130,000
     * characters the list of apps may not open, without an error; only above
     * about 260,000 does startActivity fail. Recent Android versions cut a
     * selected text they share to this length too.
     */
    const val MAX_TEXT_CHARS = 100_000

    /** How long a share is left for its target to read at most. */
    const val MAX_AGE_MS = 60L * 60L * 1000L

    fun dir(context: Context): File = File(context.cacheDir, DIR)

    /** Writes [text] for meeting [meetingId] titled [title]; earlier shares go first. */
    fun write(context: Context, meetingId: String, title: String, text: String): File =
        write(dir(context), meetingId, title, text)

    fun write(root: File, meetingId: String, title: String, text: String): File {
        clearAll(root)
        val folder = File(root, folderName(meetingId))
        folder.mkdirs()
        return File(folder, fileName(title)).apply { writeText(text) }
    }

    /**
     * Deletes every share left. Called as any share starts (meeting, action
     * items, audio, clip, digest, selected text, reports): one that goes as
     * text, audio or a clip writes no file, so would not clear it itself.
     * Never fails the share it comes before.
     */
    fun clearAll(context: Context) {
        try {
            clearAll(dir(context))
        } catch (_: Exception) {
        }
    }

    fun clearAll(root: File) {
        root.listFiles()?.forEach { it.deleteRecursively() }
    }

    /** Deletes meeting [meetingId]'s share, if one is left. */
    fun deleteFor(context: Context, meetingId: String) = deleteFor(dir(context), meetingId)

    fun deleteFor(root: File, meetingId: String) {
        if (!SafeFiles.isPlainName(meetingId)) return
        val folder = File(root, meetingId)
        if (folder.exists()) folder.deleteRecursively()
    }

    /** Deletes every share older than [MAX_AGE_MS], those of earlier versions too. */
    fun sweep(context: Context, nowMs: Long = System.currentTimeMillis()) = sweep(dir(context), nowMs)

    fun sweep(root: File, nowMs: Long) {
        val entries = root.listFiles() ?: return
        for (entry in entries) {
            if (isStale(entry.lastModified(), nowMs)) entry.deleteRecursively()
        }
    }

    /**
     * True when a share written at [modifiedMs] is past its time at [nowMs].
     * An unknown time (0) is, and so is one far in the future, which only a
     * clock set back since can give.
     */
    fun isStale(modifiedMs: Long, nowMs: Long): Boolean =
        modifiedMs <= 0L || nowMs - modifiedMs >= MAX_AGE_MS || modifiedMs - nowMs >= MAX_AGE_MS

    /**
     * The file's name, from the meeting's title, as the receiving app shows
     * it. Letters, combining marks and digits of any script stay, as in the
     * export names (MeetingExporter.suggestedFileName), and every other run
     * becomes one underscore; `\w` kept only A-Z, so a title in Cyrillic,
     * Greek or CJK was shared as "_.txt". The cut never splits a character.
     */
    fun fileName(title: String): String {
        val cut = if (title.length > MAX_TITLE && Character.isHighSurrogate(title[MAX_TITLE - 1])) {
            MAX_TITLE - 1
        } else {
            MAX_TITLE
        }
        val safe = title.take(cut).replace(NOT_IN_NAME, "_")
        // Nothing but separators left (emoji, punctuation): the fallback.
        return (if (safe.trim('_', '-').isEmpty()) "meeting" else safe) + ".txt"
    }

    /** Title characters kept in [fileName]. */
    private const val MAX_TITLE = 60

    private val NOT_IN_NAME = Regex("[^\\p{L}\\p{M}\\p{N}_-]+")

    private fun folderName(meetingId: String): String =
        if (SafeFiles.isPlainName(meetingId)) meetingId else "meeting"
}
