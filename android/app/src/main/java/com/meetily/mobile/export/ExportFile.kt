package com.meetily.mobile.export

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import androidx.annotation.WorkerThread
import com.meetily.mobile.data.ImportIntake
import com.meetily.mobile.data.PickedFile
import java.io.Closeable
import java.io.FilterOutputStream
import java.io.OutputStream

/**
 * The one place that opens the document an export is written to: the
 * calendar, Markdown, PDF, Word and subtitle files of a meeting, the
 * follow-ups' calendar, the zip of selected meetings, the library's files
 * and a backup. The user may pick a document that already exists, and the
 * export then has to replace it: what is written is all it holds afterwards.
 * Since Android 10 a document opened for plain writing keeps its old length,
 * so an export shorter than the one before it would leave that one's end
 * behind it. A test scans the sources so that no other call opens one.
 */
object ExportFile {

    /**
     * The modes asked for, in this order, until the provider takes one:
     * write and empty, the same with reading (some providers know only that
     * one), and plain writing, which every provider was asked for before.
     */
    internal val MODES = listOf("wt", "rwt", "w")

    /** A document opened for writing, before anything is written to it. */
    internal interface Opened : Closeable {

        /** The bytes in the file behind it; -1 when that is no file but a pipe, as to a cloud provider. */
        fun size(): Long

        /** Shortens that file to nothing; throws when it cannot be. */
        fun empty()

        /** What the export is written to. Closing it closes the document. */
        fun stream(): OutputStream
    }

    /**
     * Opens [uri] for an export, with nothing left in it of what it held.
     * Null when it is not the content address of another app's provider
     * (ImportIntake.isAcceptable), when the provider gave nothing, or when it
     * gave a file that cannot be shortened: that is refused, not written over
     * the start of. Throws what the provider threw when it takes none of
     * [MODES]. The caller closes the stream.
     */
    @WorkerThread
    fun open(context: Context, uri: Uri): OutputStream? {
        if (!ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) return null
        val resolver = context.contentResolver
        return openEmpty { mode -> resolver.openFileDescriptor(uri, mode)?.let { Descriptor(it) } }
            ?.stream()
    }

    /**
     * The first document [openIn] gives, over [MODES], that is empty or could
     * be emptied here. Providers turn down a mode they do not know in every
     * way there is (an exception of any kind, or no document), so any of them
     * leads to the next mode. One that takes a mode and leaves the old bytes
     * in the file has them removed here. Null when the last mode gave no
     * document or one that cannot be emptied; when it threw, that is thrown.
     */
    internal fun <T : Opened> openEmpty(openIn: (mode: String) -> T?): T? {
        var failure: Exception? = null
        for (mode in MODES) {
            failure = null
            try {
                val opened = openIn(mode) ?: continue
                if (emptied(opened)) return opened
                opened.close()
            } catch (e: Exception) {
                failure = e
            }
        }
        failure?.let { throw it }
        return null
    }

    /** True once [opened] holds nothing, or is a pipe, where there is nothing to shorten. */
    private fun emptied(opened: Opened): Boolean =
        try {
            if (opened.size() > 0) opened.empty()
            opened.size() <= 0
        } catch (_: Exception) {
            false
        }

    /**
     * Whether the document at [uri] holds nothing. An export that was called
     * off, or failed before it wrote anything, deletes the document only
     * then: it is the one the picker has just made. One that holds something
     * was there before, and stays; so does one that may.
     */
    @WorkerThread
    fun isEmpty(context: Context, uri: Uri): Boolean {
        if (!ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) return false
        val resolver = context.contentResolver
        return isEmpty(
            reported = {
                resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { row ->
                    val size = row.getColumnIndex(OpenableColumns.SIZE)
                    if (size >= 0 && row.moveToFirst() && !row.isNull(size)) row.getLong(size) else null
                }
            },
            firstByte = { PickedFile.open(context, uri)?.use { it.read() } }
        )
    }

    /**
     * The rule for [isEmpty]. [reported] is the size the provider states,
     * null or below 0 for none. [firstByte] is a first read, -1 at the end
     * of the document, null when it gave no stream. A size above 0 is taken
     * as it is; otherwise the read has a say, because some providers state 0
     * for a size they do not know. A document that cannot be read is empty
     * only when its size is stated to be 0.
     */
    internal fun isEmpty(reported: () -> Long?, firstByte: () -> Int?): Boolean {
        fun stated(): Long = ImportIntake.guarded(null, reported) ?: -1L
        if (stated() > 0L) return false
        val byte = ImportIntake.guarded(null, firstByte)
        if (byte != null && byte >= 0) return false
        // Asked again: a read from a cloud provider can take a while, and
        // the user may have picked the same document once more meanwhile.
        val size = stated()
        return if (byte == null) size == 0L else size <= 0L
    }

    /** Passes on what is written to [out], and first says that writing has [begun]. */
    class Watched(out: OutputStream, private val begun: () -> Unit) : FilterOutputStream(out) {
        override fun write(b: Int) {
            begun()
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > 0) begun()
            out.write(b, off, len)
        }
    }

    private class Descriptor(private val pfd: ParcelFileDescriptor) : Opened {
        override fun size(): Long = pfd.statSize
        override fun empty() = Os.ftruncate(pfd.fileDescriptor, 0L)
        override fun stream(): OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
        override fun close() = pfd.close()
    }
}
