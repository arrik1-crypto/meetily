package com.meetily.mobile.data

import android.content.Context
import android.net.Uri
import androidx.annotation.WorkerThread
import java.io.InputStream

/**
 * A file picked for something other than an import: a photo or an attachment
 * for a meeting, a backup to restore. The picker is another app, and what it
 * hands back is opened with Recap's own access. So only the content address
 * of another app's provider is opened, checked each time it is
 * (ImportIntake.isAcceptable): not a file path, and not one of Recap's own
 * providers. The screens with such a picker open its files here, which a
 * test checks.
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
}
