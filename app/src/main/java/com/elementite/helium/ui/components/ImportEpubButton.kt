package com.elementite.helium.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ImportEpubButton(
    isReadingMetadata: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FloatingActionButton(
        onClick = onClick
    ) {
        if (isReadingMetadata) {
            CircularProgressIndicator(
                modifier = modifier.padding(12.dp), strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = Icons.Default.Add, contentDescription = "Import EPUBs"
            )
        }
    }
}
