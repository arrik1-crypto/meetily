package com.meetily.mobile.export

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.annotation.WorkerThread
import com.meetily.mobile.data.ImportIntake
import java.io.Closeable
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

    private class Descriptor(private val pfd: ParcelFileDescriptor) : Opened {
        override fun size(): Long = pfd.statSize
        override fun empty() = Os.ftruncate(pfd.fileDescriptor, 0L)
        override fun stream(): OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
        override fun close() = pfd.close()
    }
}
