package com.itsmatin.marionette.android.ui.session

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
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
import com.itsmatin.marionette.android.input.RemotePoint
import com.itsmatin.marionette.android.input.Shortcut
import com.itsmatin.marionette.android.input.Viewport
import com.itsmatin.marionette.android.session.AppleRung
import com.itsmatin.marionette.android.session.Backend
import com.itsmatin.marionette.android.session.ConnectionException
import com.itsmatin.marionette.android.session.ConnectionLadder
import com.itsmatin.marionette.android.session.ConnectionPrompts
import com.itsmatin.marionette.android.session.CredentialRequest
import com.itsmatin.marionette.android.session.Credentials
import com.itsmatin.marionette.android.session.RemoteConnection
import com.itsmatin.marionette.android.session.SessionChoice
import com.itsmatin.marionette.android.session.SessionChoiceRequest
import com.itsmatin.marionette.android.session.VncRung
import com.itsmatin.marionette.android.vnc.ClipboardBridge
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.ReconnectionPolicy
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import java.security.GeneralSecurityException
import kotlinx.coroutines.CompletableDeferred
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
    /** Asking for a password, and on a Mac an account name. */
    val credentialPrompt: CredentialPrompt? = null,
    /** Asking how to share a Mac that someone is using. */
    val sessionChoice: SessionChoiceRequest? = null,
    /** The Mac is asking this person whether to share the screen. */
    val waitingFor: String? = null,
    /** The saved password is protected: the screen asks the device owner to unlock it. */
    val needsUnlock: Boolean = false,
    val inputMode: InputMode = InputMode.TOUCH,
    val modifiers: ModifierLatch = ModifierLatch(),
    val viewport: Viewport? = null,
    /** Where the remote pointer is, to draw the cursor there. */
    val pointer: RemotePoint? = null,
    /** A password is known for this session, so "Type Login Password" can type it. */
    val hasLoginPassword: Boolean = false,
    val isEncrypted: Boolean = false,
    /** The session fell back to a rung without encryption; shown until dismissed. */
    val unencryptedFallback: Boolean = false,
    /** The Mac's screens, when it has more than one to choose from. */
    val displays: DisplayLayout? = null,
) {
    val acceptsInput: Boolean get() = status == SessionStatus.Connected && computer?.config?.viewOnly != true
}

data class CredentialPrompt(val request: CredentialRequest, val username: String)

/**
 * One session with a computer: finds its password, climbs the connection ladder (Apple's protocol,
 * then plain VNC), asks for credentials or a session choice when the server wants them, reconnects
 * after a lost connection, and turns gestures, keys and pastes into input. Passwords stay in memory
 * only for the session and are never logged.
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

    private val _cursor = MutableStateFlow<CursorShape?>(null)

    /** The pointer's shape to draw over the picture, when the server sends one. */
    val cursor: StateFlow<CursorShape?> = _cursor.asStateFlow()

    private val policy = ReconnectionPolicy()
    private val mapper = PointerMapper(Viewport(0f, 0f, 0, 0))
    private var clipboard = ClipboardBridge(enabled = false)
    private var connection: RemoteConnection? = null
    private var connectJob: Job? = null
    private var sessionJobs: List<Job> = emptyList()
    private var reconnectJob: Job? = null
    private var backgroundJob: Job? = null
    private var reconnectAttempt = 0
    private var endedInBackground = false
    private var viewWidth = 0f
    private var viewHeight = 0f

    /** The computer's own password: saved, or typed earlier in this session. */
    private var password: ByteArray? = null
    private var username: String = ""
    private var passwordIsSaved = false
    private var savedIsProtected = false

    /** The saved password was turned down; a typed one that works replaces or removes it. */
    private var savedRejected = false

    /** A password typed for a Mac's plain VNC rung. Kept for this session only, never saved. */
    private var fallbackPassword: ByteArray? = null

    /** What the person typed last, to keep once the connection it was for succeeds. */
    private var typed: Credentials? = null
    private var typedForFallback = false
    private var credentialAnswer: CompletableDeferred<Credentials?>? = null
    private var choiceAnswer: CompletableDeferred<SessionChoice?>? = null
    private var acceptedChoice: SessionChoice? = null
    private var promptCancelled = false

    /** Connect Anyway: a Mac that proved its identity before need not prove it this time. */
    private var allowUnverified = false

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
            username = computer.config.username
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
                setPassword(runCatching { secrets.password(computer) }.getOrNull(), saved = true)
                connect()
            }
            SecretStore.Status.PROTECTED -> {
                savedIsProtected = true
                _uiState.update { it.copy(needsUnlock = true) }
            }
        }
    }

    /** The device owner answered the unlock prompt for a protected password. */
    fun unlocked(success: Boolean) {
        _uiState.update { it.copy(needsUnlock = false) }
        val computer = _uiState.value.computer ?: return
        viewModelScope.launch {
            if (success) {
                setPassword(
                    try {
                        secrets.password(computer)
                    } catch (_: GeneralSecurityException) {
                        null
                    },
                    saved = true,
                )
            }
            connect()
        }
    }

    private fun setPassword(value: ByteArray?, saved: Boolean) {
        password?.fill(0)
        password = value
        passwordIsSaved = saved && value != null
    }

    private fun connect() {
        val computer = _uiState.value.computer ?: return
        closeConnection()
        connectJob?.cancel()
        promptCancelled = false
        typed?.password?.fill(0)
        typed = null
        connectJob = viewModelScope.launch {
            val own = computer.backend
            val requiresServerAuthentication =
                own == Backend.APPLE && !allowUnverified && secrets.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
            val requiresEncryption = secrets.hasMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE)
            val host = computer.config.host
            val port = computer.config.port ?: ComputerConfig.DEFAULT_PORT
            val outcome = try {
                ConnectionLadder.connect<RemoteConnection>(
                    own = own,
                    computerName = computer.displayName,
                    isFirstContact = computer.isFirstContact,
                    requiresServerAuthentication = requiresServerAuthentication,
                    requiresEncryption = requiresEncryption,
                ) { backend, request ->
                    when (backend) {
                        Backend.APPLE -> AppleRung.connect(host, port, request, computer.config.viewOnly, computer.config.shareClipboard, prompts)
                        Backend.VNC -> VncRung.connect(host, port, request, prompts)
                    }
                }
            } catch (error: ConnectionException) {
                failed(error.failure)
                return@launch
            } finally {
                _uiState.update { it.copy(credentialPrompt = null, sessionChoice = null, waitingFor = null) }
            }
            connected(computer, own, outcome)
        }
    }

    /** The questions the ladder's rungs ask, answered from memory where they may be. */
    private val prompts = object : ConnectionPrompts {
        override suspend fun credentials(request: CredentialRequest): Credentials? {
            if (request.fromFallbackRung) {
                val known = fallbackPassword
                if (request.attempt == 1 && !request.rejected && known != null) return Credentials("", known.copyOf(), false)
            } else {
                if (request.rejected && passwordIsSaved) savedRejected = true
                val known = password
                val nameKnown = !request.needsUsername || username.isNotEmpty()
                if (request.attempt == 1 && !request.rejected && known != null && nameKnown) {
                    return Credentials(username, known.copyOf(), false)
                }
            }
            val answer = CompletableDeferred<Credentials?>()
            credentialAnswer = answer
            _uiState.update { it.copy(credentialPrompt = CredentialPrompt(request, username), waitingFor = null) }
            val given = answer.await()
            _uiState.update { it.copy(credentialPrompt = null) }
            if (given == null) {
                promptCancelled = true
                return null
            }
            typed?.password?.fill(0)
            typed = given
            typedForFallback = request.fromFallbackRung
            return Credentials(given.username, given.password.copyOf(), given.remember)
        }

        override fun knownPassword(fromFallbackRung: Boolean): ByteArray? =
            (if (fromFallbackRung) fallbackPassword else password)?.copyOf()

        override suspend fun sessionChoice(request: SessionChoiceRequest): SessionChoice? {
            acceptedChoice?.let { if (!request.declined && it in request.choices) return it }
            val answer = CompletableDeferred<SessionChoice?>()
            choiceAnswer = answer
            _uiState.update { it.copy(sessionChoice = request, waitingFor = null) }
            val choice = answer.await()
            _uiState.update { it.copy(sessionChoice = null) }
            acceptedChoice = choice
            return choice
        }

        override fun waitingForRemoteUser(consoleUser: String) {
            _uiState.update { it.copy(waitingFor = consoleUser) }
        }
    }

    fun submitCredentials(name: String, text: String, remember: Boolean) {
        credentialAnswer?.complete(Credentials(name.trim(), text.toByteArray(), remember))
    }

    fun cancelCredentials() {
        credentialAnswer?.complete(null)
    }

    fun chooseSession(choice: SessionChoice?) {
        choiceAnswer?.complete(choice)
    }

    private suspend fun connected(computer: Computer, own: Backend, outcome: ConnectionLadder.Outcome<RemoteConnection>) {
        val session = outcome.session
        keepTypedCredentials(computer, outcome.usesOwnProtocol)
        attach(session)
        reconnectAttempt = 0
        val fellBack = outcome.fallbacks.isNotEmpty() && own == Backend.APPLE && !session.isEncrypted
        _uiState.update {
            it.copy(
                status = SessionStatus.Connected,
                info = session.info,
                hasLoginPassword = password != null && outcome.usesOwnProtocol,
                isEncrypted = session.isEncrypted,
                unencryptedFallback = fellBack,
            )
        }

        // What this connection showed about the computer, for the next one.
        val backend = ConnectionLadder.detectedBackend(outcome, own, computer.isFirstContact) ?: own
        val config = computer.config.copy(
            backend = backend,
            username = if (outcome.usesOwnProtocol && backend == Backend.APPLE && username.isNotEmpty()) username else computer.config.username,
        )
        if (config != computer.config) repository.update(computer.copy(config = config))
        repository.markConnected(computer.id, if (outcome.backend == Backend.APPLE) "apple" else "vnc")
        repository.get(computer.id)?.let { updated -> _uiState.update { it.copy(computer = updated) } }
        if (session.isServerAuthenticated && outcome.backend == Backend.APPLE) {
            secrets.setMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
        }
        if (session.isEncrypted) secrets.setMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE)
    }

    /** A typed password that worked becomes the session's; on the computer's own rung it may be saved. */
    private suspend fun keepTypedCredentials(computer: Computer, ownRung: Boolean) {
        val given = typed ?: return
        typed = null
        if (typedForFallback == ownRung) {
            // Typed for a rung that did not connect: an account password must not become a VNC one.
            given.password.fill(0)
            return
        }
        if (typedForFallback) {
            fallbackPassword?.fill(0)
            fallbackPassword = given.password
            return
        }
        setPassword(given.password, saved = false)
        if (given.username.isNotEmpty()) username = given.username
        try {
            if (given.remember) {
                secrets.savePassword(computer, given.password, protected = savedIsProtected)
                passwordIsSaved = true
            } else if (savedRejected) {
                // The saved password no longer works; keeping it would only fail again.
                secrets.forgetPassword(computer.id)
            }
            savedRejected = false
        } catch (error: Exception) {
            Log.w(TAG, "Could not save the password", error)
        }
    }

    private fun attach(session: RemoteConnection) {
        connection = session
        session.onEnded { reason -> viewModelScope.launch { if (connection === session) ended(reason) } }
        session.onClipboard { text -> viewModelScope.launch { if (connection === session) remoteClipboard(text) } }
        sessionJobs = listOf(
            viewModelScope.launch { session.frame.filterNotNull().collect(::onFrame) },
            viewModelScope.launch { session.cursor.collect { _cursor.value = it } },
            viewModelScope.launch {
                session.displays.collect { layout ->
                    _uiState.update { it.copy(displays = layout?.takeIf { l -> l.screens.size > 1 }) }
                }
            },
        )
    }

    private fun closeConnection() {
        sessionJobs.forEach { it.cancel() }
        sessionJobs = emptyList()
        connection?.close()
        connection = null
    }

    private fun failed(failure: ConnectionFailure) {
        if (failure == ConnectionFailure.Cancelled) {
            // A cancelled sign-in leaves the screen with a way to try again; a closed screen needs nothing.
            if (promptCancelled) _uiState.update { it.copy(status = SessionStatus.Failed(ConnectionFailure.AuthenticationFailed(null))) }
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

    /** Try Again / Reconnect: a fresh start, asking for the password again if needed. */
    fun retry() {
        reconnectJob?.cancel()
        reconnectAttempt = 0
        _uiState.update { it.copy(status = SessionStatus.Connecting) }
        if (password != null) {
            connect()
        } else {
            viewModelScope.launch { loadPasswordAndConnect() }
        }
    }

    /** Connect Anyway, after a computer that proved its identity before could not. */
    fun connectWithoutVerifying() {
        allowUnverified = true
        retry()
    }

    fun dismissUnencryptedNotice() {
        _uiState.update { it.copy(unencryptedFallback = false) }
    }

    fun selectDisplay(id: Long?) {
        connection?.selectDisplay(id)
    }

    fun disconnect() {
        reconnectJob?.cancel()
        connectJob?.cancel()
        releaseHeldInput()
        closeConnection()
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
        closeConnection()
        password?.fill(0)
        fallbackPassword?.fill(0)
        typed?.password?.fill(0)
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
        _uiState.update { it.copy(viewport = mapper.viewport, pointer = mapper.pointer) }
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
        val target = connection ?: return
        // Apple's pasteboard is not spoken yet: on a Mac session the text is typed instead.
        val outgoing = if (target.supportsClipboard) clipboard.toRemote(text) else null
        if (outgoing == null) {
            typeText(text)
            return
        }
        target.send(RemoteInput.Clipboard(outgoing))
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
        const val BACKGROUND_GRACE_MS = 25_000L
    }
}
