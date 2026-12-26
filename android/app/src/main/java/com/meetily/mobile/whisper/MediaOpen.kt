package com.meetily.mobile.whisper

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import com.meetily.mobile.data.ForeignSource
import com.meetily.mobile.data.ImportIntake
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * The one place that opens an address for the platform's media readers.
 * They are only ever handed a file descriptor: of a content address, opened
 * through ContentResolver, or of one of Recap's own files. Handed an
 * address, MediaExtractor falls back to treating it as a URL to fetch when
 * ContentResolver cannot open it, and Recap must never fetch what a file
 * address names. Anything that is neither kind is refused with an
 * exception, which every caller already turns into "that file could not be
 * read". A test scans the sources so that no other call hands a reader an
 * address (MediaOpenTest).
 *
 * Another app answers for a file of its own ([isForeign]), or does not: an
 * import opens one only in a step of ForeignSource, and passes that step on
 * here (SourceFile).
 */
object MediaOpen {

    enum class Source {
        /** A content address: the provider opens it. */
        CONTENT,

        /** A file inside Recap's own storage. */
        OWN_FILE,

        /** Anything else: a web or streaming link, a resource, a file elsewhere. */
        REFUSED
    }

    /**
     * What kind of address this is, from its [scheme] and [path]. A file
     * counts only when it lies inside one of [ownRoots]. Pure.
     */
    fun sourceOf(scheme: String?, path: String?, ownRoots: List<File>): Source = when {
        scheme == "content" -> Source.CONTENT
        scheme == "file" && path != null && isInside(File(path), ownRoots) -> Source.OWN_FILE
        else -> Source.REFUSED
    }

    /**
     * Whether [file] lies inside one of [roots]. Both sides in canonical
     * form: links and ".." are followed first, and Android reaches the
     * app's own directory through a link. A path that cannot be resolved is
     * outside. Pure.
     */
    fun isInside(file: File, roots: List<File>): Boolean =
        try {
            val path = file.canonicalFile.path
            roots.any { path.startsWith(it.canonicalFile.path + File.separator) }
        } catch (_: IOException) {
            false
        }

    /** Where Recap keeps the files its own code hands to a reader. */
    fun ownRoots(context: Context): List<File> = listOf(context.filesDir, context.cacheDir)

    /** Whether [uri] is a file of another app, and not one of Recap's own. */
    fun isForeign(context: Context, uri: Uri): Boolean =
        ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)

    /**
     * What the provider of [uri] opens. When [step] is given up while the
     * provider is busy with it (fetching the file, say), it is told to stop;
     * and what it has opened by then, or opens after that, is closed.
     */
    private fun open(context: Context, uri: Uri, step: ForeignSource.Step<*>?): AssetFileDescriptor {
        val signal = step?.let { CancellationSignal() }
        step?.ifStuck { signal?.cancel() }
        val opened = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
            ?: throw FileNotFoundException(MSG_NOT_OPENED)
        try {
            // Also for a step that is stuck with it, in a reader that waits
            // for the file's start: while this is open, Recap's process
            // depends on the app that serves the file.
            step?.ifStuck(opened)
        } catch (t: Throwable) {
            try {
                opened.close()
            } catch (_: Throwable) {
            }
            throw t
        }
        return opened
    }

    /** Gives [extractor] the sound or video at [uri]; throws when it cannot be opened. */
    @Throws(IOException::class)
    fun into(
        extractor: MediaExtractor,
        context: Context,
        uri: Uri,
        step: ForeignSource.Step<*>? = null
    ) {
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            // The reader keeps its own copy of the descriptor, so ours is
            // closed straight after, as the platform does on this path.
            Source.CONTENT -> open(context, uri, step).use { extractor.setDataSource(it) }
            Source.OWN_FILE ->
                FileInputStream(File(uri.path.orEmpty())).use { extractor.setDataSource(it.fd) }
            Source.REFUSED -> throw IOException(MSG_REFUSED)
        }
    }

    /** The same for [retriever], which reads a file's length. */
    @Throws(IOException::class)
    fun into(
        retriever: MediaMetadataRetriever,
        context: Context,
        uri: Uri,
        step: ForeignSource.Step<*>? = null
    ) {
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            Source.CONTENT ->
                open(context, uri, step).use { afd ->
                    // The declared length, as the platform does: a provider
                    // may serve one part of a larger file.
                    if (afd.declaredLength < 0) {
                        retriever.setDataSource(afd.fileDescriptor)
                    } else {
                        retriever.setDataSource(
                            afd.fileDescriptor, afd.startOffset, afd.declaredLength
                        )
                    }
                }
            Source.OWN_FILE ->
                FileInputStream(File(uri.path.orEmpty())).use { retriever.setDataSource(it.fd) }
            Source.REFUSED -> throw IOException(MSG_REFUSED)
        }
    }

    /**
     * An open file: its bytes and its [length], -1 when the source does not
     * state one (a pipe). Closing it closes [stream].
     */
    class Opened(val stream: InputStream, val length: Long) : Closeable {
        override fun close() = stream.close()
    }

    /**
     * Opens [uri] for copying; throws when it cannot be opened. With a
     * [step], every read belongs to it ([ForeignSource.Step.watch]).
     */
    @Throws(IOException::class)
    fun stream(context: Context, uri: Uri, step: ForeignSource.Step<*>? = null): Opened =
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            Source.CONTENT -> {
                val afd = open(context, uri, step)
                try {
                    val length = afd.length
                    // The stream owns the descriptor from here on.
                    val input = afd.createInputStream()
                    Opened(step?.watch(input) ?: input, length)
                } catch (t: Throwable) {
                    try {
                        afd.close()
                    } catch (_: Throwable) {
                    }
                    throw t
                }
            }
            Source.OWN_FILE -> {
                val file = File(uri.path.orEmpty())
                Opened(FileInputStream(file), file.length())
            }
            Source.REFUSED -> throw IOException(MSG_REFUSED)
        }

    // Fixed words with no address in them: a message can reach the screen
    // ("Import failed: ...").
    private const val MSG_NOT_OPENED = "the file could not be opened"
    private const val MSG_REFUSED = "not a file Recap can open"
}
