package com.meetily.mobile.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import java.io.InputStream

/**
 * A file picked for something other than an import: a photo or an attachment
 * for a meeting, a backup to restore. The picker is another app, and what it
 * hands back is opened with Recap's own access. So only the content address
 * of another app's provider is opened or asked for its name, checked each
 * time it is (ImportIntake.isAcceptable): not a file path, and not one of
 * Recap's own providers. The screens with such a picker open its files here,
 * which a test checks.
 */
object PickedFile {

    /**
     * What [uri] holds. Null when it is not such an address, or when its
     * provider gives no stream; the caller says the same for both. Throws
     * what the provider throws. The caller closes the stream.
     */
    @WorkerThread
    fun open(context: Context, uri: Uri): InputStream? =
        if (ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) {
            context.contentResolver.openInputStream(uri)
        } else {
            null
        }

    /**
     * What the file at [uri] is called, as its provider says: one line, of
     * bounded length, with nothing in it that hides or reorders text
     * (ImportBatch.cleanName). Failing that the end of the address, which is
     * often the name, cleaned the same way; empty when that is none either.
     * The provider answers when it likes, so never on the main thread, and
     * whatever it throws, the file just has no name from it.
     */
    @WorkerThread
    fun displayName(context: Context, uri: Uri): String =
        nameFrom(uri.lastPathSegment) {
            if (ImportIntake.isAcceptable(uri.scheme, uri.authority, context.packageName)) {
                context.contentResolver.query(uri, null, null, null, null)?.use { row ->
                    val name = row.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (name >= 0 && row.moveToFirst()) row.getString(name) else null
                }
            } else {
                null
            }
        }

    /** The rule for [displayName]; [segment] is the last part of the address. */
    internal fun nameFrom(segment: String?, reported: () -> String?): String =
        ImportIntake.guarded("") { ImportBatch.cleanName(reported().orEmpty()) }
            .ifEmpty { ImportBatch.cleanName(segment.orEmpty().substringAfterLast('/')) }
}
