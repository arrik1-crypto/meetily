package com.meetily.mobile.data

import android.content.Context
import com.meetily.mobile.security.BackupCrypto
import com.meetily.mobile.whisper.VoiceProfileStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whole-library backup: a single .zip containing every meeting JSON and every
 * photo. Import merges into the current library. A meeting that is on this
 * phone too is replaced by the backup's copy only when the user said so
 * ([import]'s replaceExisting, asked with what [inspect] found); otherwise
 * the phone's copy stays as it is, with its files ([PhoneCopies]).
 * Settings — which can hold LLM API keys — are deliberately excluded.
 *
 * A backup file is not trusted, whoever is said to have made it. A restore
 * writes a recording, photo or attachment only for a meeting it restores,
 * holds every entry to a size and the whole of it to the phone's free
 * space, and leaves nothing behind that no meeting refers to ([Restore]).
 *
 * Recently deleted (MeetingTrash) is neither backed up nor changed by a
 * restore: its meetings and the files they name are left out of a backup,
 * and a backup's copy of a meeting that is there now is not restored, so a
 * restore never brings back or overwrites something the user deleted.
 * They can restore it from Recently deleted ([Restored.leftInTrash]).
 *
 * Backups can optionally be passphrase-encrypted ([exportEncrypted]); import
 * sniffs the header and handles both formats.
 */
object BackupManager {

    private const val MEETINGS = "meetings/"
    private const val PHOTOS = "photos/"
    private const val AUDIO = "audio/"
    private const val ATTACHMENTS = "attachments/"
    // Banked voiceprint audio: lets restored profiles roll over to a new
    // speaker model on the destination device.
    private const val VOICE_AUDIO = "voiceprint-audio/"

    private const val VOICES = "voice_profiles.json"

    /**
     * Writes the backup to [out], which the caller closes.
     *
     * The archive is finished (closed) only once everything is in it.
     * Closing writes the zip's central directory and, in an encrypted
     * backup, the frame marked last, which is what makes a file read as a
     * whole backup. An export that fails part-way therefore throws without
     * closing it: an encrypted file then fails to restore as truncated, and
     * the caller deletes what was written (SettingsActivity.writeBackup).
     */
    fun export(context: Context, out: OutputStream) {
        // Files only deleted meetings name (their own JSON is not in
        // filesDir/meetings at all).
        val deleted = MeetingTrash(context).held()
        // Buffered: the deflater hands its output on in 512-byte pieces, and
        // unbuffered each one was its own write into the document provider.
        val zip = ZipOutputStream(BufferedOutputStream(out, IO_BUFFER))
        addDir(zip, File(context.filesDir, "meetings"), MEETINGS) { it.endsWith(".json") }
        // Audio and photos are already compressed; deflating them again
        // costs a lot of CPU for no size. Still DEFLATED entries (just
        // stored-level), so readers need nothing new and nothing has to
        // be read twice to precompute a CRC.
        zip.setLevel(Deflater.NO_COMPRESSION)
        addDir(zip, File(context.filesDir, "photos"), PHOTOS) { it !in deleted.photos }
        addDir(zip, File(context.filesDir, "audio"), AUDIO) {
            backsUpAudio(it) && it !in deleted.audio
        }
        addDir(zip, File(context.filesDir, "attachments"), ATTACHMENTS) { it !in deleted.attachments }
        addDir(zip, File(context.filesDir, "voiceprint-audio"), VOICE_AUDIO) { true }
        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
        val voices = File(context.filesDir, VOICES)
        if (voices.isFile) addFile(zip, voices, VOICES)
        zip.close()
    }

    /**
     * Whether the audio folder's file [name] goes into a backup.
     *
     * Not the clear-voice copies (ClearVoice): each is made again from its
     * recording, which is in the backup, and would add about 29 MB an hour
     * to it. A restored meeting that names one plays its recording until
     * the copy is made again.
     *
     * Not an import waiting in the queue, staged as "queued-<id>.<ext>"
     * (ImportQueue): the job that names it is not in the backup, so restored
     * it would be audio nothing refers to, and the import renames it away
     * when it starts, maybe while a backup is reading the folder.
     *
     * Not a file still being written for an import, named with
     * VideoAudio.EXTRACT_PREFIX: a video's sound being remuxed, or a file
     * being copied for the queue (ImportQueue.stage). Nothing names it yet,
     * and it is incomplete.
     */
    internal fun backsUpAudio(name: String): Boolean =
        !ClearVoice.isCopyName(name) && !name.startsWith(STAGED_IMPORT_PREFIX) &&
            !name.startsWith(com.meetily.mobile.whisper.VideoAudio.EXTRACT_PREFIX)

    /** [export], AES-256-GCM-encrypted under [passphrase]. */
    fun exportEncrypted(context: Context, out: OutputStream, passphrase: CharArray) {
        export(context, BackupCrypto.encryptingStream(passphrase, out))
    }

    /** True when the stream at [uri]-like [input] starts with the encrypted-backup magic. */
    fun sniffEncrypted(input: InputStream): Boolean {
        val header = ByteArray(BackupCrypto.MAGIC.size)
        var got = 0
        while (got < header.size) {
            val n = input.read(header, got, header.size - got)
            if (n < 0) break
            got += n
        }
        return got == header.size && BackupCrypto.isEncryptedHeader(header)
    }

    /**
     * What a restore actually did.
     *
     * [skipped] is not noise: an entry is skipped when it would not parse,
     * was larger than an entry of its kind can be, named a file that another
     * meeting on this phone names or more files than a meeting has, came a
     * second time, or could not be moved into place. Saying "restored 12"
     * while silently dropping 3 is how a user comes to trust a backup that
     * is not whole.
     */
    data class Restored(
        val meetings: Int,
        val skipped: Int,
        /**
         * Meetings of the backup that are in Recently deleted here, and were
         * left there with their files rather than restored over.
         */
        val leftInTrash: Int = 0,
        /**
         * Meetings of the backup that are on this phone too, and were kept
         * as they are here with their files (no replaceExisting).
         */
        val keptOnPhone: Int = 0,
        /**
         * Voice profiles of the backup added to this phone's, which name
         * speakers in later meetings (VoiceProfileStore.mergeRestored).
         */
        val voiceProfiles: Int = 0
    )

    /**
     * What [inspect] found in a backup before anything is written: what the
     * user is asked about, and what [import] then holds the file to.
     */
    data class Found(
        /**
         * Passphrase-protected. False for a plain zip, which anyone could
         * have made or changed, so the user is always asked before one is
         * restored (SettingsActivity).
         */
        val encrypted: Boolean,
        /** Meeting entries. */
        val meetings: Int,
        /** Entries for recordings, photos, attachments and banked voice audio. */
        val files: Int,
        /**
         * Ids of the backup's meetings that are on this phone now: what a
         * restore with replaceExisting writes over, and all it writes over.
         */
        val onPhone: Set<String>
    )

    /** The phone is too close to full for the restore to go on ([SpaceBudget]). */
    class OutOfSpaceException : IOException("Not enough free space to finish the restore.")

    /** More entries than any backup holds ([MAX_ENTRIES]). */
    class TooManyEntriesException : IOException("This file holds too many items to be a backup.")

    /** The file read for [import] is not the kind of file [inspect] read. */
    class ChangedException : IOException("The backup file changed while it was being read.")

    /**
     * Restores meetings + photos + audio from a backup, plain or encrypted.
     * Throws [BackupCrypto.WrongPassphraseException] for a bad passphrase, and
     * IllegalStateException when the backup is encrypted but no passphrase was
     * supplied.
     *
     * A meeting that is on this phone too is replaced by the backup's copy,
     * with the files that copy names, only when [replaceExisting] is true.
     * Otherwise the phone's copy and its files are left as they are: edits
     * made since the backup (notes, summaries, ticks, renames, transcript
     * fixes) would be lost for good, and a restore is often run only to get
     * back one meeting. The user chooses (SettingsActivity).
     *
     * [agreed] is what [inspect] found in the same file, and so what the
     * user was asked about. The file is read a second time here, and a
     * document provider need not hand over the same bytes twice, so nothing
     * the user agreed to is taken from this read: a file that was encrypted
     * then and is a plain zip now is refused ([ChangedException]) before
     * anything is written, and [replaceExisting] reaches only the meetings
     * counted then. Any other meeting on this phone is kept, whatever this
     * read holds.
     *
     * Throws [OutOfSpaceException] when the phone runs short of space and
     * [TooManyEntriesException] past [MAX_ENTRIES]. The meetings restored
     * before that stay, with those of their files that had been read; see
     * [Restore] for what is written and what never is.
     *
     * One restore at a time: each clears the staging directory at its
     * start, which is the other's work in progress, so a second one waits.
     * Counted from before it waits to after its last file ([isRestoring]).
     */
    fun import(
        context: Context,
        input: InputStream,
        passphrase: CharArray?,
        agreed: Found,
        replaceExisting: Boolean = false
    ): Restored = whileRestoring { importLocked(context, input, passphrase, agreed, replaceExisting) }

    private fun importLocked(
        context: Context,
        input: InputStream,
        passphrase: CharArray?,
        agreed: Found,
        replaceExisting: Boolean
    ): Restored = synchronized(RESTORE_LOCK) {
        val filesDir = context.filesDir
        // What an earlier restore left when its process died goes before
        // anything else, even if this file then turns out to be unreadable.
        clearStaging(filesDir)
        val zip = agreedArchive(input, passphrase, agreed)
        // Recently deleted is left as it is; see the class comment.
        val trash = MeetingTrash(context).restoreGuard()
        // A restored meeting's reminders that are already due are not posted
        // (Reminders.markRestored). Marked before the meeting's file lands,
        // so a re-arm pass running beside the restore finds the mark with
        // the meeting, and once more when the restore ends, however it
        // ends, for the reminders that fell due while it ran
        // (Reminders.restoreEnded). Each mark is one line added to a file,
        // so marking costs the same for every meeting of a large restore.
        val reminding = ArrayList<String>()
        val restore = Restore(
            filesDir = filesDir,
            replace = if (replaceExisting) agreed.onPhone else emptySet(),
            trash = trash,
            usableSpace = { filesDir.usableSpace },
            beforeMove = { meeting ->
                if (meeting.actionItems.any { it.remindAtMs != null }) {
                    com.meetily.mobile.reminders.Reminders.markRestored(context, listOf(meeting.id))
                    reminding.add(meeting.id)
                }
            },
            // Restore used to rename the archive's list straight over the
            // live file, destroying every voiceprint enrolled on THIS phone,
            // and a voiceprint cannot be recovered from anything else on
            // disk. The merge (device wins on a name) lives in the store,
            // under its lock.
            mergeVoices = { profiles, audio -> VoiceProfileStore.mergeRestored(context, profiles, audio) }
        )
        try {
            restore.run(zip)
        } finally {
            runCatching {
                com.meetily.mobile.reminders.Reminders.restoreEnded(context, reminding)
            }
        }
        Restored(
            restore.restored, restore.skipped, trash.leftInTrash, restore.keptOnPhone, restore.voiceProfiles
        )
    }

    /** Restores under way or waiting for [RESTORE_LOCK]; see [isRestoring]. */
    private val restoring = java.util.concurrent.atomic.AtomicInteger(0)

    /** Restores begun in this process; see [restoresStarted]. */
    private val restoresBegun = java.util.concurrent.atomic.AtomicLong(0)

    private inline fun <T> whileRestoring(block: () -> T): T {
        restoresBegun.incrementAndGet()
        restoring.incrementAndGet()
        try {
            return block()
        } finally {
            restoring.decrementAndGet()
        }
    }

    /**
     * True while a restore ([import]) runs or waits to, from before it
     * writes anything to after it has moved its last file. A restore puts a
     * meeting's file in place by deleting or renaming, so a meeting can be
     * missing for an instant: nothing may delete a file because no meeting
     * names it meanwhile (MainActivity.findInterruptedWork, OrphanSweep,
     * AudioRemoval.settlePending).
     */
    fun isRestoring(): Boolean = restoring.get() > 0

    /**
     * How many restores this process has begun. A pass that read the
     * library before deleting compares it: a restore that began, and maybe
     * ended, since then can have named what it is about to delete.
     */
    fun restoresStarted(): Long = restoresBegun.get()

    /**
     * Reads the whole backup without writing anything, for what the user is
     * asked before a restore: whether it is encrypted, how many meetings and
     * files it holds, and which of its meetings are on this phone now.
     * Every entry is looked at, by name only, wherever it sits: an archive
     * that puts another entry ahead of its meetings is counted like any
     * other. Throws as [import] does, so a wrong passphrase shows before
     * anything is asked, and [TooManyEntriesException] past [MAX_ENTRIES].
     */
    fun inspect(context: Context, input: InputStream, passphrase: CharArray? = null): Found =
        inspect(File(context.filesDir, "meetings"), input, passphrase)

    /** [inspect] against the library directory [meetingsDir]. No Context, so it is unit-tested. */
    internal fun inspect(
        meetingsDir: File,
        input: InputStream,
        passphrase: CharArray?,
        maxEntries: Int = MAX_ENTRIES
    ): Found {
        val archive = archive(input, passphrase)
        var meetings = 0
        var files = 0
        val onPhone = HashSet<String>()
        ZipInputStream(archive.stream).use { zip ->
            var entries = 0
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                if (++entries > maxEntries) throw TooManyEntriesException()
                val name = entry.name
                if (!entry.isDirectory && isMeetingEntry(name)) {
                    meetings++
                    val plain = File(name).name
                    if (phoneCopy(meetingsDir, plain) != null) onPhone.add(plain.removeSuffix(".json"))
                } else if (!entry.isDirectory && isFileEntry(name)) {
                    files++
                }
                entry = zip.nextEntry
            }
        }
        return Found(archive.encrypted, meetings, files, onPhone)
    }

    private fun isMeetingEntry(name: String): Boolean = name.startsWith(MEETINGS) && name.endsWith(".json")

    private fun isFileEntry(name: String): Boolean =
        Kind.values().any { name.startsWith(it.prefix) } || name.startsWith(VOICE_AUDIO)

    /** This phone's file for the backup's meeting file [plain], or null when there is none. */
    private fun phoneCopy(meetingsDir: File, plain: String): File? =
        if (SafeFiles.isPlainName(plain)) File(meetingsDir, plain).takeIf { it.isFile } else null

    /** The zip inside a backup file, and whether it had to be decrypted. */
    private class Archive(val stream: InputStream, val encrypted: Boolean)

    /** The zip inside [input]: [input] itself, or decrypted when it starts with the encrypted magic. */
    private fun archive(input: InputStream, passphrase: CharArray?): Archive {
        val pushback = PushbackInputStream(
            BufferedInputStream(input, IO_BUFFER), BackupCrypto.MAGIC.size
        )
        val header = ByteArray(BackupCrypto.MAGIC.size)
        var got = 0
        while (got < header.size) {
            val n = pushback.read(header, got, header.size - got)
            if (n < 0) break
            got += n
        }
        return if (got == header.size && BackupCrypto.isEncryptedHeader(header)) {
            checkNotNull(passphrase) { "This backup is encrypted; a passphrase is required." }
            // The magic decides which reader: archives written before the
            // format was framed are still restorable.
            Archive(BackupCrypto.decryptingStream(passphrase, pushback, header), encrypted = true)
        } else {
            pushback.unread(header, 0, got)
            Archive(pushback, encrypted = false)
        }
    }

    /**
     * The zip inside [input] for a restore the user agreed to on the
     * strength of [agreed]. A plain zip where [inspect] found an encrypted
     * backup is refused: nobody was asked about restoring a file that
     * anyone could have made.
     */
    internal fun agreedArchive(input: InputStream, passphrase: CharArray?, agreed: Found): InputStream {
        val archive = archive(input, passphrase)
        if (agreed.encrypted && !archive.encrypted) throw ChangedException()
        return archive.stream
    }

    /** The directories a meeting's files live in, each also the start of its entries' names. */
    internal enum class Kind(val dir: String) {
        PHOTO("photos"),
        AUDIO("audio"),
        ATTACHMENT("attachments");

        val prefix: String get() = "$dir/"
    }

    /**
     * One restore of an opened archive into [filesDir]: all of [import]
     * that needs no Context, so it is unit-tested against a directory.
     *
     * What is written is decided from the meetings, never from where an
     * entry sits in the archive:
     *  - A meeting is restored when it is not on this phone, or is one of
     *    [replace]; never one in Recently deleted ([trash]). It must be at
     *    most [maxMeetingBytes], parse whole, pass [isRestorable], name no
     *    more files than a meeting can ([mayName]), and name no file that
     *    another meeting on this phone names ([Library],
     *    Trash.RestoreGuard.holdsAny). Such a file is that meeting's: it
     *    would be written over now, or deleted with the restored meeting
     *    whenever that one is deleted.
     *  - A recording, photo or attachment is first written aside, into
     *    [STAGING_DIR], and moved into place once every entry has been
     *    read, only when a meeting restored in this run names it. So no
     *    file on the phone is written over unless its meeting is new or was
     *    replaced on purpose, and nothing lands that no meeting refers to,
     *    whether the archive lists its files before its meetings, after
     *    them, or with no meeting at all.
     *  - The files named by the backup's copy of a meeting that was kept,
     *    or left in Recently deleted, are not written whichever meeting
     *    names them ([PhoneCopies], Trash.RestoreGuard).
     *
     * Every byte written is counted against the phone's free space
     * ([SpaceBudget]): the restore stops with [OutOfSpaceException] rather
     * than fill the phone. An entry that is damaged, over its size limit or
     * a repeat is counted as [skipped], and the restore goes on.
     *
     * However it ends, the files named by the meetings restored so far are
     * moved into place, and everything else that was staged is deleted.
     */
    internal class Restore(
        private val filesDir: File,
        private val replace: Set<String>,
        private val trash: Trash.RestoreGuard,
        usableSpace: () -> Long,
        private val beforeMove: (Meeting) -> Unit = {},
        private val mergeVoices: (profiles: File, audio: File) -> Int = { _, _ -> 0 },
        private val maxEntries: Int = MAX_ENTRIES,
        private val maxMeetingBytes: Long = MAX_MEETING_BYTES
    ) {
        private val meetingsDir = File(filesDir, "meetings")
        private val staging = File(filesDir, STAGING_DIR)
        private val stagedMeetings = File(staging, "meetings")
        // Staged, not written over the live file or the device's banked
        // audio: see VoiceProfileStore.mergeRestored.
        private val stagedVoices = File(filesDir, "$VOICES.restore")
        private val stagedVoiceAudio = File(filesDir, "$VOICE_AUDIO_DIR.restore")

        private val budget = SpaceBudget(usableSpace)
        private var library = Library(null)
        // Meetings on this phone too, kept as they are; see [import].
        private val kept = PhoneCopies()
        /** The files the meetings restored in this run name, by kind. */
        private val named = Kind.values().associateWith { HashSet<String>() }
        /** How many names [named] has been given; see [mayName]. */
        private var namedCount = 0
        /** Ids of the meeting entries read so far. */
        private val seen = HashSet<String>()

        var restored = 0
            private set
        var skipped = 0
            private set
        val keptOnPhone: Int get() = kept.count
        var voiceProfiles = 0
            private set

        /** Reads [input], a zip, to its end, and closes it. See the class comment. */
        fun run(input: InputStream) {
            clearStaging(filesDir)
            try {
                try {
                    read(input)
                } finally {
                    moveNamedFiles()
                }
                // Only from an archive read to its end: a list cut short
                // might not be the list the backup holds.
                voiceProfiles = mergeVoices(stagedVoices, stagedVoiceAudio)
            } finally {
                clearStaging(filesDir)
            }
        }

        private fun read(input: InputStream) {
            ZipInputStream(input).use { zip ->
                meetingsDir.mkdirs()
                stagedMeetings.mkdirs()
                stagedVoiceAudio.mkdirs()
                for (kind in Kind.values()) {
                    live(kind).mkdirs()
                    staged(kind).mkdirs()
                }
                library = Library(meetingsDir)
                var entries = 0
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (++entries > maxEntries) throw TooManyEntriesException()
                    if (!entry.isDirectory) one(zip, entry.name)
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }

        private fun live(kind: Kind): File = File(filesDir, kind.dir)

        private fun staged(kind: Kind): File = File(staging, kind.dir)

        private fun one(zip: InputStream, name: String) {
            // File(name).name strips any path components, so a crafted entry
            // like "../../x" cannot escape the directory it is written to.
            val plain = File(name).name
            val kind = Kind.values().firstOrNull { name.startsWith(it.prefix) }
            when {
                isMeetingEntry(name) -> meeting(zip, plain)
                kind != null -> file(zip, kind, plain)
                name.startsWith(VOICE_AUDIO) ->
                    stage(zip, stagedVoiceAudio, plain, VoiceProfileStore.MAX_AUDIO_BYTES)
                name == VOICES -> stage(zip, filesDir, stagedVoices.name, MAX_VOICES_BYTES)
            }
        }

        private fun meeting(zip: InputStream, plain: String) {
            val id = plain.removeSuffix(".json")
            // One entry per meeting counts, the first: a second one must not
            // undo what the first was held to.
            if (!SafeFiles.isPlainName(plain) || !seen.add(id)) {
                skipped++
                return
            }
            // Written aside whatever becomes of it: a copy that is not
            // restored is still read for the files it names.
            val part = File(stagedMeetings, plain)
            try {
                val read = copy(zip, part, maxMeetingBytes)
                when {
                    trash.isTrashed(plain) -> trash.skipped(if (read) namesOf(part) else null)
                    phoneCopy(meetingsDir, plain) != null && id !in replace ->
                        kept.kept(library.copyOf(id), if (read) namesOf(part) else null)
                    read && restoreMeeting(part, plain) -> restored++
                    else -> skipped++
                }
            } finally {
                part.delete()
            }
        }

        /**
         * [readNames] for a copy of the backup that is not restored; null
         * as well when it names more files than a meeting can
         * ([MAX_MEETING_FILES]), since every name is remembered until the
         * restore ends.
         */
        private fun namesOf(part: File): Meeting? =
            readNames(part)?.takeIf { count(Trash.heldBy(it)) <= MAX_MEETING_FILES }

        private fun count(files: Trash.Held): Int =
            files.audio.size + files.photos.size + files.attachments.size

        /**
         * Whether a meeting naming [files] may be restored: the names of
         * every restored meeting are held in memory until the files are
         * moved, so one meeting may name [MAX_MEETING_FILES], and all of
         * them together as many as an archive has entries, which is more
         * than the files a backup can bring for them.
         */
        private fun mayName(files: Trash.Held): Boolean =
            count(files) <= MAX_MEETING_FILES && namedCount + count(files) <= maxEntries

        /**
         * Moves the staged meeting [part] into the library as [plain], never
         * over the live file directly.
         *
         * Restore is routinely run onto a device that already holds these
         * meetings, and the source is often a SAF/Drive document whose
         * stream can drop, or an archive an interrupted export left
         * half-written. Copying straight into the destination truncated the
         * existing file first, so a failure partway left something that was
         * neither the old meeting nor the new one: invalid JSON, which
         * MeetingStore's listings silently drop. The user saw "restore
         * failed", which sounds harmless, and lost a meeting.
         *
         * The staged file is parsed whole before the move, so a corrupt
         * entry inside an otherwise-readable archive cannot replace a
         * working meeting either. Through LightJson, which reads no deeper
         * than LightJson.MAX_DEPTH: a meeting that passes here is one every
         * later reader can parse without running out of stack. The meeting
         * is handed to [beforeMove] once it is known to be restorable.
         * Returns false when nothing was moved.
         */
        private fun restoreMeeting(part: File, plain: String): Boolean {
            // Parsed, not merely non-empty: a truncated JSON object is
            // perfectly plausible as bytes and useless as a meeting.
            val meeting = LightJson.orNull {
                Meeting.fromJson(LightJson.parse(part.readText(), null, emptySet()))
            } ?: return false
            if (!isRestorable(meeting, plain)) return false
            val files = Trash.heldBy(meeting)
            if (!mayName(files)) return false
            if (library.othersName(meeting.id, files) || trash.holdsAny(files)) return false
            try {
                // If this throws, the meeting is not restored.
                beforeMove(meeting)
            } catch (_: Exception) {
                return false
            }
            if (!moveInto(part, File(meetingsDir, plain))) return false
            // Deleted earlier in this session and now restored on purpose:
            // it may be saved again.
            MeetingStore.forgetDeleted(meeting.id)
            namedCount += count(files)
            named.getValue(Kind.AUDIO).addAll(files.audio)
            named.getValue(Kind.PHOTO).addAll(files.photos)
            named.getValue(Kind.ATTACHMENT).addAll(files.attachments)
            return true
        }

        private fun file(zip: InputStream, kind: Kind, plain: String) {
            // Never to be written, whatever the rest of the archive holds,
            // so not worth the space: a file of a meeting that stays as it
            // is on this phone, or one a copy that was not restored names.
            // The same answer wherever the entry sits; only the staging it
            // saves depends on the meetings having come first, as they do
            // in a backup this app wrote.
            if (library.keeps(kind, plain, replace) || keptOrTrashed(kind, plain)) return
            stage(zip, staged(kind), plain, Long.MAX_VALUE)
        }

        private fun keptOrTrashed(kind: Kind, name: String): Boolean = when (kind) {
            Kind.PHOTO -> trash.keepsPhoto(name) || kept.keepsPhoto(name)
            Kind.AUDIO -> trash.keepsAudio(name) || kept.keepsAudio(name)
            Kind.ATTACHMENT -> trash.keepsAttachment(name) || kept.keepsAttachment(name)
        }

        /**
         * Writes the entry aside as [plain] in [dir]. Counted as skipped
         * when the name is not a plain one, when an earlier entry of that
         * name is there already (the first one stands), or when it could
         * not be copied whole within [max] bytes.
         */
        private fun stage(zip: InputStream, dir: File, plain: String, max: Long) {
            val target = File(dir, plain)
            if (!SafeFiles.isPlainName(plain) || target.exists() || !copy(zip, target, max)) skipped++
        }

        /**
         * The entry [zip] is at, written to [target]. False, with nothing
         * left of it, when the entry is longer than [max] (the rest is not
         * read here) or could not be read or written. Throws
         * [OutOfSpaceException] when the phone is short of space: the one
         * failure that is not this entry's alone.
         */
        private fun copy(zip: InputStream, target: File, max: Long): Boolean {
            var done = false
            try {
                target.outputStream().use { out ->
                    val buffer = ByteArray(IO_BUFFER)
                    var total = 0L
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > max) return false
                        budget.spend(n)
                        out.write(buffer, 0, n)
                    }
                }
                done = true
            } catch (e: OutOfSpaceException) {
                throw e
            } catch (_: IOException) {
                // The phone filled up all the same (something else is
                // writing too): every later entry would fail like this one.
                if (budget.isSpent()) throw OutOfSpaceException()
            } finally {
                if (!done) target.delete()
            }
            return done
        }

        /**
         * Moves into place the staged files that a meeting restored in this
         * run names; the rest go with the staging directory. Never throws:
         * it also runs as a restore fails.
         */
        private fun moveNamedFiles() {
            for (kind in Kind.values()) {
                val names = named.getValue(kind)
                for (file in staged(kind).listFiles().orEmpty()) {
                    val name = file.name
                    if (name !in names || keptOrTrashed(kind, name)) continue
                    val moved = try {
                        val target = File(live(kind), name)
                        isUnder(live(kind), target) && moveInto(file, target)
                    } catch (_: Exception) {
                        false
                    }
                    if (!moved) skipped++
                }
            }
        }

        /**
         * Moves [from] to [target], which may exist. One rename where the
         * filesystem replaces in a rename, so the old file is never gone
         * without the new one in its place. Where it does not (renameTo
         * does not replace on every Android filesystem), delete then
         * rename, and last a copy, which is not atomic but is the only
         * remaining way to honour the restore. A directory is never
         * replaced: the stores keep some beside their files.
         */
        private fun moveInto(from: File, target: File): Boolean {
            if (target.isDirectory) return false
            if (from.renameTo(target)) return true
            if (target.exists() && !target.delete()) return false
            if (from.renameTo(target)) return true
            return try {
                from.inputStream().use { src -> target.outputStream().use { src.copyTo(it) } }
                true
            } catch (_: Exception) {
                target.delete()
                false
            }
        }
    }

    /**
     * The library as it is before a restore writes anything: which meeting
     * names which file, read from each meeting's own file ([readNames]).
     * A meeting is known by its file's name, as the restore knows it. One
     * that cannot be read names nothing here. [meetingsDir] null is an
     * empty library.
     */
    internal class Library(meetingsDir: File?) {
        private val copies = HashMap<String, Meeting>()
        private val owners = Kind.values().associateWith { HashMap<String, String>() }

        init {
            val files = meetingsDir?.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            for (file in files.orEmpty()) {
                val id = file.name.removeSuffix(".json")
                val copy = readNames(file) ?: continue
                copies[id] = copy
                val held = Trash.heldBy(copy)
                for (name in held.audio) claim(Kind.AUDIO, name, id)
                for (name in held.photos) claim(Kind.PHOTO, name, id)
                for (name in held.attachments) claim(Kind.ATTACHMENT, name, id)
            }
        }

        private fun claim(kind: Kind, name: String, id: String) {
            val of = owners.getValue(kind)
            val before = of.put(name, id)
            // Never expected: two meetings naming one file. It is then
            // neither's alone, and no restored meeting may take it.
            if (before != null && before != id) of[name] = SHARED
        }

        /** The phone's copy of meeting [id], with only the members naming its files. */
        fun copyOf(id: String): Meeting? = copies[id]

        /** True when a meeting other than [id] names any of [files]. */
        fun othersName(id: String, files: Trash.Held): Boolean =
            files.audio.any { other(Kind.AUDIO, it, id) } ||
                files.photos.any { other(Kind.PHOTO, it, id) } ||
                files.attachments.any { other(Kind.ATTACHMENT, it, id) }

        private fun other(kind: Kind, name: String, id: String): Boolean {
            val owner = owners.getValue(kind)[name]
            return owner != null && owner != id
        }

        /**
         * True when [name] is a file of a meeting that is not one of
         * [replace]: no meeting a restore writes may name it, so nothing a
         * restore holds can take its place.
         */
        fun keeps(kind: Kind, name: String, replace: Set<String>): Boolean {
            val owner = owners.getValue(kind)[name]
            return owner != null && owner !in replace
        }

        private companion object {
            /** Stands for more than one meeting. Not a file name, so never an id. */
            const val SHARED = "/"
        }
    }

    /**
     * How much a restore may still write. Asks the phone how much room is
     * left ([usable], bytes) and allows what is above [reserve], a little
     * at a time, so that room taken by something else meanwhile is seen
     * too. A phone that cannot say (0) allows nothing. Pure.
     */
    internal class SpaceBudget(
        private val usable: () -> Long,
        private val reserve: Long = RESERVE_BYTES
    ) {
        private var allowed = 0L

        /** Called before [bytes] more are written; throws when they would cut into the reserve. */
        fun spend(bytes: Int) {
            allowed -= bytes
            if (allowed >= 0) return
            allowed = minOf(usable() - reserve, RECHECK_BYTES) - bytes
            if (allowed < 0) throw OutOfSpaceException()
        }

        /** True when the reserve itself has been cut into. */
        fun isSpent(): Boolean = usable() < reserve
    }

    /**
     * Deletes what a restore wrote aside under [filesDir]: at its start
     * (what an earlier one left when its process died) and at its end.
     */
    internal fun clearStaging(filesDir: File) {
        File(filesDir, STAGING_DIR).deleteRecursively()
        File(filesDir, "$VOICES.restore").delete()
        File(filesDir, "$VOICE_AUDIO_DIR.restore").deleteRecursively()
    }

    /**
     * At app start: what a restore had staged when its process died, which
     * can be most of a backup and would otherwise wait for the next
     * restore. Under the restore's lock, so it never takes a running one's.
     */
    fun sweepStaleRestore(context: Context) {
        synchronized(RESTORE_LOCK) { clearStaging(context.filesDir) }
    }

    /**
     * The meetings a restore without replaceExisting keeps as they are on
     * this phone, and the files they name: neither those the phone's copy
     * names nor those the backup's copy names are written. So a kept
     * meeting's recording, photos and attachments stay the phone's, and
     * nothing lands that no meeting refers to. Asked again once every
     * entry has been read ([Restore]), so it holds whether a meeting's
     * entry came before its files or after them.
     * Pure.
     */
    internal class PhoneCopies {
        private val audio = HashSet<String>()
        private val photos = HashSet<String>()
        private val attachments = HashSet<String>()

        /** Meetings of the backup kept as they are on this phone. */
        var count = 0
            private set

        /** Records one kept meeting; a copy is null when it could not be read. */
        fun kept(phoneCopy: Meeting?, backupCopy: Meeting?) {
            count++
            for (copy in listOfNotNull(phoneCopy, backupCopy)) {
                val held = Trash.heldBy(copy)
                audio.addAll(held.audio)
                photos.addAll(held.photos)
                attachments.addAll(held.attachments)
            }
        }

        fun keepsAudio(name: String): Boolean = name in audio
        fun keepsPhoto(name: String): Boolean = name in photos
        fun keepsAttachment(name: String): Boolean = name in attachments
    }

    /**
     * The meeting in [file] with only the members naming its files read
     * (Trash.heldBy), never its transcript; null when it does not parse,
     * nests too deeply or is too large to hold (LightJson.orNull). For the
     * phone's copies and for the backup's copies that are not restored.
     */
    private fun readNames(file: File): Meeting? = LightJson.orNull {
        Meeting.fromJson(LightJson.parse(file.readText(), Trash.ENTRY_FIELDS + "id", WORDS))
    }

    private val WORDS = setOf("words")

    /**
     * Whether a parsed meeting may be restored as [fileName].
     *
     * Entry names are already reduced to plain names above, but the names
     * INSIDE the JSON are not: every store later joins the id, audio file,
     * photos and attachments onto its directory, so "../voice_profiles.json"
     * in a crafted backup would make deleting that meeting delete the
     * voiceprints, and an id like that would make saving it overwrite them.
     * The id must also match the file it arrives in, or the first save would
     * write a second copy of the meeting under another name. A backup this
     * app wrote always passes; one that fails is counted as skipped.
     */
    internal fun isRestorable(meeting: Meeting, fileName: String): Boolean =
        SafeFiles.isPlainName(fileName) &&
            fileName == "${meeting.id}.json" &&
            (meeting.audioFile == null || SafeFiles.isPlainName(meeting.audioFile)) &&
            (meeting.clearVoiceFile == null || SafeFiles.isPlainName(meeting.clearVoiceFile)) &&
            meeting.photos.all { SafeFiles.isPlainName(it) } &&
            meeting.attachmentsList.all { SafeFiles.isPlainName(it.file) }

    private fun addDir(
        zip: ZipOutputStream,
        dir: File,
        prefix: String,
        accept: (String) -> Boolean
    ) {
        val files = dir.listFiles { f -> f.isFile && accept(f.name) } ?: return
        for (file in files) addFile(zip, file, prefix + file.name)
    }

    /**
     * [file] as entry [name]. Opened before its entry is started, so a file
     * deleted or renamed since its folder was listed is left out instead of
     * failing the whole backup: audio can be removed (by hand or by the
     * clean-up), a passage removal swaps a recording, and a queued import
     * takes its staged file, all while a long export runs. Once open, the
     * file is read whole even if it is deleted meanwhile.
     */
    internal fun addFile(zip: ZipOutputStream, file: File, name: String) {
        val input = try {
            file.inputStream()
        } catch (_: FileNotFoundException) {
            return
        }
        input.use {
            zip.putNextEntry(ZipEntry(name))
            it.copyTo(zip)
            zip.closeEntry()
        }
    }

    private const val IO_BUFFER = 64 * 1024

    /**
     * The most entries one archive may hold. A backup has an entry per
     * meeting and per file of a meeting, so this is far beyond any library,
     * and still few enough to count and to stage.
     */
    internal const val MAX_ENTRIES = 200_000

    /**
     * The longest meeting file restored. A meeting is parsed whole in
     * memory, here and every time it is opened; an hour of transcript with
     * its word timings is well under a megabyte.
     */
    internal const val MAX_MEETING_BYTES = 64L * 1024 * 1024

    /**
     * The most files one restored meeting may name: its recording with the
     * two files named after it, its photos and its attachments. Far more
     * than any meeting has, and few enough to remember for every meeting
     * of a restore.
     */
    internal const val MAX_MEETING_FILES = 10_000

    /** The longest list of voice profiles restored; it too is parsed whole. */
    private const val MAX_VOICES_BYTES = 16L * 1024 * 1024

    /** Free space a restore leaves on the phone, which needs room to keep working. */
    internal const val RESERVE_BYTES = 200L * 1024 * 1024

    /** How much a restore writes between two looks at the free space. */
    private const val RECHECK_BYTES = 8L * 1024 * 1024

    /**
     * Under filesDir: where a restore writes entries aside until it knows
     * which of them a restored meeting names. No backup, listing or store
     * reads it.
     */
    internal const val STAGING_DIR = "backup.restore"

    /** One restore at a time, and no sweep under a running one; see [import]. */
    private val RESTORE_LOCK = Any()

    /** How ImportQueue.stage names an import's audio while it waits in the queue. */
    private const val STAGED_IMPORT_PREFIX = "queued-"

    private const val VOICE_AUDIO_DIR = "voiceprint-audio"

    private fun isUnder(dir: File?, file: File): Boolean {
        if (dir == null) return false
        return file.canonicalPath.startsWith(dir.canonicalPath + File.separator)
    }
}
