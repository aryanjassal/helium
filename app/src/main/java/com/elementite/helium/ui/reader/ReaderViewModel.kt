package com.elementite.helium.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.elementite.helium.data.BookRepository
import com.elementite.helium.model.Book
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ReaderUiState(
    val book: Book? = null,
    val isReady: Boolean = false,
    val progress: Double = 0.0,
    val error: String? = null
)

class ReaderViewModel(
    private val bookId: String,
    private val repository: BookRepository
) : ViewModel() {
    private var saveLocationJob: Job? = null
    private val mutableUiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = mutableUiState

    init {
        viewModelScope.launch {
            val book = repository.getBook(bookId)
            mutableUiState.value = ReaderUiState(
                book = book,
                progress = book?.progress ?: 0.0,
                error = if (book == null) "This book is no longer in the library" else null
            )
        }
    }

    fun markReady() {
        mutableUiState.value = mutableUiState.value.copy(isReady = true)
    }

    fun reportError(message: String) {
        mutableUiState.value = mutableUiState.value.copy(error = message)
    }

    fun updateLocation(locator: String, progress: Double) {
        mutableUiState.value = mutableUiState.value.copy(progress = progress.coerceIn(0.0, 1.0))
        saveLocationJob?.cancel()
        saveLocationJob = viewModelScope.launch {
            delay(400)
            repository.updateReadingProgress(bookId, locator, progress)
        }
    }

    companion object {
        fun factory(bookId: String, repository: BookRepository): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ReaderViewModel(bookId, repository) }
            }
    }
}
