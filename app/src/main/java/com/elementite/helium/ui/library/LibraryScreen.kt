package com.elementite.helium.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elementite.helium.model.Book
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.ui.components.BookCover
import com.elementite.helium.ui.components.ImportEpubButton
import com.elementite.helium.ui.components.SearchBarLibrary
import com.elementite.helium.ui.theme.GoogleSans
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onQueryChange: (String) -> Unit,
    onSearchResult: (String) -> Unit,
    onSortChange: (LibrarySort) -> Unit,
    onDisplayModeChange: (LibraryDisplayMode) -> Unit,
    onGroupingChange: (LibraryGrouping) -> Unit,
    onAllBooksStatusToggle: (ReadingStatus) -> Unit,
    onSeriesStatusToggle: (ReadingStatus) -> Unit,
    onOpenSeries: (String) -> Unit,
    onCloseSeries: () -> Unit,
    onHighlightShown: () -> Unit,
    onImportEpubs: (List<android.net.Uri>) -> Unit,
    onMessageShown: () -> Unit,
    onOpenBook: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onImportEpubs)
    LaunchedEffect(uiState.message) {
        uiState.message?.let { snackbar.showSnackbar(it); onMessageShown() }
    }
    Scaffold(
        modifier = modifier.fillMaxSize(), contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ImportEpubButton(uiState.isReadingMetadata, { picker.launch(arrayOf("application/epub+zip")) })
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SearchBarLibrary(uiState.query, uiState.searchResults, onQueryChange, { onSearchResult(it.id) })
            val pagerState = rememberPagerState(
                initialPage = if (uiState.grouping == LibraryGrouping.ALL_BOOKS) 0 else 1,
                pageCount = { 2 }
            )
            val pagerScope = rememberCoroutineScope()
            LaunchedEffect(uiState.grouping) {
                val page = if (uiState.grouping == LibraryGrouping.ALL_BOOKS) 0 else 1
                if (pagerState.currentPage != page) pagerState.animateScrollToPage(page)
            }
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { page ->
                    onGroupingChange(if (page == 0) LibraryGrouping.ALL_BOOKS else LibraryGrouping.SERIES)
                }
            }
            PrimaryTabRow(selectedTabIndex = pagerState.currentPage) {
                listOf("All Books", "Series").forEachIndexed { index, label ->
                    Tab(
                        selected = pagerState.currentPage == index,
                        onClick = { pagerScope.launch { pagerState.animateScrollToPage(index) } },
                        text = { Text(label) }
                    )
                }
            }
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                if (page == 0) {
                    Column(Modifier.fillMaxSize()) {
                        AllBooksControls(uiState, onSortChange, onDisplayModeChange, onAllBooksStatusToggle)
                        LibraryPageContent(uiState.allBookEntries, uiState, "No books match these filters", onOpenBook, onOpenSeries, onHighlightShown)
                    }
                } else {
                    AnimatedContent(
                        targetState = uiState.activeSeries,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            if (targetState != null) {
                                slideInHorizontally(tween(280)) { it } togetherWith slideOutHorizontally(tween(280)) { -it }
                            } else {
                                slideInHorizontally(tween(280)) { -it } togetherWith slideOutHorizontally(tween(280)) { it }
                            }
                        },
                        label = "series-detail"
                    ) { activeSeries ->
                        if (activeSeries == null) {
                            Column(Modifier.fillMaxSize()) {
                                SeriesIndexControls(uiState, onSortChange, onDisplayModeChange)
                                LibraryPageContent(uiState.seriesEntries, uiState, "No series available", onOpenBook, onOpenSeries, onHighlightShown)
                            }
                        } else {
                            val seriesGroup = uiState.seriesEntries
                                .filterIsInstance<LibraryEntry.SeriesEntry>()
                                .firstOrNull { it.series.name.equals(activeSeries, ignoreCase = true) }
                                ?.series
                            Column(Modifier.fillMaxSize()) {
                                SeriesHeader(activeSeries, seriesGroup?.books?.size ?: 0, onCloseSeries)
                                HorizontalDivider()
                                SeriesDetailControls(uiState, onSortChange, onDisplayModeChange, onSeriesStatusToggle)
                                LibraryPageContent(uiState.entries, uiState, "No books match these filters", onOpenBook, onOpenSeries, onHighlightShown)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryControlBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content
    )
}

@Composable private fun SortControl(state: LibraryUiState, onSort: (LibrarySort) -> Unit) = AssistChip(
    onClick = { onSort(if (state.sort == LibrarySort.TITLE_ASCENDING) LibrarySort.TITLE_DESCENDING else LibrarySort.TITLE_ASCENDING) },
    label = { Text(if (state.sort == LibrarySort.TITLE_ASCENDING) "A–Z" else "Z–A") },
    leadingIcon = { Icon(Icons.Default.SortByAlpha, null) }
)

@Composable private fun DisplayModeControl(state: LibraryUiState, onDisplay: (LibraryDisplayMode) -> Unit) = AssistChip(
    onClick = { onDisplay(if (state.displayMode == LibraryDisplayMode.TILES) LibraryDisplayMode.LIST else LibraryDisplayMode.TILES) },
    label = { Text(if (state.displayMode == LibraryDisplayMode.TILES) "Tiles" else "List") },
    leadingIcon = { Icon(if (state.displayMode == LibraryDisplayMode.TILES) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList, null) }
)

@Composable private fun AllBooksControls(state: LibraryUiState, onSort: (LibrarySort) -> Unit, onDisplay: (LibraryDisplayMode) -> Unit, onStatus: (ReadingStatus) -> Unit) =
    LibraryControlBar { SortControl(state, onSort); DisplayModeControl(state, onDisplay); StatusFilterControl(state.allBookStatuses, onStatus) }

@Composable private fun SeriesIndexControls(state: LibraryUiState, onSort: (LibrarySort) -> Unit, onDisplay: (LibraryDisplayMode) -> Unit) =
    LibraryControlBar { SortControl(state, onSort); DisplayModeControl(state, onDisplay) }

@Composable private fun SeriesDetailControls(state: LibraryUiState, onSort: (LibrarySort) -> Unit, onDisplay: (LibraryDisplayMode) -> Unit, onStatus: (ReadingStatus) -> Unit) =
    LibraryControlBar { SortControl(state, onSort); DisplayModeControl(state, onDisplay); StatusFilterControl(state.seriesDetailStatuses, onStatus) }

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun StatusFilterControl(statuses: Set<ReadingStatus>, onStatus: (ReadingStatus) -> Unit) {
    var filtersOpen by remember { mutableStateOf(false) }
    FilterChip(
        selected = statuses.isNotEmpty(), onClick = { filtersOpen = true },
        label = { Text("Status${if (statuses.isEmpty()) "" else " (${statuses.size})"}") },
        leadingIcon = { Icon(Icons.Default.FilterList, null) }
    )
    if (filtersOpen) {
        ModalBottomSheet(onDismissRequest = { filtersOpen = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
                Text("Reading status", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                ReadingStatus.entries.forEach { status ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onStatus(status) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(status in statuses, onCheckedChange = { onStatus(status) })
                        Spacer(Modifier.width(12.dp))
                        Text(status.displayName())
                    }
                }
                TextButton(onClick = {
                    statuses.toList().forEach(onStatus)
                    filtersOpen = false
                }) { Text("Clear filters") }
            }
        }
    }
}

@Composable
private fun SeriesHeader(name: String, bookCount: Int, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onBack).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "All series")
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("$bookCount ${if (bookCount == 1) "book" else "books"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LibraryPageContent(
    entries: List<LibraryEntry>, state: LibraryUiState, emptyMessage: String,
    onOpenBook: (String) -> Unit, onOpenSeries: (String) -> Unit, onHighlightShown: () -> Unit
) {
    if (entries.isEmpty()) EmptyLibrary(if (state.allBooks.isEmpty()) "Import an EPUB to add it to your library" else emptyMessage)
    else LibraryEntries(entries, state, onOpenBook, onOpenSeries, onHighlightShown)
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
        LaunchedEffect(highlightedIndex) { if (highlightedIndex != null) { gridState.animateScrollToItem(highlightedIndex); delay(1800); onHighlightShown() } }
        LazyVerticalGrid(
            GridCells.Adaptive(140.dp), Modifier.fillMaxSize(), state = gridState,
            contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) { items(entries, key = { it.key }) { EntryTile(it, state, onOpenBook, onOpenSeries) } }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(highlightedIndex) { if (highlightedIndex != null) { listState.animateScrollToItem(highlightedIndex); delay(1800); onHighlightShown() } }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries, key = { it.key }) { EntryRow(it, state, onOpenBook, onOpenSeries) }
        }
    }
}

@Composable
private fun EntryTile(entry: LibraryEntry, state: LibraryUiState, onBook: (String) -> Unit, onSeries: (String) -> Unit) {
    val book = when (entry) { is LibraryEntry.BookEntry -> entry.book; is LibraryEntry.SeriesEntry -> entry.series.coverBook }
    val highlighted = entry is LibraryEntry.BookEntry && entry.book.id == state.highlightedBookId
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = { if (entry is LibraryEntry.BookEntry) onBook(entry.book.id) else onSeries((entry as LibraryEntry.SeriesEntry).series.name) },
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            border = if (highlighted) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null
        ) { BookCover(book, book?.id in state.coverLoadingBookIds, Modifier.fillMaxSize()) }
        Text(if (entry is LibraryEntry.SeriesEntry) entry.series.name else book?.title.orEmpty(), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (entry is LibraryEntry.SeriesEntry) "${entry.series.books.size} books" else book?.authors?.joinToString { it.name }.orEmpty().ifBlank { "Unknown author" },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
        )
    }
}

@Composable
private fun EntryRow(entry: LibraryEntry, state: LibraryUiState, onBook: (String) -> Unit, onSeries: (String) -> Unit) {
    val book = when (entry) { is LibraryEntry.BookEntry -> entry.book; is LibraryEntry.SeriesEntry -> entry.series.coverBook }
    val highlighted = entry is LibraryEntry.BookEntry && entry.book.id == state.highlightedBookId
    Card(
        onClick = { if (entry is LibraryEntry.BookEntry) onBook(entry.book.id) else onSeries((entry as LibraryEntry.SeriesEntry).series.name) },
        modifier = Modifier.fillMaxWidth(), border = if (highlighted) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            BookCover(book, book?.id in state.coverLoadingBookIds, Modifier.width(52.dp).height(78.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(if (entry is LibraryEntry.SeriesEntry) entry.series.name else book?.title.orEmpty(), fontWeight = FontWeight.SemiBold)
                Text(if (entry is LibraryEntry.SeriesEntry) "${entry.series.books.size} books" else book?.authors?.joinToString { it.name }.orEmpty().ifBlank { "Unknown author" }, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable private fun EmptyLibrary(message: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(message, Modifier.padding(24.dp)) }
private fun ReadingStatus.displayName() = name.lowercase().replaceFirstChar { it.uppercase() }
