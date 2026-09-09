package com.elementite.helium.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import com.elementite.helium.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elementite.helium.data.UserPreferencesRepository
import com.elementite.helium.data.BookRepository
import com.elementite.helium.data.importer.EpubImportQueue
import com.elementite.helium.ui.home.HomeScreen
import com.elementite.helium.ui.home.HomeViewModel
import com.elementite.helium.ui.library.LibraryScreen
import com.elementite.helium.ui.library.LibraryViewModel
import com.elementite.helium.ui.reader.ReaderScreen
import com.elementite.helium.ui.reader.ReaderViewModel
import kotlinx.coroutines.delay

private enum class AppDestination(
    @StringRes val label: Int,
    val icon: ImageVector
) {
    Home(R.string.nav_home, Icons.Default.Home),
    Library(R.string.nav_library, Icons.Default.LocalLibrary),
    Statistics(R.string.nav_statistics, Icons.Default.BarChart),
    Settings(R.string.nav_settings, Icons.Default.Settings)
}

@Composable
fun HeliumApp(
    bookRepository: BookRepository,
    userPreferencesRepository: UserPreferencesRepository,
    importQueue: EpubImportQueue,
    onVolumeHandlerChange: (((Boolean?) -> Unit)?) -> Unit
) {
    var readerBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var readerVisible by rememberSaveable { mutableStateOf(false) }
    var readerSession by rememberSaveable { mutableIntStateOf(0) }
    var currentDestination by rememberSaveable {
        mutableStateOf(AppDestination.Home)
    }

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.factory(bookRepository)
    )

    val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()

    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.factory(
            repository = bookRepository,
            importQueue = importQueue
        )
    )

    val libraryUiState by libraryViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(readerBookId) {
        if (readerBookId != null) readerVisible = true
    }
    LaunchedEffect(readerVisible) {
        if (!readerVisible && readerBookId != null) {
            delay(320)
            readerBookId = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
      Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                AppDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentDestination == destination,
                        onClick = {
                            currentDestination = destination
                        },
                        icon = {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = stringResource(destination.label)
                            )
                        },
                        label = {
                            Text(stringResource(destination.label))
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentDestination,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            transitionSpec = {
                val direction = if (targetState.ordinal > initialState.ordinal) {
                    AnimatedContentTransitionScope.SlideDirection.Left
                } else {
                    AnimatedContentTransitionScope.SlideDirection.Right
                }
                slideIntoContainer(
                    towards = direction,
                    animationSpec = tween(300)
                ) togetherWith slideOutOfContainer(
                    towards = direction,
                    animationSpec = tween(300)
                )
            },
            label = "app-destination"
        ) { destination ->
        when (destination) {
            AppDestination.Home -> {
                HomeScreen(
                    uiState = homeUiState,
                    searchQuery = libraryUiState.query,
                    searchResults = libraryUiState.searchResults,
                    onQueryChange = libraryViewModel::setQuery,
                    onSearchResult = { bookId ->
                        libraryViewModel.focusBook(bookId)
                        currentDestination = AppDestination.Library
                    },
                    isReadingMetadata = libraryUiState.isReadingMetadata,
                    coverLoadingBookIds = libraryUiState.coverLoadingBookIds,
                    onImportEpubs = libraryViewModel::importEpubs,
                    onViewAll = {
                        currentDestination = AppDestination.Library
                    },
                    onOpenBook = {
                        readerVisible = false
                        readerSession += 1
                        readerBookId = it
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            AppDestination.Library -> {
                LibraryScreen(
                    uiState = libraryUiState,
                    onQueryChange = libraryViewModel::setQuery,
                    onSearchResult = libraryViewModel::focusBook,
                    onSortChange = libraryViewModel::setSort,
                    onDisplayModeChange = libraryViewModel::setDisplayMode,
                    onGroupingChange = libraryViewModel::setGrouping,
                    onAllBooksStatusToggle = libraryViewModel::toggleAllBookStatus,
                    onSeriesStatusToggle = libraryViewModel::toggleSeriesStatus,
                    onOpenSeries = libraryViewModel::openSeries,
                    onCloseSeries = libraryViewModel::closeSeries,
                    onHighlightShown = libraryViewModel::clearHighlight,
                    onImportEpubs = libraryViewModel::importEpubs,
                    onMessageShown = libraryViewModel::clearMessage,
                    onOpenBook = {
                        readerVisible = false
                        readerSession += 1
                        readerBookId = it
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            AppDestination.Statistics -> {
                PlaceholderScreen(
                    title = R.string.nav_statistics,
                    modifier = Modifier.fillMaxSize()
                )
            }

            AppDestination.Settings -> {
                PlaceholderScreen(
                    title = R.string.nav_settings,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        }
      }

      val bookId = readerBookId
      if (bookId != null) {
          val readerViewModel: ReaderViewModel = viewModel(
              key = "reader-$bookId-$readerSession",
              factory = ReaderViewModel.factory(bookId, bookRepository, userPreferencesRepository)
          )
          val readerUiState by readerViewModel.uiState.collectAsStateWithLifecycle()
          AnimatedVisibility(
              visible = readerVisible,
              modifier = Modifier.fillMaxSize(),
              enter = slideInHorizontally(
                  initialOffsetX = { it },
                  animationSpec = tween(320)
              ),
              exit = slideOutHorizontally(
                  targetOffsetX = { it },
                  animationSpec = tween(320)
              )
          ) {
              ReaderScreen(
                  uiState = readerUiState,
                  onBack = { readerVisible = false },
                  onReady = readerViewModel::markReady,
                  onSettingsChange = readerViewModel::updateSettings,
                  onRelocated = readerViewModel::updateLocation,
                  onError = readerViewModel::reportError,
                  onVolumeHandlerChange = onVolumeHandlerChange,
                  modifier = Modifier.fillMaxSize()
              )
          }
      }
    }
}

@Composable
private fun PlaceholderScreen(
    @StringRes title: Int,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(stringResource(title))
    }
}
