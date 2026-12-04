package com.meetily.mobile.data

import java.io.File
import java.util.UUID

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
