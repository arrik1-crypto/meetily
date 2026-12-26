package com.meetily.mobile.data

import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.FutureTask

/**
 * Where a photo or a file the user adds to a meeting is written while it is
 * copied in (MeetingDetailActivity.runCopy): a folder [DIR] inside the photo
 * or attachment folder. Backups take only the top-level files of those
 * folders (BackupManager.addDir), and OrphanSweep looks at nothing else, so
 * a copy cut off by the process dying is in neither. The copy takes its own
 * name by one rename once whole, just before the meeting records it.
 *
 * Named with this process's token, so one being written now is told from
 * one an earlier process left ([sweepStale]), as VideoAudioExtractor does.
 */
object CopyAside {

    /** The folder, inside photos and attachments, that holds copies under way. */
    const val DIR = ".copying"

    private val processToken: String =
        UUID.randomUUID().toString().replace("-", "").take(12)

    /** Where [target] is written until it is whole: beside it, under this process's name. */
    fun workFileFor(target: File): File {
        val dir = File(target.parentFile, DIR)
        dir.mkdirs()
        return File(dir, "$processToken-${target.name}")
    }

    /** How a [copy] ended: the whole [file], or null; [noSpace] when the phone had no room for it. */
    class Copied(val file: File?, val noSpace: Boolean)

    /**
     * Copies what [open] gives into the file [target] names: written aside,
     * and moved into place by one rename once whole. It stops at what the
     * phone has room for less a reserve (ImportSpace), so a source that
     * never ends does not fill the phone. An empty source is no file. The
     * source is another app's: whatever is thrown here ends the copy only
     * (ImportIntake.guarded), and a copy that is not whole leaves nothing
     * behind. [target] may ask that app for the file's name. It runs on a
     * thread of its own while [open] does, so that neither waits for the
     * other's answer, which can take minutes: Recap's access to the file
     * ends with the screen it was picked in, and what is asked after that is
     * refused.
     */
    fun copy(
        open: () -> InputStream?,
        target: () -> File,
        meterFor: (File?) -> ImportSpace.Meter = ImportSpace::meterFor
    ): Copied {
        var work: File? = null
        var noSpace = false
        val file = ImportIntake.guarded<File?>(null) {
            val naming = FutureTask { target() }
            Thread(naming, "detail-file-name").start()
            val named = open()?.use { input ->
                val place = naming.get()
                val aside = workFileFor(place).also { work = it }
                val end = aside.outputStream().use { output ->
                    ImportSpace.copy(input, output, meterFor(aside.parentFile)) { false }
                }
                noSpace = end == ImportSpace.End.NO_SPACE
                place.takeIf { !noSpace && aside.length() > 0L }
            }
            named?.takeIf { work?.renameTo(it) == true }
        }
        if (file == null) work?.delete()
        return Copied(file, noSpace)
    }

    /** Whether the copy named [name] was left by a process other than [currentToken]'s. Pure. */
    internal fun isStale(name: String, currentToken: String): Boolean =
        !name.startsWith("$currentToken-")

    /** Deletes copies earlier processes left under way. From RecapApp's start-up worker. */
    fun sweepStale(filesDir: File) {
        for (area in listOf("photos", "attachments")) {
            File(File(filesDir, area), DIR).listFiles()?.forEach { file ->
                if (file.isFile && isStale(file.name, processToken)) file.delete()
            }
        }
    }
}
