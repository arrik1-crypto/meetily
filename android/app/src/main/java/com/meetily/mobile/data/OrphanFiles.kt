package com.meetily.mobile.data

import com.meetily.mobile.whisper.VideoAudio
import java.io.File

/**
 * The rules of OrphanSweep: which files in the photo, attachment and audio
 * folders nothing refers to any more. Pure apart from reading the files it
 * is given, so it is unit-tested.
 *
 * It fails closed. A file is an orphan only when all of these hold:
 *  - its name is not one an import is still working with ([isReserved]);
 *  - it was last written [MIN_AGE_MS] or longer ago, by a clock that is not
 *    behind it ([isOld]);
 *  - no meeting in the library or in Recently deleted names it, nor a file
 *    whose name it begins with ([References]);
 *  - its name does not begin with the id of such a meeting;
 *  - no job in the queue, and no passage removal under way, names it, a
 *    file it is named after, or its meeting ([Claims]).
 * And nothing is an orphan when any meeting file, queue row or passage
 * marker cannot be read ([references] and [claims] are then null): a
 * meeting that cannot be read may name anything.
 *
 * No rule goes by a name's ending: an imported recording keeps the
 * extension of the user's file, and an attachment ends with the user's own
 * file name, so "x.part" or "x.peaks" may be either. Every rule that
 * protects a derived name starts from a name a meeting or a job holds.
 * Only the folders' own files are judged: audio/clips, audio/passage and
 * the copies under way beside photos and attachments (CopyAside) are not.
 */
object OrphanFiles {

    /** How long a file must have stood unchanged before it can be an orphan. */
    const val MIN_AGE_MS = 24L * 60 * 60 * 1000

    /** Deleted in one pass at most; the rest waits for the next. */
    const val MAX_PER_PASS = 16

    /** How ImportQueue.stage names a file waiting in the queue; never judged. */
    const val STAGED_PREFIX = "queued-"

    /** The folders under filesDir that are looked at. */
    enum class Area(val dirName: String) { PHOTOS("photos"), ATTACHMENTS("attachments"), AUDIO("audio") }

    /** One top-level file as it was listed. */
    data class Listed(val name: String, val modifiedMs: Long, val length: Long)

    /** The ids of every meeting in the library and in Recently deleted, and every file they name. */
    class References(val ids: Set<String>, val held: Trash.Held)

    /** What work holds rather than a meeting: meeting ids and file names in the job queue and in passage markers. */
    class Claims(val ids: Set<String>, val names: Set<String>)

    /** Why a file is kept, or ORPHAN. */
    enum class Verdict { RESERVED, YOUNG, NAMED, DERIVED, MEETING_ID, CLAIMED, ORPHAN }

    /** One file a pass deletes, with the folder it is in. */
    data class Planned(val area: Area, val file: Listed)

    /** An edit number PassageSwap adds to a recording's name. */
    private val EDIT_NUMBER = Regex("-edit[0-9]+$")

    /** The regular files directly in [dir]; empty when it cannot be listed. */
    fun list(dir: File): List<Listed> =
        dir.listFiles()?.filter { it.isFile }?.map { Listed(it.name, it.lastModified(), it.length()) }.orEmpty()

    /** A meeting file's [text] with only the members that name files read; null when it does not read. */
    private fun read(file: File): Meeting? = try {
        MeetingStore.fromFields(file.readText(), Trash.ENTRY_FIELDS)
    } catch (_: Throwable) {
        null
    }

    /**
     * Every meeting in [meetingsDir] (the library) and [trashDir] (Recently
     * deleted, stale copies too), read for the files it names. Null when
     * the library cannot be listed, or any meeting file, or any file in
     * Recently deleted that looks like one, cannot be read as a meeting.
     */
    fun references(meetingsDir: File, trashDir: File): References? {
        val ids = HashSet<String>()
        var held = Trash.Held()
        val library = meetingsDir.listFiles() ?: return null
        for (file in library) {
            if (!file.name.endsWith(MEETING_SUFFIX)) continue
            if (!file.isFile) return null
            val meeting = read(file) ?: return null
            ids.add(file.name.removeSuffix(MEETING_SUFFIX))
            ids.add(meeting.id)
            held += Trash.heldBy(meeting)
        }
        if (trashDir.exists()) {
            val names = trashDir.list() ?: return null
            for (name in names) {
                if (!name.endsWith(MEETING_SUFFIX)) continue
                val entry = Trash.parse(name) ?: return null
                val file = File(trashDir, name)
                if (!file.isFile) return null
                val meeting = read(file) ?: return null
                ids.add(entry.id)
                ids.add(meeting.id)
                held += Trash.heldBy(meeting)
            }
        }
        return References(ids, held)
    }

    /**
     * The files the meetings in [meetingsDir] name, of those that can be
     * read: what a backup must not leave out with Recently deleted
     * (MeetingTrash.held), whatever a meeting there names as well.
     */
    fun namedIn(meetingsDir: File): Trash.Held {
        val audio = HashSet<String>()
        val photos = HashSet<String>()
        val attachments = HashSet<String>()
        for (file in meetingsDir.listFiles().orEmpty()) {
            if (!file.isFile || !file.name.endsWith(MEETING_SUFFIX)) continue
            val held = Trash.heldBy(read(file) ?: continue)
            audio.addAll(held.audio)
            photos.addAll(held.photos)
            attachments.addAll(held.attachments)
        }
        return Trash.Held(audio, photos, attachments)
    }

    /**
     * The meetings in [meetingsDir] (the library) and [trashDir] (Recently
     * deleted) that can be read, each with its ids and the files it names,
     * for erasing one of them for good (MeetingTrash.erase): a file another
     * of them names is that meeting's too, and stays ([others]). A meeting
     * is known by its file: a library file's name or a trash entry's id, so
     * copies of one meeting in Recently deleted count as one meeting. One
     * that cannot be read names nothing here: erasing goes on as before
     * while one file is damaged, and OrphanSweep, which fails closed,
     * judges what is left.
     */
    class Namers(meetingsDir: File, trashDir: File) {
        private val meetings = HashMap<String, MutableList<Pair<String, Trash.Held>>>()

        init {
            for (file in meetingsDir.listFiles().orEmpty()) {
                if (!file.isFile || !file.name.endsWith(MEETING_SUFFIX)) continue
                add(file.name.removeSuffix(MEETING_SUFFIX), file)
            }
            for (file in trashDir.listFiles().orEmpty()) {
                val entry = Trash.parse(file.name) ?: continue
                if (file.isFile) add(entry.id, file)
            }
        }

        private fun add(id: String, file: File) {
            val meeting = read(file) ?: return
            meetings.getOrPut(id) { ArrayList() }.add(meeting.id to Trash.heldBy(meeting))
        }

        /** The ids and files of every meeting here other than the one known as [id]. */
        fun others(id: String): References {
            val ids = HashSet<String>()
            val audio = HashSet<String>()
            val photos = HashSet<String>()
            val attachments = HashSet<String>()
            for ((known, copies) in meetings) {
                if (known == id) continue
                ids.add(known)
                for ((own, held) in copies) {
                    ids.add(own)
                    audio.addAll(held.audio)
                    photos.addAll(held.photos)
                    attachments.addAll(held.attachments)
                }
            }
            return References(ids, Trash.Held(audio, photos, attachments))
        }

        /** The meeting known as [id] is gone, and with it what it named. */
        fun forget(id: String) {
            meetings.remove(id)
        }
    }

    /**
     * What [jobs] and the passage markers in [passageDir] hold: every
     * meeting id they name, and every staged file, direct import copy and
     * recording a passage removal swaps. Null when a marker cannot be read.
     */
    fun claims(jobs: List<JobQueue.Job>, passageDir: File): Claims? {
        val ids = HashSet<String>()
        val names = HashSet<String>()
        for (job in jobs) {
            // An import not yet a meeting has a blank id; its staged file is its claim.
            if (job.meetingId.isNotBlank()) ids.add(job.meetingId)
            if (job.stagedFile.isNotBlank()) names.add(job.stagedFile)
            if (job.audioCopy.isNotBlank()) names.add(job.audioCopy)
        }
        if (passageDir.exists()) {
            val files = passageDir.listFiles() ?: return null
            for (file in files) {
                val id = PassageSwap.meetingOfMarker(file.name) ?: continue
                if (!file.isFile) return null
                val pair = try {
                    PassageSwap.markerNames(file.readText())
                } catch (_: Throwable) {
                    null
                } ?: return null
                ids.add(id)
                names.add(pair.first)
                names.add(pair.second)
            }
        }
        return Claims(ids, names)
    }

    /** A name an import is still working with: a remux or copy under way, or a file in the queue. */
    fun isReserved(name: String): Boolean =
        name.startsWith(VideoAudio.EXTRACT_PREFIX) || name.startsWith(STAGED_PREFIX)

    /**
     * Written [MIN_AGE_MS] or longer before [nowMs]. A time that cannot be
     * read (0) or lies ahead of the clock is not old: its age is unknown.
     */
    fun isOld(modifiedMs: Long, nowMs: Long): Boolean =
        modifiedMs > 0L && modifiedMs <= nowMs && nowMs - modifiedMs >= MIN_AGE_MS

    /**
     * The stems of [name] that a file made from it begins with: the name up
     * to its last dot (the whole name when it has none), and that without an
     * edit number (PassageSwap.newAudioName). Blank stems are left out.
     */
    internal fun stemsOf(name: String): List<String> {
        val stem = name.substringBeforeLast('.')
        return listOf(stem, stem.replace(EDIT_NUMBER, "")).filter { it.isNotBlank() }.distinct()
    }

    private fun heldIn(area: Area, held: Trash.Held): Set<String> = when (area) {
        Area.PHOTOS -> held.photos
        Area.ATTACHMENTS -> held.attachments
        Area.AUDIO -> held.audio
    }

    /** Whether [name] begins with [held] itself or with one of its stems. */
    private fun madeFrom(name: String, held: String): Boolean =
        name.startsWith(held) || stemsOf(held).any { name.startsWith(it) }

    /** The first rule that keeps [file] in [area], or ORPHAN. */
    fun verdict(area: Area, file: Listed, refs: References, claims: Claims, nowMs: Long): Verdict {
        val name = file.name
        if (isReserved(name)) return Verdict.RESERVED
        if (!isOld(file.modifiedMs, nowMs)) return Verdict.YOUNG
        val held = heldIn(area, refs.held)
        if (name in held) return Verdict.NAMED
        if (held.any { name.startsWith(it) } || (area == Area.AUDIO && held.any { madeFrom(name, it) })) {
            return Verdict.DERIVED
        }
        // A blank id would match every name: then nothing is an orphan.
        if (refs.ids.any { name.startsWith(it) } || claims.ids.any { name.startsWith(it) }) {
            return Verdict.MEETING_ID
        }
        if (claims.names.any { madeFrom(name, it) }) return Verdict.CLAIMED
        return Verdict.ORPHAN
    }

    /** The orphans among [listed], oldest first, [MAX_PER_PASS] in all at most. */
    fun orphans(listed: Map<Area, List<Listed>>, refs: References, claims: Claims, nowMs: Long): List<Planned> =
        listed.flatMap { (area, files) ->
            files.filter { verdict(area, it, refs, claims, nowMs) == Verdict.ORPHAN }.map { Planned(area, it) }
        }.sortedBy { it.file.modifiedMs }.take(MAX_PER_PASS)

    /**
     * Deletes [file] from [dir] when it is still a regular file with the
     * time and length it was listed with, and still old at [nowMs]. Whether
     * it went.
     */
    fun deleteIfUnchanged(dir: File, file: Listed, nowMs: Long): Boolean {
        if (!SafeFiles.isPlainName(file.name)) return false
        val target = File(dir, file.name)
        if (!target.isFile) return false
        val modified = target.lastModified()
        if (modified != file.modifiedMs || target.length() != file.length) return false
        if (!isOld(modified, nowMs)) return false
        return target.delete()
    }

    private const val MEETING_SUFFIX = ".json"
}
