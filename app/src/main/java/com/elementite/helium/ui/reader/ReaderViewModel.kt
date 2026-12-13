package com.elementite.helium.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.elementite.helium.data.BookRepository
import com.elementite.helium.data.UserPreferencesRepository
import com.elementite.helium.model.ReadingSettings
import kotlinx.coroutines.flow.update
import com.elementite.helium.model.Book
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class ReaderUiState(
    val book: Book? = null,
    val isReady: Boolean = false,
    val progress: Double = 0.0,
    val error: String? = null,
    val isBookMissing: Boolean = false,
    val settings: ReadingSettings? = null,
    val settingsError: String? = null
)

class ReaderViewModel(
    private val bookId: String,
    private val repository: BookRepository,
    private val userPreferences: UserPreferencesRepository
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = mutableUiState

    init {
        viewModelScope.launch {
            userPreferences.state.collect { options ->
                mutableUiState.update { it.copy(settings = options.settings, settingsError = options.error) }
            }
        }
        viewModelScope.launch {
            val book = repository.getBook(bookId)
            mutableUiState.update { it.copy(
                book = book,
                progress = book?.progress ?: 0.0,
                isBookMissing = book == null
            ) }
        }
    }

    fun updateSettings(settings: ReadingSettings) = userPreferences.update(settings)

    fun markReady() {
        mutableUiState.value = mutableUiState.value.copy(isReady = true)
    }

    fun reportError(message: String) {
        mutableUiState.value = mutableUiState.value.copy(error = message)
    }

    fun updateLocation(locator: String, progress: Double) {
        mutableUiState.value = mutableUiState.value.copy(progress = progress.coerceIn(0.0, 1.0), error = null)
        viewModelScope.launch {
            repository.updateReadingProgress(bookId, locator, progress)
        }
    }

    companion object {
        fun factory(bookId: String, repository: BookRepository, userPreferences: UserPreferencesRepository): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ReaderViewModel(bookId, repository, userPreferences) }
            }
    }
}
