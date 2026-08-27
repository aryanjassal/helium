package com.elementite.helium.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elementite.helium.model.Book
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.ui.components.SearchBarLibrary
import com.elementite.helium.ui.components.ImportEpubButton
import com.elementite.helium.ui.components.BookCover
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onImportEpubs)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = {
            ImportEpubButton(isReadingMetadata, { picker.launch(arrayOf("application/epub+zip")) })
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
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = "Continue reading",
            modifier = Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GoogleSans
        )

        if (startedBooks.isEmpty()) {
            StartReadingCard(
                onClick = onViewAll, modifier = Modifier.padding(horizontal = 20.dp)
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(
                    items = startedBooks,
                    key = { book -> book.id }) { book ->
                    BookCard(book = book, isCoverLoading = book.id in coverLoadingBookIds, onClick = { onOpenBook(book.id) })
                }

                item(key = "view-all") {
                    ViewAllCard(onClick = onViewAll)
                }
            }
        }
    }
}


@Composable
private fun NewBooksSection(
    newBooks: List<Book>, onViewAll: () -> Unit, onOpenBook: (String) -> Unit,
    coverLoadingBookIds: Set<String>,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = "New additions",
            modifier = Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = GoogleSans
        )

        if (newBooks.isEmpty()) {
            Text(
                text = "Books you upload will appear here",
                modifier = Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(
                    items = newBooks, key = { book -> book.id }) { book ->
                    BookCard(book = book, isCoverLoading = book.id in coverLoadingBookIds, onClick = { onOpenBook(book.id) })
                }

                item(key = "view-all") {
                    ViewAllCard(onClick = onViewAll)
                }
            }
        }
    }
}

@Composable
private fun BookCard(book: Book, isCoverLoading: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val percentage = (book.progress * 100).roundToInt().coerceIn(0, 100)

    Column(modifier = modifier.width(180.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
        ) {
            BookCover(book, isCoverLoading, Modifier.fillMaxSize())
        }

        Text(
            text = book.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = GoogleSans
        )

        when (book.status) {
            ReadingStatus.PLANNING -> Text(
                text = "Planned",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )

            ReadingStatus.FINISHED -> Text(
                text = "Completed",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )

            ReadingStatus.DROPPED -> Text(
                text = "Dropped",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )

            else -> Text(
                text = "$percentage% complete",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = GoogleSans
            )
        }

//        if (!book.isAvailable) {
//            Text(
//                text = "Source unavailable",
//                style = MaterialTheme.typography.labelSmall,
//                color = MaterialTheme.colorScheme.error,
//                fontFamily = GoogleSans
//            )
//        }
    }
}

@Composable
private fun ViewAllCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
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
                text = "View all",
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontFamily = GoogleSans
            )
        }
    }
}

@Composable
private fun StartReadingCard(
    onClick: () -> Unit, modifier: Modifier = Modifier
) {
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
                text = "Start reading",
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontFamily = GoogleSans
            )
        }
    }
}
