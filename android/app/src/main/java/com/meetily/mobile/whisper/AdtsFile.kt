package com.meetily.mobile.whisper

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * [MeetingAudioWriter]'s file: AAC frames, each behind its own ADTS header,
 * collected in memory and written about every 8 seconds.
 *
 * A write that fails keeps what it was writing, and cuts the file back to
 * the last block written whole, so it can be tried again ([flush]) and the
 * file always ends on a complete frame. The lock is there for [close] from
 * the finishing thread when the writer's own thread hangs in the encoder,
 * and for [abandon] from the main thread.
 */
internal class AdtsFile(
    private val target: File,
    private val openFile: (File) -> FileOutputStream
) {
    /** The file could not be opened or written: the storage's trouble, not the encoder's. */
    class Unwritable(cause: IOException) : Exception(cause)

    private val lock = ReentrantLock()
    private val waiting = ByteArrayOutputStream(BLOCK_BYTES + 2_048)
    private var stream: FileOutputStream? = null
    private var closed = false

    /**
     * Nothing more is written, whatever comes. Set without the lock, for a
     * thread that hangs while it holds that and may come back later.
     */
    @Volatile
    private var over = false

    /** [abandon] was called: the file itself is not wanted either. */
    @Volatile
    private var abandoned = false

    /** Bytes in the file, in blocks written whole. */
    private var written = 0L

    /**
     * There are frames in memory that are not in the file, and that [flush]
     * or [close] still writes if it can. Read without the lock: a thread
     * that hangs in a write holds that.
     */
    @Volatile
    var holdsFrames = false
        private set

    /** Opens the file, replacing what is there; does nothing once it is open. */
    fun open() {
        lock.withLock {
            if (closed || over || stream != null) return
            val opened = try {
                openFile(target)
            } catch (e: IOException) {
                throw Unwritable(e)
            }
            stream = opened
            // Made while [abandon] was called, perhaps after its caller
            // deleted the file: this one goes too.
            if (abandoned) {
                shut()
                target.delete()
            }
        }
    }

    fun add(frame: ByteArray) {
        lock.withLock {
            if (closed || over) return
            waiting.write(adtsHeader(frame.size))
            waiting.write(frame)
            holdsFrames = true
            if (waiting.size() >= BLOCK_BYTES) flush()
        }
    }

    fun flush() {
        lock.withLock {
            val out = stream ?: return
            if (closed || over || waiting.size() == 0) return
            try {
                waiting.writeTo(out)
            } catch (e: IOException) {
                cutBack(out)
                throw Unwritable(e)
            }
            written += waiting.size()
            waiting.reset()
            holdsFrames = false
        }
    }

    /** Takes a half-written block off the end again, and the write position with it. */
    private fun cutBack(out: FileOutputStream) {
        try {
            out.channel.truncate(written)
        } catch (_: IOException) {
        }
    }

    /**
     * Writes what is left and closes the file. False when that failed, or
     * when another thread was still writing after [waitMs]: that write is
     * then the last, and the file is closed by whoever comes next.
     */
    fun close(waitMs: Long): Boolean {
        if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) {
            over = true
            return false
        }
        try {
            if (closed) return true
            val ok = !over && try {
                flush()
                true
            } catch (_: Unwritable) {
                false
            }
            return shut() && ok
        } finally {
            lock.unlock()
        }
    }

    /**
     * Drops what is left and closes the file, for a recording that is thrown
     * away: once this has returned nothing opens or writes it, so the caller
     * can delete it for good. When another thread still held the file after
     * [waitMs], a write under way ends in the deleted file, and one it is
     * only opening is deleted there ([open]).
     */
    fun abandon(waitMs: Long) {
        abandoned = true
        over = true
        if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) return
        try {
            shut()
        } finally {
            lock.unlock()
        }
    }

    /** Closes the stream, for good; holding the lock. */
    private fun shut(): Boolean {
        closed = true
        waiting.reset()
        holdsFrames = false
        return try {
            stream?.close()
            true
        } catch (_: IOException) {
            false
        }
    }

    /** 7-byte ADTS header for one AAC-LC frame (16 kHz mono). */
    private fun adtsHeader(payloadLength: Int): ByteArray {
        val frameLength = payloadLength + 7
        val profile = 2 // AAC-LC
        val freqIndex = 8 // 16 kHz
        val channels = 1
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(), // MPEG-4, no CRC
            (((profile - 1) shl 6) or (freqIndex shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or ((frameLength shr 11) and 0x3)).toByte(),
            ((frameLength shr 3) and 0xFF).toByte(),
            (((frameLength and 0x7) shl 5) or 0x1F).toByte(),
            0xFC.toByte()
        )
    }

    private companion object {
        /** About 8 s of audio. */
        const val BLOCK_BYTES = 1 shl 16
    }
}
