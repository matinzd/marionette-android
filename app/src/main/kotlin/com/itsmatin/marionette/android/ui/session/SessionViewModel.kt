package com.itsmatin.marionette.android.ui.session

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.KeyCode
import com.itsmatin.marionette.android.input.KeyTranslator
import com.itsmatin.marionette.android.input.Modifier
import com.itsmatin.marionette.android.input.ModifierLatch
import com.itsmatin.marionette.android.input.ModifierStyle
import com.itsmatin.marionette.android.input.PointerMapper
import com.itsmatin.marionette.android.input.Shortcut
import com.itsmatin.marionette.android.input.Viewport
import com.itsmatin.marionette.android.vnc.ClipboardBridge
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.ReconnectionPolicy
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import com.itsmatin.marionette.android.vnc.VncConnection
import java.security.GeneralSecurityException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the session is. */
sealed interface SessionStatus {
    data object Loading : SessionStatus
    data object Connecting : SessionStatus
    data class Reconnecting(val attempt: Int, val of: Int) : SessionStatus
    data object Connected : SessionStatus
    data class Failed(val failure: ConnectionFailure) : SessionStatus
    data class Ended(val reason: DisconnectReason) : SessionStatus
    data object Missing : SessionStatus
}

data class SessionUiState(
    val computer: Computer? = null,
    val status: SessionStatus = SessionStatus.Loading,
    val info: ServerInfo? = null,
    /** Asking for the VNC password; [rejected]: the one given was not accepted. */
    val passwordPrompt: PasswordPrompt? = null,
    /** The saved password is protected: the screen asks the device owner to unlock it. */
    val needsUnlock: Boolean = false,
    val inputMode: InputMode = InputMode.TOUCH,
    val modifiers: ModifierLatch = ModifierLatch(),
    val viewport: Viewport? = null,
    /** A password is known for this session, so "Type Login Password" can type it. */
    val hasLoginPassword: Boolean = false,
) {
    val acceptsInput: Boolean get() = status == SessionStatus.Connected && computer?.config?.viewOnly != true
}

data class PasswordPrompt(val rejected: Boolean)

/**
 * One session with a computer: finds its password, connects, asks for a password when the server
 * wants one, reconnects after a lost connection, and turns gestures, keys and pastes into input.
 * Passwords stay in memory only for the session and are never logged.
 */
class SessionViewModel(
    private val repository: ComputerRepository,
    private val secrets: SecretStore,
    private val clipboardManager: ClipboardManager,
    private val computerId: String,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    private val _frame = MutableStateFlow<Frame?>(null)

    /** The latest framebuffer; kept while reconnecting. */
    val frame: StateFlow<Frame?> = _frame.asStateFlow()

    private val policy = ReconnectionPolicy()
    private val mapper = PointerMapper(Viewport(0f, 0f, 0, 0))
    private var clipboard = ClipboardBridge(enabled = false)
    private var connection: VncConnection? = null
    private var frameJob: Job? = null
    private var reconnectJob: Job? = null
    private var backgroundJob: Job? = null
    private var password: ByteArray? = null
    private var rememberPassword = false
    private var passwordPrompts = 0
    private var reconnectAttempt = 0
    private var endedInBackground = false
    private var viewWidth = 0f
    private var viewHeight = 0f

    private val style: ModifierStyle
        get() = if (_uiState.value.info?.isMac == true) ModifierStyle.MAC else ModifierStyle.STANDARD
    private val translator: KeyTranslator get() = KeyTranslator(style)

    init {
        viewModelScope.launch {
            val computer = repository.get(computerId)
            if (computer == null) {
                _uiState.update { it.copy(status = SessionStatus.Missing) }
                return@launch
            }
            clipboard = ClipboardBridge(enabled = computer.config.shareClipboard)
            _uiState.update { it.copy(computer = computer, status = SessionStatus.Connecting) }
            loadPasswordAndConnect()
        }
    }

    // region Connecting

    private suspend fun loadPasswordAndConnect() {
        val computer = _uiState.value.computer ?: return
        when (secrets.status(computer)) {
            SecretStore.Status.NONE -> connect()
            SecretStore.Status.SAVED -> {
                password = runCatching { secrets.password(computer) }.getOrNull()
                connect()
            }
            SecretStore.Status.PROTECTED -> _uiState.update { it.copy(needsUnlock = true) }
        }
    }

    /** The device owner answered the unlock prompt for a protected password. */
    fun unlocked(success: Boolean) {
        _uiState.update { it.copy(needsUnlock = false) }
        val computer = _uiState.value.computer ?: return
        viewModelScope.launch {
            if (success) {
                password = try {
                    secrets.password(computer)
                } catch (_: GeneralSecurityException) {
                    null
                }
            }
            connect()
        }
    }

    private fun connect() {
        val computer = _uiState.value.computer ?: return
        connection?.close()
        frameJob?.cancel()
        val port = computer.config.port ?: ComputerConfig.DEFAULT_PORT
        lateinit var created: VncConnection
        created = VncConnection(computer.config.host, port, password, listenerFor { created })
        connection = created
        frameJob = viewModelScope.launch { created.frame.filterNotNull().collect(::onFrame) }
        created.start()
    }

    /** Events of one connection, moved to the main thread and dropped once it is replaced. */
    private fun listenerFor(owner: () -> VncConnection) = object : VncConnection.Listener {
        private fun onMain(block: () -> Unit) {
            viewModelScope.launch { if (connection === owner()) block() }
        }

        override fun onConnected(info: ServerInfo) = onMain { connected(info) }
        override fun onFailed(failure: ConnectionFailure, needsPassword: Boolean) = onMain { failed(failure, needsPassword) }
        override fun onEnded(reason: DisconnectReason) = onMain { ended(reason) }
        override fun onClipboard(text: String) = onMain { remoteClipboard(text) }
    }

    private fun connected(info: ServerInfo) {
        reconnectAttempt = 0
        passwordPrompts = 0
        _uiState.update {
            it.copy(status = SessionStatus.Connected, info = info, hasLoginPassword = password != null)
        }
        val computer = _uiState.value.computer ?: return
        viewModelScope.launch {
            repository.markConnected(computer.id, "vnc")
            val known = password
            if (rememberPassword && known != null) {
                rememberPassword = false
                runCatching { secrets.savePassword(computer, known, protected = false) }
                    .onFailure { Log.w(TAG, "Could not save the password", it) }
            }
        }
    }

    private fun failed(failure: ConnectionFailure, needsPassword: Boolean) {
        if (failure == ConnectionFailure.Cancelled) return
        if (needsPassword && passwordPrompts < MAX_PASSWORD_PROMPTS) {
            val rejected = password != null
            password?.fill(0)
            password = null
            reconnectAttempt = 0
            _uiState.update { it.copy(passwordPrompt = PasswordPrompt(rejected), status = SessionStatus.Connecting) }
            return
        }
        val lostAgain = failure is ConnectionFailure.Unreachable || failure == ConnectionFailure.TimedOut
        if (reconnectAttempt in 1 until policy.attempts && lostAgain) {
            scheduleReconnect(reconnectAttempt + 1)
            return
        }
        reconnectAttempt = 0
        _uiState.update { it.copy(status = SessionStatus.Failed(failure)) }
    }

    private fun ended(reason: DisconnectReason) {
        releaseHeldInput()
        if (reason == DisconnectReason.UserInitiated) return
        if (reason.isRecoverable && policy.attempts > 0) {
            scheduleReconnect(1)
        } else {
            _uiState.update { it.copy(status = SessionStatus.Ended(reason)) }
        }
    }

    private fun scheduleReconnect(attempt: Int) {
        reconnectAttempt = attempt
        _uiState.update { it.copy(status = SessionStatus.Reconnecting(attempt, policy.attempts)) }
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            delay(policy.delayBefore(attempt, Math.random()))
            connect()
        }
    }

    fun submitPassword(text: String, remember: Boolean) {
        passwordPrompts++
        password = text.toByteArray()
        rememberPassword = remember
        _uiState.update { it.copy(passwordPrompt = null, status = SessionStatus.Connecting) }
        connect()
    }

    fun cancelPassword() {
        _uiState.update {
            it.copy(passwordPrompt = null, status = SessionStatus.Failed(ConnectionFailure.AuthenticationFailed(null)))
        }
    }

    /** Try Again / Reconnect: a fresh start, asking for the password again if needed. */
    fun retry() {
        reconnectJob?.cancel()
        reconnectAttempt = 0
        passwordPrompts = 0
        _uiState.update { it.copy(status = SessionStatus.Connecting) }
        if (password != null) {
            connect()
        } else {
            viewModelScope.launch { loadPasswordAndConnect() }
        }
    }

    /** Connect Anyway, after a computer that proved its identity before could not. */
    fun connectWithoutVerifying() = retry()

    fun disconnect() {
        reconnectJob?.cancel()
        releaseHeldInput()
        connection?.close()
    }

    /** The app went to the background: the session ends cleanly after a grace period. */
    fun onBackground() {
        backgroundJob?.cancel()
        backgroundJob = viewModelScope.launch {
            delay(BACKGROUND_GRACE_MS)
            if (_uiState.value.status == SessionStatus.Connected) {
                endedInBackground = true
                disconnect()
            }
        }
    }

    /** Back in the foreground: a session ended by [onBackground] connects again. */
    fun onForeground() {
        backgroundJob?.cancel()
        if (endedInBackground) {
            endedInBackground = false
            retry()
        }
    }

    override fun onCleared() {
        connection?.close()
        password?.fill(0)
    }

    // endregion

    // region Display and pointer

    private fun onFrame(frame: Frame) {
        val previous = _frame.value
        _frame.value = frame
        if (previous == null || previous.bitmap.width != frame.bitmap.width || previous.bitmap.height != frame.bitmap.height) {
            updateViewport()
        }
    }

    /** The size the framebuffer is drawn into, in pixels. */
    fun layout(width: Float, height: Float) {
        if (width == viewWidth && height == viewHeight) return
        viewWidth = width
        viewHeight = height
        updateViewport()
    }

    private fun updateViewport() {
        val bitmap = _frame.value?.bitmap ?: return
        if (viewWidth <= 0f || viewHeight <= 0f) return
        mapper.viewport = mapper.viewport.resized(viewWidth, viewHeight, bitmap.width, bitmap.height)
        _uiState.update { it.copy(viewport = mapper.viewport) }
    }

    /** One step of a touch gesture, through the [PointerMapper]. */
    fun gesture(step: PointerMapper.() -> PointerMapper.Output) {
        if (mapper.viewport.remoteWidth == 0) return
        val output = mapper.step()
        _uiState.update { it.copy(viewport = mapper.viewport) }
        if (!_uiState.value.acceptsInput) return
        send(output.events)
        if (output.clicked) consumeOneShots()
    }

    /** A pinch: local zoom only, allowed in view-only sessions too. */
    fun zoom(factor: Float, focusX: Float, focusY: Float) {
        mapper.zoom(factor, com.itsmatin.marionette.android.input.ViewPoint(focusX, focusY))
        _uiState.update { it.copy(viewport = mapper.viewport) }
    }

    fun setZoom(actualSize: Boolean) {
        val viewport = mapper.viewport
        mapper.viewport = viewport.zoomedTo(if (actualSize) viewport.actualSizeZoom else 1f)
        _uiState.update { it.copy(viewport = mapper.viewport) }
    }

    fun setInputMode(mode: InputMode) {
        send(mapper.cancel().events)
        mapper.mode = mode
        _uiState.update { it.copy(inputMode = mode) }
    }

    // endregion

    // region Keyboard and clipboard

    fun tapModifier(modifier: Modifier) {
        if (!_uiState.value.acceptsInput) return
        val change = _uiState.value.modifiers.tap(modifier, style)
        _uiState.update { it.copy(modifiers = change.latch) }
        send(change.events)
    }

    fun pressKey(key: KeyCode) {
        if (!_uiState.value.acceptsInput) return
        send(translator.stroke(key, _uiState.value.modifiers.active))
        consumeOneShots()
    }

    /** Text from the system keyboard. */
    fun typeText(text: String) {
        if (!_uiState.value.acceptsInput || text.isEmpty()) return
        send(translator.text(text, _uiState.value.modifiers.active))
        consumeOneShots()
    }

    fun deleteBackward() {
        if (!_uiState.value.acceptsInput) return
        send(translator.deleteBackward(_uiState.value.modifiers.active))
        consumeOneShots()
    }

    /** Presses a shortcut, holding the chord briefly so apps that look at live modifiers see it. */
    fun shortcut(shortcut: Shortcut) {
        if (!_uiState.value.acceptsInput) return
        val style = style
        viewModelScope.launch {
            send(shortcut.pressEvents(style))
            delay(Shortcut.HOLD_MILLIS)
            send(shortcut.releaseEvents(style))
        }
    }

    /**
     * Pastes this device's clipboard: puts it on the remote clipboard and presses the paste keys
     * there (⌘V on a Mac, Ctrl+V elsewhere). Without clipboard sharing the text is typed instead.
     */
    fun paste() {
        if (!_uiState.value.acceptsInput) return
        val text = clipboardManager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (text.isNullOrEmpty()) return
        val outgoing = clipboard.toRemote(text)
        if (outgoing == null) {
            typeText(text)
            return
        }
        connection?.send(RemoteInput.Clipboard(outgoing))
        val held = _uiState.value.modifiers.active
        val pasteModifier = if (style == ModifierStyle.MAC) Modifier.COMMAND else Modifier.CONTROL
        val keysym = pasteModifier.keysym(style)!!
        val events = if (pasteModifier in held) {
            translator.stroke(KeyCode.of('v'), held)
        } else {
            listOf(RemoteInput.Key(keysym, true)) + translator.stroke(KeyCode.of('v'), held + pasteModifier) +
                RemoteInput.Key(keysym, false)
        }
        send(events)
        consumeOneShots()
    }

    /** Types the password the session signed in with. It goes on no clipboard. */
    fun typeLoginPassword() {
        val known = password ?: return
        if (!_uiState.value.acceptsInput) return
        releaseHeldInput()
        send(translator.text(String(known), emptySet()))
    }

    private fun remoteClipboard(text: String) {
        val incoming = clipboard.fromRemote(text) ?: return
        clipboardManager.setPrimaryClip(ClipData.newPlainText("Marionette", incoming))
    }

    private fun consumeOneShots() {
        val change = _uiState.value.modifiers.consumeOneShots(style)
        if (change.events.isEmpty()) return
        _uiState.update { it.copy(modifiers = change.latch) }
        send(change.events)
    }

    /** Lets go of every latched modifier and held button, so nothing stays down on the server. */
    private fun releaseHeldInput() {
        val change = _uiState.value.modifiers.releaseAll(style)
        _uiState.update { it.copy(modifiers = change.latch) }
        send(change.events + mapper.cancel().events)
    }

    private fun send(events: List<RemoteInput>) {
        val target = connection ?: return
        events.forEach(target::send)
    }

    // endregion

    private companion object {
        const val TAG = "SessionViewModel"
        const val MAX_PASSWORD_PROMPTS = 3
        const val BACKGROUND_GRACE_MS = 25_000L
    }
}
