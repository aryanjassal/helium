package com.elementite.helium.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

private const val EPUB_MIME_TYPE = "application/epub+zip"

@Composable
fun EpubImportFab(
    isImporting: Boolean,
    onEpubsSelected: (List<Uri>) -> Unit,
    modifier: Modifier = Modifier
) {
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = onEpubsSelected
    )
    ImportEpubButton(
        isReadingMetadata = isImporting,
        onClick = { picker.launch(arrayOf(EPUB_MIME_TYPE)) },
        modifier = modifier
    )
}
