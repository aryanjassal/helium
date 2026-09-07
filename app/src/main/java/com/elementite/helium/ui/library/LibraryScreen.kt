package com.elementite.helium.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.elementite.helium.R
import com.elementite.helium.model.ReadingStatus
import com.elementite.helium.ui.components.EpubImportFab
import com.elementite.helium.ui.components.SearchBarLibrary
import com.elementite.helium.ui.theme.GoogleSans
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
    val localMessage = when (uiState.messageKey) {
        LibraryMessage.EPUB_ACCESS_DENIED -> stringResource(R.string.epub_access_denied)
        null -> null
    }
    LaunchedEffect(uiState.message, localMessage) {
        (uiState.message ?: localMessage)?.let { snackbar.showSnackbar(it); onMessageShown() }
    }
    Scaffold(
        modifier = modifier.fillMaxSize(), contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            EpubImportFab(uiState.isReadingMetadata, onImportEpubs)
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
                listOf(R.string.all_books, R.string.series).forEachIndexed { index, label ->
                    Tab(
                        selected = pagerState.currentPage == index,
                        onClick = { pagerScope.launch { pagerState.animateScrollToPage(index) } },
                        text = { Text(stringResource(label)) }
                    )
                }
            }
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                if (page == 0) {
                    Column(Modifier.fillMaxSize()) {
                        LibraryFilterBar(
                            uiState.sort, uiState.displayMode, onSortChange, onDisplayModeChange,
                            statuses = uiState.allBookStatuses, onStatusToggle = onAllBooksStatusToggle
                        )
                        LibraryPageContent(uiState.allBookEntries, uiState, R.string.no_books_filtered, onOpenBook, onOpenSeries, onHighlightShown)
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
                                LibraryFilterBar(uiState.sort, uiState.displayMode, onSortChange, onDisplayModeChange)
                                LibraryPageContent(uiState.seriesEntries, uiState, R.string.no_series, onOpenBook, onOpenSeries, onHighlightShown)
                            }
                        } else {
                            val seriesGroup = uiState.seriesEntries
                                .filterIsInstance<LibraryEntry.SeriesEntry>()
                                .firstOrNull { it.series.name.equals(activeSeries, ignoreCase = true) }
                                ?.series
                            Column(Modifier.fillMaxSize()) {
                                SeriesHeader(activeSeries, seriesGroup?.books?.size ?: 0, onCloseSeries)
                                HorizontalDivider()
                                LibraryFilterBar(
                                    uiState.sort, uiState.displayMode, onSortChange, onDisplayModeChange,
                                    statuses = uiState.seriesDetailStatuses, onStatusToggle = onSeriesStatusToggle
                                )
                                LibraryPageContent(uiState.entries, uiState, R.string.no_books_filtered, onOpenBook, onOpenSeries, onHighlightShown)
                            }
                        }
                    }
                }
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
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.all_series))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(pluralStringResource(R.plurals.book_count, bookCount, bookCount), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
