package com.elementite.helium.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.elementite.helium.data.BookRepository
import com.elementite.helium.data.importer.EpubImportQueue
import com.elementite.helium.model.Book
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val books: List<Book> = emptyList(),
    val query: String = "",
    val pendingImports: Int = 0,
    val message: String? = null,
    val failureId: String? = null
) {
    val isImporting: Boolean get() = pendingImports > 0
}

class LibraryViewModel(
    repository: BookRepository,
    private val importQueue: EpubImportQueue
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val localMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.books,
        query,
        importQueue.pendingCount,
        importQueue.latestFailure,
        localMessage
    ) { books, query, pendingCount, failure, localMessage ->
        val normalizedQuery = query.trim()
        LibraryUiState(
            books = books.filter { book ->
                normalizedQuery.isEmpty() ||
                    book.title.contains(normalizedQuery, ignoreCase = true) ||
                    book.authors.any { author ->
                        author.name.contains(normalizedQuery, ignoreCase = true)
                    }
            },
            query = query,
            pendingImports = pendingCount,
            message = failure?.errorMessage ?: localMessage,
            failureId = failure?.id
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState()
    )

    fun setQuery(value: String) {
        query.value = value
    }

    fun importEpubs(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try {
                importQueue.enqueue(uris)
            } catch (_: SecurityException) {
                localMessage.value = "Android did not grant access to the selected EPUB."
            }
        }
    }

    fun clearMessage() {
        val failureId = uiState.value.failureId
        localMessage.value = null
        if (failureId != null) {
            viewModelScope.launch {
                importQueue.acknowledgeFailure(failureId)
            }
        }
    }

    companion object {
        fun factory(
            repository: BookRepository,
            importQueue: EpubImportQueue
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                LibraryViewModel(repository, importQueue)
            }
        }
    }
}
