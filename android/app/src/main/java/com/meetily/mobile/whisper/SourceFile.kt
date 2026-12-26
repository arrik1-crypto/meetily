package com.meetily.mobile.whisper

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import com.meetily.mobile.R
import com.meetily.mobile.data.ForeignSource
import com.meetily.mobile.data.ForeignSource.End
import com.meetily.mobile.data.ImportIntake
import com.meetily.mobile.data.ImportSpace
import java.io.File
import java.io.IOException

/**
 * What an import asks of the file it was handed while that is still another
 * app's: its name and type, its length, a copy and, when it could not be
 * copied, its sound. Each is a step of ForeignSource, so that neither Cancel
 * nor the work waiting behind the import depends on that app answering. One
 * of Recap's own files (a queued copy, a recording) needs none of that and
 * is read right here.
 *
 * A step is handed the application, the address and its own work file, and
 * nothing else: when its source never answers, it is still there after the
 * screen or the run it was for has gone. Blocking: call from a worker
 * thread.
 */
object SourceFile {

    /** What the provider calls the file and what type it reports, null for what it did not say. */
    class Named(val name: String?, val type: String?)

    /** Asks for the name and the type of [uri], a file of another app. */
    fun named(context: Context, uri: Uri, cancelled: () -> Boolean): End<Named> {
        val app = context.applicationContext
        return ForeignSource.shared.run(cancelled) { step ->
            // Whatever asking throws, the file just has no name from its
            // provider, or no type.
            val name = ImportIntake.guarded<String?>(null) { displayName(app, uri, step) }
            step.check()
            Named(name, ImportIntake.guarded<String?>(null) { app.contentResolver.getType(uri) })
        }
    }

    private fun displayName(app: Context, uri: Uri, step: ForeignSource.Step<*>): String? {
        val signal = CancellationSignal()
        step.ifStuck { signal.cancel() }
        return app.contentResolver.query(uri, null, null, null, null, signal)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }

    /** The length the file states for itself, in ms; -1 when it states none or cannot be read. */
    fun lengthMs(context: Context, uri: Uri, cancelled: () -> Boolean): End<Long> {
        val app = context.applicationContext
        if (!MediaOpen.isForeign(app, uri)) return End.Done(statedLength(app, uri, null))
        return ForeignSource.shared.run(cancelled) { step -> statedLength(app, uri, step) }
    }

    private fun statedLength(app: Context, uri: Uri, step: ForeignSource.Step<*>?): Long = try {
        val mmr = MediaMetadataRetriever()
        try {
            MediaOpen.into(mmr, app, uri, step)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
        } finally {
            mmr.release()
        }
    } catch (_: Throwable) {
        -1L
    }

    /**
     * Copies [uri] into [work], a new file that nothing else writes. The
     * source says how long it is, or does not, or never ends: the copy stops
     * at what the phone has room for less a reserve (ImportSpace), and at
     * Cancel. What a copy that ended otherwise than as Done and DONE left in
     * [work] is the caller's to delete, if there is any.
     */
    fun copy(
        context: Context,
        uri: Uri,
        work: File,
        cancelled: () -> Boolean
    ): End<ImportSpace.End> {
        val app = context.applicationContext
        if (MediaOpen.isForeign(app, uri)) {
            return ForeignSource.shared.run(cancelled, work) { step ->
                copyInto(work, app, uri, step) { step.stopped }
            }
        }
        return try {
            End.Done(copyInto(work, app, uri, null, cancelled))
        } catch (t: Throwable) {
            End.Failed(t)
        }
    }

    private fun copyInto(
        work: File,
        app: Context,
        uri: Uri,
        step: ForeignSource.Step<*>?,
        cancelled: () -> Boolean
    ): ImportSpace.End {
        val meter = ImportSpace.meterFor(work.parentFile)
        return MediaOpen.stream(app, uri, step).use { src ->
            if (!ImportSpace.fits(src.length, meter.limit)) {
                ImportSpace.End.NO_SPACE
            } else {
                work.outputStream().use { out ->
                    // The file of a copy that is stuck is deleted when it is
                    // given up, but still open here: this frees its space.
                    step?.ifStuck { out.channel.truncate(0L) }
                    ImportSpace.copy(src.stream, out, meter, cancelled)
                }
            }
        }
    }

    /** Sound for the worker to deal with, or how far the decoder is when there is none. */
    private class Decoded(val pcm: FloatArray?, val percent: Int)

    /**
     * AudioFileDecoder.decode, wherever the file is. Another app's file is
     * decoded in a step, which hands the sound over: [onPcm] and [onProgress]
     * are called on this thread either way. It is always read from its start
     * ([startUs] is for a transcript carried on with, which has the
     * recording in Recap). Throws what the decoder throws, and with fixed
     * words when the other app stopped answering.
     */
    fun decode(
        context: Context,
        uri: Uri,
        onPcm: (FloatArray) -> Unit,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean,
        startUs: Long = 0L,
        onStartUs: ((Long) -> Unit)? = null
    ): Long {
        if (!MediaOpen.isForeign(context, uri)) {
            return AudioFileDecoder.decode(
                context, uri, onPcm, onProgress, cancelled, startUs, onStartUs
            )
        }
        val app = context.applicationContext
        val end = ForeignSource.shared.run<Decoded, Long>(
            cancelled,
            take = { if (it.pcm != null) onPcm(it.pcm) else onProgress(it.percent) }
        ) { step ->
            AudioFileDecoder.decode(
                app,
                uri,
                onPcm = { step.give(Decoded(it, 0)) },
                onProgress = { step.give(Decoded(null, it)) },
                cancelled = { step.stopped },
                step = step
            )
        }
        return when (end) {
            is End.Done -> end.value
            is End.Failed -> throw end.error
            // As the decoder returns on a cancel, with the length unknown.
            End.Cancelled -> -1L
            End.Silent -> throw IOException(context.getString(R.string.import_sub_unreadable))
        }
    }
}
