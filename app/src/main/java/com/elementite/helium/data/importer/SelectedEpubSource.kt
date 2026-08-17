package com.elementite.helium.data.importer

import android.net.Uri

data class SelectedEpubSource(
    val uri: Uri,

    val displayName: String,

    val exactFileSize: Long,

    val lastModified: Long?,

    val contentHash: String
)