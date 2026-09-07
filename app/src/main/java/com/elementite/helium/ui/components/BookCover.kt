package com.elementite.helium.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.elementite.helium.model.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface CoverLoadState {
    data object Empty : CoverLoadState
    data object Loading : CoverLoadState
    data class Loaded(val bitmap: ImageBitmap) : CoverLoadState
}

private object CoverCache {
    private val bitmaps = LruCache<String, ImageBitmap>(24)

    suspend fun load(path: String): ImageBitmap? {
        synchronized(bitmaps) { bitmaps.get(path) }?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(path)?.asImageBitmap()
        } ?: return null
        synchronized(bitmaps) { bitmaps.put(path, bitmap) }
        return bitmap
    }
}

@Composable
fun rememberBookCover(book: Book?): CoverLoadState {
    val context = LocalContext.current
    val path = book?.coverFileName?.let { context.filesDir.resolve("covers").resolve(it).absolutePath }
    val state by produceState<CoverLoadState>(
        initialValue = if (path == null) CoverLoadState.Empty else CoverLoadState.Loading,
        key1 = path
    ) {
        value = if (path == null) CoverLoadState.Empty
        else CoverCache.load(path)?.let(CoverLoadState::Loaded) ?: CoverLoadState.Empty
    }
    return state
}

@Composable
fun BookCover(book: Book?, isLoading: Boolean, modifier: Modifier = Modifier) {
    val cover = rememberBookCover(book)
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            cover is CoverLoadState.Loaded -> Image(
                cover.bitmap,
                book?.title?.let { androidx.compose.ui.res.stringResource(com.elementite.helium.R.string.cover_of, it) },
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            isLoading || cover is CoverLoadState.Loading -> CircularProgressIndicator()
            else -> Icon(Icons.Default.LocalLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
