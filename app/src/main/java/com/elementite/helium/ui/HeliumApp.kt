package com.elementite.helium.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elementite.helium.data.BookRepository
import com.elementite.helium.data.importer.EpubImportQueue
import com.elementite.helium.ui.home.HomeScreen
import com.elementite.helium.ui.home.HomeViewModel
import com.elementite.helium.ui.library.LibraryScreen
import com.elementite.helium.ui.library.LibraryViewModel

private enum class AppDestination(
    val label: String,
    val icon: ImageVector
) {
    Home("Home", Icons.Default.Home),
    Library("Library", Icons.Default.LocalLibrary),
    Statistics("Stats", Icons.Default.BarChart),
    Settings("Settings", Icons.Default.Settings)
}

@Composable
fun HeliumApp(
    bookRepository: BookRepository,
    importQueue: EpubImportQueue
) {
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
                                contentDescription = destination.label
                            )
                        },
                        label = {
                            Text(destination.label)
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (currentDestination) {
            AppDestination.Home -> {
                HomeScreen(
                    uiState = homeUiState,
                    onQueryChange = homeViewModel::setQuery,
                    onViewAll = {
                        currentDestination = AppDestination.Library
                    },
                    modifier = Modifier.padding(innerPadding)
                )
            }

            AppDestination.Library -> {
                LibraryScreen(
                    uiState = libraryUiState,
                    onQueryChange = libraryViewModel::setQuery,
                    onImportEpubs = libraryViewModel::importEpubs,
                    onMessageShown = libraryViewModel::clearMessage,
                    modifier = Modifier.padding(innerPadding)
                )
            }

            AppDestination.Statistics -> {
                PlaceholderScreen(
                    title = "Statistics",
                    modifier = Modifier.padding(innerPadding)
                )
            }

            AppDestination.Settings -> {
                PlaceholderScreen(
                    title = "Settings",
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}

@Composable
private fun PlaceholderScreen(
    title: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(title)
    }
}
