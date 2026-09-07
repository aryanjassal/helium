package com.elementite.helium.ui.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elementite.helium.R
import com.elementite.helium.ui.components.BookItem
import com.elementite.helium.ui.components.BookItemLayout
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun LibraryPageContent(
    entries: List<LibraryEntry>,
    state: LibraryUiState,
    @StringRes emptyMessage: Int,
    onOpenBook: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onHighlightShown: () -> Unit
) {
    if (entries.isEmpty()) {
        EmptyLibrary(stringResource(if (state.allBooks.isEmpty()) R.string.empty_library else emptyMessage))
    } else {
        LibraryEntries(entries, state, onOpenBook, onOpenSeries, onHighlightShown)
    }
}

@Composable
private fun LibraryEntries(
    entries: List<LibraryEntry>,
    state: LibraryUiState,
    onOpenBook: (String) -> Unit,
    onOpenSeries: (String) -> Unit,
    onHighlightShown: () -> Unit
) {
    val highlightedIndex = state.highlightedBookId?.let { id ->
        entries.indexOfFirst { it is LibraryEntry.BookEntry && it.book.id == id }.takeIf { it >= 0 }
    }
    if (state.displayMode == LibraryDisplayMode.TILES) {
        val gridState = rememberLazyGridState()
        LaunchedEffect(highlightedIndex) {
            if (highlightedIndex != null) {
                gridState.animateScrollToItem(highlightedIndex)
                delay(1800.milliseconds)
                onHighlightShown()
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            modifier = Modifier.fillMaxSize(),
            state = gridState,
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            items(entries, key = { it.key }) {
                LibraryBookItem(it, state, BookItemLayout.CARD, onOpenBook, onOpenSeries)
            }
        }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(highlightedIndex) {
            if (highlightedIndex != null) {
                listState.animateScrollToItem(highlightedIndex)
                delay(1800.milliseconds)
                onHighlightShown()
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(entries, key = { it.key }) {
                LibraryBookItem(it, state, BookItemLayout.ROW, onOpenBook, onOpenSeries)
            }
        }
    }
}

@Composable
private fun LibraryBookItem(
    entry: LibraryEntry,
    state: LibraryUiState,
    layout: BookItemLayout,
    onBook: (String) -> Unit,
    onSeries: (String) -> Unit
) {
    val book = when (entry) {
        is LibraryEntry.BookEntry -> entry.book
        is LibraryEntry.SeriesEntry -> entry.series.coverBook
    }
    val title = if (entry is LibraryEntry.SeriesEntry) entry.series.name else book?.title.orEmpty()
    val supportingText = if (entry is LibraryEntry.SeriesEntry) {
        pluralStringResource(R.plurals.book_count, entry.series.books.size, entry.series.books.size)
    } else {
        book?.authors?.joinToString { it.name }.orEmpty()
            .ifBlank { stringResource(R.string.unknown_author) }
    }
    BookItem(
        book = book,
        title = title,
        supportingText = supportingText,
        layout = layout,
        isCoverLoading = book?.id in state.coverLoadingBookIds,
        onClick = {
            when (entry) {
                is LibraryEntry.BookEntry -> onBook(entry.book.id)
                is LibraryEntry.SeriesEntry -> onSeries(entry.series.name)
            }
        },
        highlighted = entry is LibraryEntry.BookEntry && entry.book.id == state.highlightedBookId
    )
}

@Composable
private fun EmptyLibrary(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Text(message, Modifier.padding(24.dp))
    }
}
