package com.itsmatin.marionette.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ClipboardMode
import com.itsmatin.marionette.android.data.PreferencesRepository
import com.itsmatin.marionette.android.input.InputMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [preferences] is `null` until the stored values are read. */
data class SettingsUiState(val preferences: AppPreferences? = null)

/** App-wide settings. Each change is written at once; open sessions read them when they start. */
class SettingsViewModel(private val repository: PreferencesRepository) : ViewModel() {
    val uiState: StateFlow<SettingsUiState> = repository.preferences
        .map { SettingsUiState(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setInputMode(mode: InputMode) = write { repository.setInputMode(mode) }

    fun setNaturalScrolling(on: Boolean) = write { repository.setNaturalScrolling(on) }

    fun setPointerSpeed(speed: Float) = write { repository.setPointerSpeed(speed) }

    fun setClipboardMode(mode: ClipboardMode) = write { repository.setClipboardMode(mode) }

    private fun write(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
