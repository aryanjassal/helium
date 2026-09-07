package com.elementite.helium.ui.home

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.elementite.helium.R
import com.elementite.helium.model.Book
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.ui.components.SearchBarLibrary
import com.elementite.helium.ui.components.BookItem
import com.elementite.helium.ui.components.BookItemLayout
import com.elementite.helium.ui.components.EpubImportFab
import com.elementite.helium.ui.theme.GoogleSans
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    searchQuery: String,
    searchResults: List<Book>,
    onQueryChange: (String) -> Unit,
    onSearchResult: (String) -> Unit,
    isReadingMetadata: Boolean,
    coverLoadingBookIds: Set<String>,
    onImportEpubs: (List<Uri>) -> Unit,
    onViewAll: () -> Unit,
    onOpenBook: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = {
            EpubImportFab(isReadingMetadata, onImportEpubs)
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
        ) {
            SearchBarLibrary(
                query = searchQuery,
                results = searchResults,
                onQueryChange = onQueryChange,
                onResultClick = { onSearchResult(it.id) },
                modifier = Modifier
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                ContinueReadingSection(
                    startedBooks = uiState.continueReading, onViewAll = onViewAll,
                    onOpenBook = onOpenBook, coverLoadingBookIds = coverLoadingBookIds
                )
                NewBooksSection(
                    newBooks = uiState.newBooks, onViewAll = onViewAll,
                    onOpenBook = onOpenBook, coverLoadingBookIds = coverLoadingBookIds
                )
            }
        }
    }

}

@Composable
private fun ContinueReadingSection(
    startedBooks: List<Book>, onViewAll: () -> Unit, onOpenBook: (String) -> Unit,
    coverLoadingBookIds: Set<String>,
    modifier: Modifier = Modifier
) {
    BookShelf(
        title = stringResource(R.string.continue_reading),
        books = startedBooks,
        coverLoadingBookIds = coverLoadingBookIds,
        onOpenBook = onOpenBook,
        onViewAll = onViewAll,
        emptyContent = { ShelfActionCard(stringResource(R.string.start_reading), onViewAll) },
        modifier = modifier
    )
}


@Composable
private fun NewBooksSection(
    newBooks: List<Book>, onViewAll: () -> Unit, onOpenBook: (String) -> Unit,
    coverLoadingBookIds: Set<String>,
    modifier: Modifier = Modifier
) {
    BookShelf(
        title = stringResource(R.string.new_additions),
        books = newBooks,
        coverLoadingBookIds = coverLoadingBookIds,
        onOpenBook = onOpenBook,
        onViewAll = onViewAll,
        emptyContent = {
            Text(
                stringResource(R.string.new_additions_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )
        },
        modifier = modifier
    )
}

@Composable
private fun BookShelf(
    title: String,
    books: List<Book>,
    coverLoadingBookIds: Set<String>,
    onOpenBook: (String) -> Unit,
    onViewAll: () -> Unit,
    emptyContent: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            title,
            modifier = Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GoogleSans
        )
        if (books.isEmpty()) {
            Box(Modifier.padding(horizontal = 20.dp)) { emptyContent() }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(books, key = { it.id }) { book ->
                    BookItem(
                        book = book,
                        title = book.title,
                        supportingText = book.readingProgressLabel(),
                        layout = BookItemLayout.CARD,
                        isCoverLoading = book.id in coverLoadingBookIds,
                        onClick = { onOpenBook(book.id) },
                        modifier = Modifier.width(180.dp)
                    )
                }
                item(key = "view-all") { ShelfActionCard(stringResource(R.string.view_all), onViewAll) }
            }
        }
    }
}

@Composable
private fun ShelfActionCard(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .width(132.dp)
            .height(270.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.primary
            )

            Text(
                text = label,
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontFamily = GoogleSans
            )
        }
    }
}

@Composable
private fun Book.readingProgressLabel(): String = when (status) {
    ReadingStatus.PLANNING -> stringResource(R.string.reading_status_planned)
    ReadingStatus.FINISHED -> stringResource(R.string.reading_status_completed)
    ReadingStatus.DROPPED -> stringResource(R.string.reading_status_dropped)
    else -> stringResource(R.string.reading_progress_percent, (progress * 100).roundToInt().coerceIn(0, 100))
}
