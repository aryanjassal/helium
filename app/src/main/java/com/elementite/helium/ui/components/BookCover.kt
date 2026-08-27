package com.elementite.helium.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.elementite.helium.model.Book

@Composable
fun BookCover(book: Book?, isLoading: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cover = remember(book?.coverFileName) {
        book?.coverFileName?.let { name ->
            BitmapFactory.decodeFile(context.filesDir.resolve("covers").resolve(name).absolutePath)?.asImageBitmap()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            cover != null -> Image(cover, "Cover of ${book?.title}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            isLoading -> CircularProgressIndicator()
            else -> Icon(Icons.Default.LocalLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
