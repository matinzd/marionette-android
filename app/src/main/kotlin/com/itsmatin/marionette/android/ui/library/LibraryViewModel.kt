package com.itsmatin.marionette.android.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(val isLoading: Boolean = true, val computers: List<Computer> = emptyList())

class LibraryViewModel(private val repository: ComputerRepository) : ViewModel() {
    val uiState: StateFlow<LibraryUiState> =
        repository.computers
            .map { LibraryUiState(isLoading = false, computers = it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun duplicate(id: String) {
        viewModelScope.launch { repository.duplicate(id) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }
}
