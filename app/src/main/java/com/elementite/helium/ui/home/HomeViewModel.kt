package com.elementite.helium.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.elementite.helium.data.BookRepository
import com.elementite.helium.model.Book
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class HomeUiState(
    val continueReading: List<Book> = emptyList(),
    val newBooks: List<Book> = emptyList()
)

class HomeViewModel(
    repository: BookRepository
) : ViewModel() {
    val uiState: StateFlow<HomeUiState> = combine(
        repository.continueReading,
        repository.newBooks
    ) { continueReading, newBooks ->
        HomeUiState(
            continueReading = continueReading,
            newBooks = newBooks
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    companion object {
        fun factory(
            repository: BookRepository
        ): ViewModelProvider.Factory {
            return viewModelFactory {
                initializer {
                    HomeViewModel(repository)
                }
            }
        }
    }
}
