package com.elementite.helium.data.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

class EpubSourceInspector(private val contentResolver: ContentResolver) {
    suspend fun inspect(uri: Uri): SelectedEpubSource = withContext(Dispatchers.IO) {
        var displayName: String? = null
        var lastModified: Long? = null

        // Extract file name and last modified information from disk
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)

                if (nameIndex >= 0) {
                    displayName = cursor.getString(nameIndex)
                }

                val modifiedIndex =
                    cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) {
                    lastModified = cursor.getLong(modifiedIndex)
                }
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        var exactSize = 0L

        // Stream the file content to compute the SHA-256 hash
        contentResolver.openInputStream(uri)
            .use { input ->
                requireNotNull(input) { "The selected EPUB could not be opened" }

                val buffer = ByteArray(64 * 1024)

                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }

                    digest.update(buffer, 0, read)
                    exactSize += read
                }
            }

        val hash = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

        // Generate an object with the retrieved data
        SelectedEpubSource(
            uri = uri,
            displayName = displayName ?: uri.lastPathSegment ?: "Unknown EPUB",
            exactFileSize = exactSize,
            lastModified = lastModified,
            contentHash = hash,
        )
    }
}