package com.meetily.mobile.data

import android.content.Context
import com.meetily.mobile.security.BackupCrypto
import com.meetily.mobile.whisper.VoiceProfileStore
import org.json.JSONObject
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
 * or one it keeps that is missing it (never over a file that is there),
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
        // Nothing left there by a voice that was deleted or never saved.
        val voiced = VoiceProfileStore.ownedAudio(context)
        addDir(zip, File(context.filesDir, "voiceprint-audio"), VOICE_AUDIO) { it in voiced }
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
     * being copied for the queue (ImportQueue.stage) or for a meeting
     * (AudioFileImporter). Nothing names it yet, and it is incomplete.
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
     * meeting on this phone names or more files than a meeting has, had a
     * name longer than a file name can be, came a second time, came once the
     * restore held all the names it may (Restore.mayHold) or the home list
     * all it can ([MAX_CARDS_BYTES]), or could not be moved into place.
     * Saying "restored 12" while silently dropping 3 is how a user comes to
     * trust a backup that is not whole.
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
     * Otherwise the phone's copy and its files are left as they are (only
     * a recording, photo or attachment it names and lacks is added): edits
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
        // The home list's cards are a cache of meeting files this restore
        // may replace with ones of the same length and time: none is kept,
        // here or on disk (LibraryCards). Before anything is staged, so a
        // cache file written before the restore never outlives it.
        LibraryCards.shared.forgetAll(context.cacheDir?.let { File(it, LibraryCards.FILE_NAME) })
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
     *    most [maxMeetingBytes], parse whole, pass [isRestorable], be the
     *    same meeting with the same files however it is read ([opensAs]),
     *    name no more files than a meeting can ([mayName]), and name no file
     *    that another meeting on this phone names ([Library],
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
     *  - One exception, which writes over nothing: a recording, photo or
     *    attachment that a kept meeting's copy here names itself, and that
     *    is missing here, is brought from the backup ([Library.ownerOf]).
     *    So restoring again after a restore stopped part-way (for space, or
     *    a stream that dropped) brings back what that one did not.
     *
     * Every byte written is counted against the phone's free space
     * ([SpaceBudget]): the restore stops with [OutOfSpaceException] rather
     * than fill the phone. An entry that is damaged, over its size limit or
     * a repeat is counted as [skipped], and the restore goes on. So is a
     * meeting once the names held until the end ([mayHold]) reach
     * [maxHeldChars], or once the home list, with this phone's meetings,
     * would hold more than [maxCardsBytes] ([mayList]).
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
        private val maxMeetingBytes: Long = MAX_MEETING_BYTES,
        private val maxHeldChars: Long = MAX_HELD_CHARS,
        private val maxCardsBytes: Long = MAX_CARDS_BYTES,
        /** The meeting in a file as MeetingStore.load reads it; see [opensAs]. */
        private val open: (File) -> Meeting = { Meeting.fromJson(JSONObject(MeetingFiles.textOf(it))) }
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
        /** Ids of the meetings kept as they are here; see [PhoneCopies]. */
        private val keptIds = HashSet<String>()
        /**
         * Staged files that a meeting here names and does not have, by kind,
         * with that meeting's id: moved only if it was kept ([moveNamedFiles]).
         */
        private val missing = Kind.values().associateWith { HashMap<String, String>() }
        /** What the names and ids held until the end cost so far; see [mayHold]. */
        private var heldChars = 0L
        /** What the home list holds for the meetings here, those restored so far included; see [mayList]. */
        private var cardsBytes = 0L
        /** Banked voice audio entries read so far; see [MAX_VOICE_AUDIO_FILES]. */
        private var voiceAudio = 0
        // One for the whole restore: an entry's copy allocates nothing.
        private val buffer = ByteArray(IO_BUFFER)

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
                cardsBytes = library.cardsBytes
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
                // Banked audio is one file per voice profile, and the store
                // lists what is staged here whole (VoiceProfileStore.mergeRestored).
                name.startsWith(VOICE_AUDIO) ->
                    if (++voiceAudio > MAX_VOICE_AUDIO_FILES) {
                        skipped++
                    } else {
                        stage(zip, stagedVoiceAudio, plain, VoiceProfileStore.MAX_AUDIO_BYTES)
                    }
                name == VOICES -> stage(zip, filesDir, stagedVoices.name, MAX_VOICES_BYTES)
            }
        }

        private fun meeting(zip: InputStream, plain: String) {
            val id = plain.removeSuffix(".json")
            // One entry per meeting counts, the first: a second one must not
            // undo what the first was held to. The id is held until the end,
            // so it is held to the length of a file name and to [mayHold].
            if (!isFileName(plain) || id in seen || !mayHold(costOf(id))) {
                skipped++
                return
            }
            seen.add(id)
            heldChars += costOf(id)
            // Written aside whatever becomes of it: a copy that is not
            // restored is still read for the files it names.
            val part = File(stagedMeetings, plain)
            try {
                val read = copy(zip, part, maxMeetingBytes)
                when {
                    trash.isTrashed(plain) -> trash.skipped(if (read) namesOf(part) else null)
                    phoneCopy(meetingsDir, plain) != null && id !in replace -> {
                        keptIds.add(id)
                        kept.kept(library.copyOf(id), if (read) namesOf(part) else null)
                    }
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
         * ([MAX_MEETING_FILES]), a name longer than a file name can be, or
         * more than [mayHold] allows, since every name is remembered until
         * the restore ends. A copy not remembered keeps nothing from being
         * written: a file it names lands only if a restored meeting names it.
         */
        private fun namesOf(part: File): Meeting? {
            val copy = readNames(part)?.takeIf { mayNameAll(it) && namesFit(it) } ?: return null
            val files = Trash.heldBy(copy)
            if (!mayHold(costOf(files))) return null
            heldChars += costOf(files)
            return copy
        }

        private fun count(files: Trash.Held): Int =
            files.audio.size + files.photos.size + files.attachments.size

        /**
         * Whether [meeting] names at most [MAX_MEETING_FILES] files, counted
         * before Trash.heldBy makes a set of them: a meeting file of the
         * largest size could name millions, and that set is made outside
         * the read that may fail for want of memory (LightJson.orNull).
         */
        private fun mayNameAll(meeting: Meeting): Boolean =
            (if (meeting.audioFile != null) 3 else 0) + (if (meeting.clearVoiceFile != null) 1 else 0) +
                meeting.photos.size + meeting.attachmentsList.size <= MAX_MEETING_FILES

        /**
         * Whether names and ids costing [chars] more may be held until the
         * restore ends: every id read, and every name of a meeting restored,
         * kept or left in Recently deleted. The count limits alone ([mayName],
         * [MAX_ENTRIES]) allow names of any length, so a small archive could
         * hold more than the heap; [maxHeldChars] holds them to a few MB.
         */
        private fun mayHold(chars: Long): Boolean = heldChars + chars <= maxHeldChars

        private fun costOf(name: String): Long = name.length.toLong() + NAME_COST

        private fun costOf(files: Trash.Held): Long =
            files.audio.sumOf { costOf(it) } + files.photos.sumOf { costOf(it) } +
                files.attachments.sumOf { costOf(it) }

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
         * Whether the home list may hold [cards] bytes for all meetings
         * (LibraryCards.Card.cost). It holds a card of every meeting at
         * once, at every start, so a backup of very many meetings would be
         * restored whole and leave the list no memory to come up with. A
         * list that was over the limit before may stay as large as it was.
         */
        private fun mayList(cards: Long): Boolean = cards <= maxOf(maxCardsBytes, library.cardsBytes)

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
         *
         * The file is moved as it is, and is read in more than one way
         * after that: the library, Recently deleted, erasing, backups and
         * the next restore leave members out ([readNames]), and the store
         * opens and saves it with Android's own JSONObject ([opensAs]). So
         * its id and the files it names, all that the checks below go by,
         * must be the same read each way as read whole here, or it could
         * pass them as one meeting and be opened as another. LightJson is
         * written to refuse what it would read differently; this compares
         * all the same, and MeetingStore looks at the id once more each
         * time it reads the file (MeetingFiles.own).
         */
        private fun restoreMeeting(part: File, plain: String): Boolean {
            // First, so that only a few names are held while the whole
            // file is parsed, twice.
            val names = readNames(part)?.takeIf { mayNameAll(it) } ?: return false
            val files = Trash.heldBy(names)
            if (!opensAs(part, plain, files)) return false
            // Parsed, not merely non-empty: a truncated JSON object is
            // perfectly plausible as bytes and useless as a meeting.
            val meeting = LightJson.orNull {
                Meeting.fromJson(LightJson.parse(MeetingFiles.textOf(part), null, emptySet()))
            } ?: return false
            if (!mayNameAll(meeting) || !isRestorable(meeting, plain)) return false
            if (names.id != meeting.id || Trash.heldBy(meeting) != files) return false
            if (!mayName(files) || !mayHold(costOf(files))) return false
            val cards = cardsBytes - library.costOfCard(meeting.id) + LibraryCards.Card.of(meeting).cost
            if (!mayList(cards)) return false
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
            heldChars += costOf(files)
            cardsBytes = cards
            named.getValue(Kind.AUDIO).addAll(files.audio)
            named.getValue(Kind.PHOTO).addAll(files.photos)
            named.getValue(Kind.ATTACHMENT).addAll(files.attachments)
            return true
        }

        /**
         * Whether [part], read as MeetingStore will open it ([open]), may be
         * restored as [plain] ([isRestorable], so its id is that file's) and
         * names exactly [files]. Only for a file LightJson has read, if with
         * members left out, and so held to LightJson.MAX_DEPTH: JSONObject
         * has no limit of its own.
         *
         * True as well when there is not the memory for this reading, which
         * holds the whole file as a tree: LightJson's reading then stands,
         * so that a very long meeting is still restored on a small phone.
         */
        private fun opensAs(part: File, plain: String, files: Trash.Held): Boolean = try {
            val opened = open(part)
            mayNameAll(opened) && isRestorable(opened, plain) && Trash.heldBy(opened) == files
        } catch (_: OutOfMemoryError) {
            true
        } catch (_: StackOverflowError) {
            false
        } catch (_: Exception) {
            false
        }

        private fun file(zip: InputStream, kind: Kind, plain: String) {
            // Missing here from a meeting that may be kept: staged, and moved
            // at the end only if that meeting was kept ([moveNamedFiles]).
            val owner = library.ownerOf(kind, plain, replace)
            if (owner != null && !trashed(kind, plain) && !File(live(kind), plain).exists()) {
                missing.getValue(kind)[plain] = owner
                stage(zip, staged(kind), plain, Long.MAX_VALUE)
                return
            }
            // Never to be written, whatever the rest of the archive holds,
            // so not worth the space: a file of a meeting that stays as it
            // is on this phone, or one a copy that was not restored names.
            // The same answer wherever the entry sits; only the staging it
            // saves depends on the meetings having come first, as they do
            // in a backup this app wrote.
            if (library.keeps(kind, plain, replace) || keptOrTrashed(kind, plain)) return
            stage(zip, staged(kind), plain, Long.MAX_VALUE)
        }

        private fun keptOrTrashed(kind: Kind, name: String): Boolean = trashed(kind, name) || when (kind) {
            Kind.PHOTO -> kept.keepsPhoto(name)
            Kind.AUDIO -> kept.keepsAudio(name)
            Kind.ATTACHMENT -> kept.keepsAttachment(name)
        }

        private fun trashed(kind: Kind, name: String): Boolean = when (kind) {
            Kind.PHOTO -> trash.keepsPhoto(name)
            Kind.AUDIO -> trash.keepsAudio(name)
            Kind.ATTACHMENT -> trash.keepsAttachment(name)
        }

        /**
         * True when the staged [name] is a file missing here that a meeting
         * kept in this run names itself, and no meeting in Recently deleted
         * names: see [Library.ownerOf].
         */
        private fun fills(kind: Kind, name: String): Boolean {
            val owner = missing.getValue(kind)[name] ?: return false
            return owner in keptIds && !trashed(kind, name)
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
         * run names, and those missing here that a kept meeting names
         * ([fills]), never over a file that is there by now; the rest go
         * with the staging directory. Never throws: it also runs as a
         * restore fails.
         */
        private fun moveNamedFiles() {
            // By the names wanted, never by listing the staging directory,
            // which can hold as many files as the archive has entries: more
            // names than the heap holds at once.
            for (kind in Kind.values()) {
                for (name in named.getValue(kind)) {
                    if (!fills(kind, name) && !keptOrTrashed(kind, name)) moveStaged(kind, name, fill = false)
                }
                for (name in missing.getValue(kind).keys) {
                    if (fills(kind, name)) moveStaged(kind, name, fill = true)
                }
            }
        }

        /** The staged file [name] of [kind], if one was staged, moved into place; see [moveNamedFiles]. */
        private fun moveStaged(kind: Kind, name: String, fill: Boolean) {
            val file = File(staged(kind), name)
            if (!file.isFile) return
            val moved = try {
                val target = File(live(kind), name)
                when {
                    !isUnder(live(kind), target) -> false
                    // There by now: nothing is missing any more.
                    fill && target.exists() -> true
                    else -> moveInto(file, target)
                }
            } catch (_: Exception) {
                false
            }
            if (!moved) skipped++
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
     * names which file, read from each meeting's own file ([readNames]),
     * and what the home list holds for it.
     * A meeting is known by its file's name, as the restore knows it. One
     * that cannot be read names nothing here. [meetingsDir] null is an
     * empty library.
     */
    internal class Library(meetingsDir: File?) {
        private val copies = HashMap<String, Meeting>()
        private val owners = Kind.values().associateWith { HashMap<String, String>() }
        private val cards = HashMap<String, Long>()

        /** What the home list holds for every meeting here (LibraryCards.Card.cost). */
        val cardsBytes: Long

        init {
            val files = meetingsDir?.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            for (file in files.orEmpty()) {
                val id = file.name.removeSuffix(".json")
                // The names count where the tags cannot be read.
                val copy = readNames(file, "tags") ?: readNames(file) ?: continue
                cards[id] = LibraryCards.Card.of(copy).cost
                // Every copy is held until the restore ends, for its names only.
                copy.title = ""
                copy.tags.clear()
                copies[id] = copy
                val held = Trash.heldBy(copy)
                for (name in held.audio) claim(Kind.AUDIO, name, id)
                for (name in held.photos) claim(Kind.PHOTO, name, id)
                for (name in held.attachments) claim(Kind.ATTACHMENT, name, id)
            }
            cardsBytes = cards.values.sum()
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

        /** What the home list holds for meeting [id] as it is here; 0 for one that is not. */
        fun costOfCard(id: String): Long = cards[id] ?: 0L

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

        /**
         * The one meeting, not one of [replace], whose copy here names
         * [name] itself: as its recording, a photo or an attachment, not as
         * a file named after its recording (the waveform cache, the
         * clear-voice copy), which is made again here and never backed up.
         * Null otherwise. When that meeting is kept and the file is missing
         * here, a restore brings it from the backup ([Restore]).
         */
        fun ownerOf(kind: Kind, name: String, replace: Set<String>): String? {
            val owner = owners.getValue(kind)[name] ?: return null
            // SHARED has no copy.
            val copy = copies[owner] ?: return null
            if (owner in replace) return null
            val own = when (kind) {
                Kind.AUDIO -> copy.audioFile == name
                Kind.PHOTO -> name in copy.photos
                Kind.ATTACHMENT -> copy.attachmentsList.any { it.file == name }
            }
            return owner.takeIf { own }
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
        deleteTree(File(filesDir, STAGING_DIR))
        File(filesDir, "$VOICES.restore").delete()
        deleteTree(File(filesDir, "$VOICE_AUDIO_DIR.restore"))
    }

    /**
     * Deletes [file] and, for a directory, everything in it, reading the
     * directory one entry at a time: a restore's staging can hold as many
     * files as an archive has entries, and their names at once could be
     * more than the heap holds (File.deleteRecursively lists each directory
     * whole). Never follows a link. What cannot be deleted stays for the
     * next restore or the next start.
     */
    private fun deleteTree(file: File) {
        try {
            val path = file.toPath()
            if (java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                java.nio.file.Files.newDirectoryStream(path).use { entries ->
                    for (entry in entries) deleteTree(entry.toFile())
                }
            }
        } catch (_: Exception) {
            // Left for the next try.
        }
        file.delete()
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
     * names nor those the backup's copy names are written, apart from a
     * file the phone's copy names that is missing here (Restore). So a kept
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
     * (Trash.heldBy), and any in [more], never its transcript; null when it
     * does not parse, nests too deeply or is too large to hold
     * (LightJson.orNull). For the phone's copies and for the backup's copies
     * that are not restored.
     */
    private fun readNames(file: File, vararg more: String): Meeting? = LightJson.orNull {
        val maxBytes = if (more.isEmpty()) Long.MAX_VALUE else MeetingFiles.MAX_TREE_BYTES
        Meeting.fromJson(LightJson.parse(MeetingFiles.textOf(file), Trash.ENTRY_FIELDS + "id" + more, WORDS, maxBytes))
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
     * write a second copy of the meeting under another name. It must be a
     * plain name itself, so not blank, and at most [MAX_ID_BYTES] long: a
     * deleted meeting's file is kept under a name made from it
     * (Trash.fileName), and one with any other id could never be deleted.
     *
     * Every name is at most as long as a file name can be ([isFileName]): no
     * longer file can exist, and a restore holds every name until it ends.
     * No photo or attachment takes the name of the folder copies are written
     * in (CopyAside.DIR): a file there would stop every later one being
     * added. Likewise no recording takes the name of a folder kept inside
     * the audio folder ([AUDIO_FOLDERS]). A backup this app wrote always
     * passes; one that fails is counted as skipped.
     */
    internal fun isRestorable(meeting: Meeting, fileName: String): Boolean =
        isFileName(fileName) &&
            fileName == "${meeting.id}.json" &&
            SafeFiles.isPlainName(meeting.id) &&
            meeting.id.toByteArray(Charsets.UTF_8).size <= MAX_ID_BYTES &&
            (meeting.audioFile == null ||
                (isFileName(meeting.audioFile) && meeting.audioFile !in AUDIO_FOLDERS)) &&
            (meeting.clearVoiceFile == null ||
                (isFileName(meeting.clearVoiceFile) && meeting.clearVoiceFile !in AUDIO_FOLDERS)) &&
            meeting.photos.all { isFileName(it) && it != CopyAside.DIR } &&
            meeting.attachmentsList.all { isFileName(it.file) && it.file != CopyAside.DIR }

    /**
     * Folders kept inside the audio folder: clips (ClipExporter) and the
     * passage removal's work folder (PassageSwap). A restored recording of
     * that name, written before the folder exists, would stop clips or
     * passage removal working until its meeting is erased.
     */
    private val AUDIO_FOLDERS = setOf(com.meetily.mobile.export.ClipExporter.CLIPS_DIR, PassageSwap.WORK_DIR)

    /**
     * True when no file [meeting] names is longer than a file name can be
     * ([MAX_NAME_BYTES]); for a copy that is not restored, whose names that
     * are not plain are left out of Trash.heldBy anyway.
     */
    private fun namesFit(meeting: Meeting): Boolean =
        meeting.audioFile.let { it == null || fitsNameMax(it) } &&
            meeting.clearVoiceFile.let { it == null || fitsNameMax(it) } &&
            meeting.photos.all { fitsNameMax(it) } &&
            meeting.attachmentsList.all { fitsNameMax(it.file) }

    /**
     * A plain name of at most [MAX_NAME_BYTES] bytes in UTF-8: one a file
     * on the phone can have.
     */
    internal fun isFileName(name: String?): Boolean =
        name != null && SafeFiles.isPlainName(name) && fitsNameMax(name)

    private fun fitsNameMax(name: String): Boolean =
        // A character is at least one byte, so a longer name is never encoded.
        name.length <= MAX_NAME_BYTES && name.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES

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

    /** The longest file name the phone's filesystems allow, in bytes (NAME_MAX). */
    internal const val MAX_NAME_BYTES = 255

    /**
     * The longest id, in bytes, of a meeting that is restored. The app's own
     * ids are UUIDs, 36 bytes. What it makes from an id must still be a file
     * name ([MAX_NAME_BYTES]): the meeting's file while it is written
     * (`<id>.json.tmp`) and in Recently deleted (`<time>-<id>.json`), its
     * drafts, and its recording, photos and attachments.
     */
    internal const val MAX_ID_BYTES = 100

    /**
     * What the names and ids one restore holds until it ends may cost in
     * all, counted as their characters plus [NAME_COST] each: a few MB of
     * heap, and room for well over ten thousand meetings with their files.
     */
    internal const val MAX_HELD_CHARS = 8_000_000L

    /** What holding one more name costs beside its characters (the string and its place in a set). */
    private const val NAME_COST = 32

    /**
     * What the home list may hold for all meetings together once a restore
     * has added its own (LibraryCards.Card.cost, about a kilobyte for each):
     * an eighth of the heap the app may use, which is about fifteen
     * thousand meetings on a phone that gives an app 128 MB, and thirty
     * thousand on one that gives it 256.
     */
    internal val MAX_CARDS_BYTES: Long = Runtime.getRuntime().maxMemory() / 8

    /**
     * The most banked voice audio files one restore stages: one per voice
     * profile, far more than anyone enrols, and few enough to list.
     */
    internal const val MAX_VOICE_AUDIO_FILES = 1_000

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
