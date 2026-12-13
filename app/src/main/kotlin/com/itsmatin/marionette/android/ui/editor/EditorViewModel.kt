package com.itsmatin.marionette.android.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.ConnectionMode
import com.itsmatin.marionette.android.data.ParsedAddress
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.data.isKeystoreRefusal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The editor's fields as typed. */
data class EditorFields(
    val address: String = "",
    val name: String = "",
    val username: String = "",
    val port: String = "",
    val mode: ConnectionMode = ConnectionMode.AUTOMATIC,
    val viewOnly: Boolean = false,
    val shareClipboard: Boolean = true,
    /** A newly typed password; empty keeps the saved one. Never stored in [ComputerConfig]. */
    val password: String = "",
    /** The saved password is to be forgotten. */
    val forgetPassword: Boolean = false,
    /** A newly typed password needs the device owner before use. */
    val protectPassword: Boolean = false,
)

data class EditorUiState(
    val isNew: Boolean,
    val isLoading: Boolean = !isNew,
    val fields: EditorFields = EditorFields(),
    val original: EditorFields = EditorFields(),
    /** Saved, or the computer no longer exists: the screen closes. */
    val isDone: Boolean = false,
    /** The password saved for the address as loaded. */
    val passwordStatus: SecretStore.Status = SecretStore.Status.NONE,
    /** The password could not be saved (for example the device owner did not confirm). */
    val passwordFailed: Boolean = false,
) {
    val isAddressValid: Boolean get() = ParsedAddress.parse(fields.address) != null
    val isPortValid: Boolean get() = fields.port.isEmpty() || ParsedAddress.parsePort(fields.port) != null

    /** Shown under the address only once something invalid has been typed. */
    val showsAddressProblem: Boolean get() = fields.address.isNotBlank() && !isAddressValid
    val canSave: Boolean get() = !isLoading && isAddressValid && isPortValid
    val hasChanges: Boolean get() = fields != original

    /** The address now differs from the one loaded: its password and marks no longer apply. */
    val addressChanged: Boolean
        get() {
            if (isNew) return false
            val now = fields.toConfig(ComputerConfig())
            val was = original.toConfig(ComputerConfig())
            return !now.host.equals(was.host, ignoreCase = true) || now.port != was.port
        }

    /** Saving needs the device owner first: the new password is protected by the screen lock. */
    val needsUnlockToSave: Boolean get() = fields.password.isNotEmpty() && fields.protectPassword

    /** The Name field's placeholder: the host, as the library shows a computer without a name. */
    val namePlaceholder: String? get() = ParsedAddress.parse(fields.address)?.host
}

class EditorViewModel(
    private val repository: ComputerRepository,
    private val secrets: SecretStore,
    private val computerId: String?,
) : ViewModel() {
    private val _uiState = MutableStateFlow(EditorUiState(isNew = computerId == null))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var loaded: Computer? = null
    private var saving = false

    init {
        if (computerId != null) {
            viewModelScope.launch {
                val computer = repository.get(computerId)
                loaded = computer
                _uiState.update {
                    if (computer == null) {
                        it.copy(isLoading = false, isDone = true)
                    } else {
                        val status = secrets.status(computer)
                        val fields = computer.toFields().copy(protectPassword = status == SecretStore.Status.PROTECTED)
                        it.copy(isLoading = false, fields = fields, original = fields, passwordStatus = status)
                    }
                }
            }
        }
    }

    fun edit(transform: (EditorFields) -> EditorFields) {
        _uiState.update { it.copy(fields = transform(it.fields)) }
    }

    /** Moves a typed `user@host:port` into the separate fields, when the address loses focus. */
    fun commitAddress() {
        _uiState.update { state ->
            val parsed = ParsedAddress.parse(state.fields.address) ?: return@update state
            val fields = state.fields
            state.copy(
                fields = fields.copy(
                    address = parsed.host,
                    port = parsed.port?.toString() ?: fields.port,
                    username = fields.username.ifEmpty { parsed.username.orEmpty() },
                ),
            )
        }
    }

    fun save() {
        val state = _uiState.value
        // A second tap while the first save runs would add the new computer twice.
        if (!state.canSave || saving) return
        saving = true
        viewModelScope.launch {
            try {
                val fields = state.fields
                val existing = loaded
                val computer = if (existing == null) {
                    // Kept, so a second Save after a failed password save updates rather than adds.
                    repository.add(fields.name.trim(), fields.toConfig(ComputerConfig())).also { loaded = it }
                } else if (state.addressChanged) {
                    // What sessions found out at the old address (a Mac, reached before) says nothing
                    // about the new one: it is first contact again.
                    existing.copy(
                        name = fields.name.trim(),
                        lastConnected = null,
                        lastMode = null,
                        config = fields.toConfig(existing.config).copy(backend = null),
                    ).also { repository.update(it) }
                } else {
                    existing.copy(name = fields.name.trim(), config = fields.toConfig(existing.config)).also { repository.update(it) }
                }
                val saved = savePassword(state, computer)
                _uiState.update { if (saved) it.copy(isDone = true) else it.copy(passwordFailed = true) }
            } finally {
                saving = false
            }
        }
    }

    /**
     * A typed password replaces the saved one. A changed address forgets it, so a password never
     * goes to an address it was not saved for. Returns false when the Keystore refused.
     */
    private suspend fun savePassword(state: EditorUiState, computer: Computer): Boolean {
        val fields = state.fields
        // What the computer proved at its old address says nothing about the new one.
        if (state.addressChanged) secrets.forget(computer.id)
        if (fields.password.isNotEmpty()) {
            val bytes = fields.password.toByteArray()
            return try {
                secrets.savePassword(computer, bytes, fields.protectPassword)
                true
            } catch (error: Exception) {
                if (!isKeystoreRefusal(error)) throw error
                false
            } finally {
                bytes.fill(0)
            }
        }
        if (fields.forgetPassword) secrets.forgetPassword(computer.id)
        return true
    }
}

internal fun Computer.toFields() = EditorFields(
    address = config.host,
    name = name,
    username = config.username,
    port = config.port?.toString().orEmpty(),
    mode = config.mode,
    viewOnly = config.viewOnly,
    shareClipboard = config.shareClipboard,
)

/** The settings as they would be saved; [base] keeps settings the editor does not show. */
internal fun EditorFields.toConfig(base: ComputerConfig): ComputerConfig {
    val parsed = ParsedAddress.parse(address)
    return base.copy(
        host = parsed?.host ?: address.trim(),
        port = parsed?.port ?: ParsedAddress.parsePort(port),
        username = username.trim().ifEmpty { parsed?.username.orEmpty() },
        mode = mode,
        viewOnly = viewOnly,
        shareClipboard = shareClipboard,
    )
}
