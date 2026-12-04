package com.meetily.mobile.whisper

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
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

    /** Gives [extractor] the sound or video at [uri]; throws when it cannot be opened. */
    @Throws(IOException::class)
    fun into(extractor: MediaExtractor, context: Context, uri: Uri) {
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            // The reader keeps its own copy of the descriptor, so ours is
            // closed straight after, as the platform does on this path.
            Source.CONTENT ->
                context.contentResolver.openAssetFileDescriptor(uri, "r")
                    ?.use { extractor.setDataSource(it) }
                    ?: throw FileNotFoundException(MSG_NOT_OPENED)
            Source.OWN_FILE ->
                FileInputStream(File(uri.path.orEmpty())).use { extractor.setDataSource(it.fd) }
            Source.REFUSED -> throw IOException(MSG_REFUSED)
        }
    }

    /** The same for [retriever], which reads a file's length. */
    @Throws(IOException::class)
    fun into(retriever: MediaMetadataRetriever, context: Context, uri: Uri) {
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            Source.CONTENT ->
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    // The declared length, as the platform does: a provider
                    // may serve one part of a larger file.
                    if (afd.declaredLength < 0) {
                        retriever.setDataSource(afd.fileDescriptor)
                    } else {
                        retriever.setDataSource(
                            afd.fileDescriptor, afd.startOffset, afd.declaredLength
                        )
                    }
                } ?: throw FileNotFoundException(MSG_NOT_OPENED)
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

    /** Opens [uri] for copying; throws when it cannot be opened. */
    @Throws(IOException::class)
    fun stream(context: Context, uri: Uri): Opened =
        when (sourceOf(uri.scheme, uri.path, ownRoots(context))) {
            Source.CONTENT -> {
                val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
                    ?: throw FileNotFoundException(MSG_NOT_OPENED)
                try {
                    // The stream owns the descriptor from here on.
                    Opened(afd.createInputStream(), afd.length)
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
