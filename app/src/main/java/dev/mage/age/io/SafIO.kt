/*
 * Mage SSH — Storage Access Framework helpers.
 * Copyright (c) 2026 Nick Haghiri
 */

package dev.mage.age.io

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream
import java.io.OutputStream

object SafIO {
    fun openInput(
        context: Context,
        uri: Uri,
    ): InputStream =
        context.contentResolver.openInputStream(uri)
            ?: error("Unable to open the selected file for reading")

    fun openOutput(
        context: Context,
        uri: Uri,
    ): OutputStream =
        context.contentResolver.openOutputStream(uri)
            ?: error("Unable to open the selected location for writing")

    fun displayName(
        context: Context,
        uri: Uri,
    ): String? {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment
    }
}
