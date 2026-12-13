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
import com.elementite.helium.model.ReadingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val allBooks: List<Book> = emptyList(),
    val entries: List<LibraryEntry> = emptyList(),
    val allBookEntries: List<LibraryEntry> = emptyList(),
    val seriesEntries: List<LibraryEntry> = emptyList(),
    val searchResults: List<Book> = emptyList(),
    val query: String = "",
    val sort: LibrarySort = LibrarySort.TITLE_ASCENDING,
    val displayMode: LibraryDisplayMode = LibraryDisplayMode.TILES,
    val grouping: LibraryGrouping = LibraryGrouping.ALL_BOOKS,
    val allBookStatuses: Set<ReadingStatus> = emptySet(),
    val seriesDetailStatuses: Set<ReadingStatus> = emptySet(),
    val activeSeries: String? = null,
    val highlightedBookId: String? = null,
    val metadataPending: Int = 0,
    val coverLoadingBookIds: Set<String> = emptySet(),
    val message: String? = null,
    val messageKey: LibraryMessage? = null,
    val failureId: String? = null
) {
    val isReadingMetadata: Boolean get() = metadataPending > 0
}

private data class BrowseControls(
    val query: String = "",
    val sort: LibrarySort = LibrarySort.TITLE_ASCENDING,
    val displayMode: LibraryDisplayMode = LibraryDisplayMode.TILES,
    val grouping: LibraryGrouping = LibraryGrouping.ALL_BOOKS,
    val allBookStatuses: Set<ReadingStatus> = emptySet(),
    val seriesDetailStatuses: Set<ReadingStatus> = emptySet(),
    val activeSeries: String? = null,
    val highlightedBookId: String? = null
)

private data class QueueUi(val metadataPending: Int, val covers: Set<String>)
enum class LibraryMessage { EPUB_ACCESS_DENIED }

private data class MessageUi(val message: String?, val messageKey: LibraryMessage?, val failureId: String?)

class LibraryViewModel(
    repository: BookRepository,
    private val importQueue: EpubImportQueue
) : ViewModel() {
    private val controls = MutableStateFlow(BrowseControls())
    private val localMessage = MutableStateFlow<LibraryMessage?>(null)

    private val queueUi = combine(importQueue.metadataPendingCount, importQueue.coverBookIds, ::QueueUi)
    private val messageUi = combine(importQueue.latestFailure, localMessage) { failure, local ->
        MessageUi(failure?.errorMessage, local, failure?.id)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.books, controls, queueUi, messageUi
    ) { books, controls, queue, message ->
        val titleComparator = naturalComparator<Book> { it.title }
            .let { if (controls.sort == LibrarySort.TITLE_ASCENDING) it else it.reversed() }
        val allStatusBooks = books.filter { controls.allBookStatuses.isEmpty() || it.status in controls.allBookStatuses }
        val seriesStatusBooks = books.filter { controls.seriesDetailStatuses.isEmpty() || it.status in controls.seriesDetailStatuses }
        val scopedBooks = controls.activeSeries?.let { series ->
            seriesStatusBooks.filter { book -> book.series.any { it.name.equals(series, ignoreCase = true) } }
                .sortedWith(titleComparator)
        } ?: allStatusBooks.sortedWith(titleComparator)

        val allBookEntries = allStatusBooks.sortedWith(titleComparator).map(LibraryEntry::BookEntry)
        val seriesEntries = books.flatMap { book -> book.series.map { it.name to book } }
                .groupBy({ it.first }, { it.second })
                .map { (name, members) ->
                    LibraryEntry.SeriesEntry(LibrarySeriesGroup(name, members.distinctBy { it.id }))
                }.sortedWith(naturalComparator { it.series.name })
                .let { if (controls.sort == LibrarySort.TITLE_ASCENDING) it else it.reversed() }
        val entries = when {
            controls.grouping == LibraryGrouping.ALL_BOOKS -> allBookEntries
            controls.activeSeries != null -> scopedBooks.map(LibraryEntry::BookEntry)
            else -> seriesEntries
        }

        LibraryUiState(
            allBooks = books,
            entries = entries,
            allBookEntries = allBookEntries,
            seriesEntries = seriesEntries,
            searchResults = searchBooks(books, controls.query),
            query = controls.query,
            sort = controls.sort,
            displayMode = controls.displayMode,
            grouping = controls.grouping,
            allBookStatuses = controls.allBookStatuses,
            seriesDetailStatuses = controls.seriesDetailStatuses,
            activeSeries = controls.activeSeries,
            highlightedBookId = controls.highlightedBookId,
            metadataPending = queue.metadataPending,
            coverLoadingBookIds = queue.covers,
            message = message.message,
            messageKey = message.messageKey,
            failureId = message.failureId
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun setQuery(value: String) { controls.value = controls.value.copy(query = value) }
    fun setSort(value: LibrarySort) { controls.value = controls.value.copy(sort = value) }
    fun setDisplayMode(value: LibraryDisplayMode) { controls.value = controls.value.copy(displayMode = value) }
    fun setGrouping(value: LibraryGrouping) {
        if (controls.value.grouping == value) return
        controls.value = controls.value.copy(grouping = value, activeSeries = null)
    }
    fun toggleAllBookStatus(status: ReadingStatus) {
        val statuses = controls.value.allBookStatuses.toMutableSet().apply {
            if (!add(status)) remove(status)
        }
        controls.value = controls.value.copy(allBookStatuses = statuses)
    }
    fun toggleSeriesStatus(status: ReadingStatus) {
        val statuses = controls.value.seriesDetailStatuses.toMutableSet().apply {
            if (!add(status)) remove(status)
        }
        controls.value = controls.value.copy(seriesDetailStatuses = statuses)
    }
    fun openSeries(name: String) { controls.value = controls.value.copy(activeSeries = name) }
    fun closeSeries() { controls.value = controls.value.copy(activeSeries = null) }

    fun focusBook(bookId: String) {
        val book = uiState.value.allBooks.firstOrNull { it.id == bookId } ?: return
        val series = if (controls.value.grouping == LibraryGrouping.SERIES) book.series.firstOrNull()?.name else null
        controls.value = controls.value.copy(
            query = "", allBookStatuses = emptySet(), seriesDetailStatuses = emptySet(), activeSeries = series, highlightedBookId = bookId
        )
    }

    fun clearHighlight() { controls.value = controls.value.copy(highlightedBookId = null) }

    fun importEpubs(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try { importQueue.enqueue(uris) }
            catch (_: SecurityException) { localMessage.value = LibraryMessage.EPUB_ACCESS_DENIED }
        }
    }

    fun clearMessage() {
        val failureId = uiState.value.failureId
        localMessage.value = null
        if (failureId != null) viewModelScope.launch { importQueue.acknowledgeFailure(failureId) }
    }

    companion object {
        fun factory(repository: BookRepository, importQueue: EpubImportQueue): ViewModelProvider.Factory =
            viewModelFactory { initializer { LibraryViewModel(repository, importQueue) } }
    }
}
