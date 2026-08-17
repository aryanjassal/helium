package com.elementite.helium.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.elementite.helium.data.BookRepository
import com.elementite.helium.model.Book
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class HomeUiState(
    val continueReading: List<Book> = emptyList(),
    val newBooks: List<Book> = emptyList(),
    val query: String = "",
)

class HomeViewModel(
    repository: BookRepository
) : ViewModel() {
    private val query = MutableStateFlow("")

    val uiState: StateFlow<HomeUiState> = combine(
        repository.continueReading,
        repository.newBooks,
        query
    ) { continueReading, newBooks, query ->
        HomeUiState(
            continueReading = continueReading,
            newBooks = newBooks,
            query = query,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    fun setQuery(value: String) {
        query.value = value
    }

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