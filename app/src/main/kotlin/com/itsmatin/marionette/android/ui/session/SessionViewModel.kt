package com.itsmatin.marionette.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Placeholder until the session phase: loads the computer and nothing more. */
data class SessionUiState(val isLoading: Boolean = true, val computer: Computer? = null)

class SessionViewModel(repository: ComputerRepository, computerId: String) : ViewModel() {
    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            _uiState.value = SessionUiState(isLoading = false, computer = repository.get(computerId))
        }
    }
}
