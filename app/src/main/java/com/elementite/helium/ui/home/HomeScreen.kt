package com.elementite.helium.ui.home

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elementite.helium.model.Book
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.ui.components.SearchBarLibrary
import com.elementite.helium.ui.theme.GoogleSans
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onQueryChange: (String) -> Unit,
    onViewAll: () -> Unit,
    onOpenBook: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0),
//        snackbarHost = { SnackbarHost(snackbarHostState) },
//        floatingActionButton = {
//            ImportEpubButton(
//                isImporting = uiState.isImporting,
//                onClick = {
//                    if (!uiState.isImporting) {
//                        picker.launch(arrayOf("application/epub+zip"))
//                    }
//                },
//                modifier = modifier
//            )
//        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
        ) {
            SearchBarLibrary(
                query = uiState.query, onQueryChange = onQueryChange, modifier = Modifier
            )

//            when {
//                uiState.books.isNotEmpty() -> BookGrid(uiState.books)
//                uiState.query.isNotBlank() -> EmptyLibrary("No books match your search")
//                else -> EmptyLibrary("Import an EPUB to add it to your library")
//            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                ContinueReadingSection(
                    startedBooks = uiState.continueReading, onViewAll = onViewAll,
                    onOpenBook = onOpenBook
                )
                NewBooksSection(
                    newBooks = uiState.newBooks, onViewAll = onViewAll,
                    onOpenBook = onOpenBook
                )
            }
        }
    }

}

@Composable
private fun ContinueReadingSection(
    startedBooks: List<Book>, onViewAll: () -> Unit, onOpenBook: (String) -> Unit,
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
                    BookCard(book = book, onClick = { onOpenBook(book.id) })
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
                    BookCard(book = book, onClick = { onOpenBook(book.id) })
                }

                item(key = "view-all") {
                    ViewAllCard(onClick = onViewAll)
                }
            }
        }
    }
}

@Composable
private fun BookCard(book: Book, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val percentage = (book.progress * 100).roundToInt().coerceIn(0, 100)

    val context = LocalContext.current
    val cover = remember(book.coverFileName) {
        book.coverFileName?.let { fileName ->
            BitmapFactory.decodeFile(
                context.filesDir.resolve("covers").resolve(fileName).absolutePath
            )?.asImageBitmap()
        }
    }

    Column(modifier = modifier.width(180.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
        ) {
            if (cover != null) {
                Image(
                    bitmap = cover,
                    contentDescription = "Cover of ${book.title}",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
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
