package com.meetily.mobile.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * How much an import may write. A file handed to Recap is copied into its
 * storage before it is transcribed, and the source says how long it is, or
 * does not, or never ends. The copy therefore has a budget: what is free on
 * the phone less a reserve, which is kept so that a recording running at
 * the same time, and the phone itself, still have room to write. Pure
 * (java.io only), so it is unit-tested; the copies in AudioFileImporter,
 * ImportQueue and VideoAudioExtractor go through it, and those of a photo
 * or a file added to a meeting (CopyAside).
 */
object ImportSpace {

    /** Left free whatever is imported: hours of a recording made meanwhile. */
    const val RESERVE_BYTES = 100L * 1024 * 1024

    /** How much is written between two looks at the space actually free. */
    const val RECHECK_BYTES = 8L * 1024 * 1024

    /** What a copy may write when [freeBytes] are free. */
    fun budget(freeBytes: Long): Long = (freeBytes - RESERVE_BYTES).coerceAtLeast(0L)

    /** False only when the source states a size ([reportedBytes] > 0) larger than [limit]. */
    fun fits(reportedBytes: Long, limit: Long): Boolean = reportedBytes <= 0L || reportedBytes <= limit

    /**
     * Counts what one copy writes against [limit], and every [RECHECK_BYTES]
     * asks [freeBytes] again: something else (a recording, another app) may
     * have used the space meanwhile. One thread at a time.
     */
    class Meter(val limit: Long, private val freeBytes: () -> Long) {

        /** The budget ran out; every later [take] is refused too. */
        var exhausted = false
            private set

        private var total = 0L
        private var sinceCheck = 0L

        /** Whether [bytes] more may be written. Ask before writing them. */
        fun take(bytes: Int): Boolean {
            if (exhausted) return false
            total += bytes
            sinceCheck += bytes
            if (total > limit) {
                exhausted = true
                return false
            }
            if (sinceCheck >= RECHECK_BYTES) {
                sinceCheck = 0L
                if (freeBytes() < RESERVE_BYTES) {
                    exhausted = true
                    return false
                }
            }
            return true
        }
    }

    /**
     * A meter for a file written into [dir]: the space usable there now,
     * read again as the copy goes. Space that cannot be read counts as none
     * (File.getUsableSpace gives 0 then), so the copy is refused, not made
     * blind.
     */
    fun meterFor(dir: File?): Meter =
        Meter(budget(dir?.usableSpace ?: 0L)) { dir?.usableSpace ?: 0L }

    enum class End { DONE, CANCELLED, NO_SPACE }

    /**
     * Copies [input] to [output] until it ends, [cancelled] turns true
     * (asked before each read) or [meter] refuses more. Closes neither
     * stream and deletes nothing: the caller owns the file and removes what
     * a copy that did not end as DONE left of it.
     */
    fun copy(
        input: InputStream,
        output: OutputStream,
        meter: Meter,
        cancelled: () -> Boolean
    ): End {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (cancelled()) return End.CANCELLED
            val n = input.read(buffer)
            if (n < 0) return End.DONE
            if (!meter.take(n)) return End.NO_SPACE
            output.write(buffer, 0, n)
        }
    }
}
