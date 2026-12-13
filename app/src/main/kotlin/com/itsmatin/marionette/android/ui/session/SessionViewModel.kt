package com.itsmatin.marionette.android.ui.session

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ControlsEdge
import com.itsmatin.marionette.android.data.SessionChoices
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.KeystoreCipher
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.data.ThumbnailStore
import com.itsmatin.marionette.android.data.isKeystoreRefusal
import com.itsmatin.marionette.android.demo.DemoConnection
import com.itsmatin.marionette.android.input.HardwareKeys
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.KeyCode
import com.itsmatin.marionette.android.input.KeyTranslator
import com.itsmatin.marionette.android.input.Modifier
import com.itsmatin.marionette.android.input.ModifierLatch
import com.itsmatin.marionette.android.input.ModifierStyle
import com.itsmatin.marionette.android.input.PointerMapper
import com.itsmatin.marionette.android.input.RemotePoint
import com.itsmatin.marionette.android.input.Shortcut
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.input.Viewport
import com.itsmatin.marionette.android.input.ZoomMode
import com.itsmatin.marionette.android.session.AppleRung
import com.itsmatin.marionette.android.session.Backend
import com.itsmatin.marionette.android.session.ConnectionException
import com.itsmatin.marionette.android.session.ConnectionLadder
import com.itsmatin.marionette.android.session.ConnectionPrompts
import com.itsmatin.marionette.android.session.CredentialRequest
import com.itsmatin.marionette.android.session.Credentials
import com.itsmatin.marionette.android.session.KnownCredentials
import com.itsmatin.marionette.android.session.RemoteConnection
import com.itsmatin.marionette.android.session.RungRequest
import com.itsmatin.marionette.android.session.SessionChoice
import com.itsmatin.marionette.android.session.SessionChoiceRequest
import com.itsmatin.marionette.android.session.UnencryptedReason
import com.itsmatin.marionette.android.session.VncRung
import com.itsmatin.marionette.android.vnc.ClipboardBridge
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.ReconnectionPolicy
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** Where the session is. */
sealed interface SessionStatus {
    data object Loading : SessionStatus
    data object Connecting : SessionStatus
    data class Reconnecting(val attempt: Int, val of: Int) : SessionStatus
    data object Connected : SessionStatus
    /** [localNetworkBlocked]: the network could not be reached while this app may not use the local network. */
    data class Failed(val failure: ConnectionFailure, val localNetworkBlocked: Boolean = false) : SessionStatus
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
    /** How the picture is sized; the live zoom and position are in [SessionViewModel.display]. */
    val zoomMode: ZoomMode = ZoomMode.FIT,
    /** The framebuffer's size, 0 until the first frame. */
    val remoteWidth: Int = 0,
    val remoteHeight: Int = 0,
    /** A password is known for this session, so "Type Login Password" can type it. */
    val hasLoginPassword: Boolean = false,
    val isEncrypted: Boolean = false,
    /** The session fell back to a rung without encryption; shown until dismissed. */
    val unencryptedFallback: Boolean = false,
    /** The Mac's screens, when it has more than one to choose from. */
    val displays: DisplayLayout? = null,
    /** Asking whether a first session may go ahead without encryption, and why it would not be encrypted. */
    val unencryptedWarning: UnencryptedReason? = null,
    /** "Remember Password" was asked for, but the Keystore would not save it. */
    val passwordNotSaved: Boolean = false,
    /** The system bars are hidden while connected. */
    val fullScreen: Boolean = true,
    val controlsEdge: ControlsEdge = ControlsEdge.AUTO,
    val controlsCollapsed: Boolean = false,
    /** The gesture hints have not been put away yet, on any session. */
    val gestureHintsDue: Boolean = false,
    /** "Not Secure" still shows as a banner; after it, an icon on the strip says it. */
    val notSecureBanner: Boolean = false,
    /** A plain arrow marks the pointer: see [StockPointer.shows]. */
    val stockPointer: Boolean = false,
) {
    val acceptsInput: Boolean get() = status == SessionStatus.Connected && computer?.config?.viewOnly != true

    /** Connected without encryption: the screen says "Not Secure" for as long as this holds. */
    val isNotSecure: Boolean get() = status == SessionStatus.Connected && !isEncrypted
}

/**
 * Where the picture is and where the pointer is. Apart from the screen's state, since they change
 * on every step of a pinch, a pan or a pointer move: only drawing reads them.
 */
data class SessionDisplay(
    val viewport: Viewport? = null,
    val pointer: RemotePoint? = null,
    /** Where the finger holding a long press is, in view pixels, while the loupe shows. */
    val loupe: ViewPoint? = null,
)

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
    /** The settings screen's choices, read once when the session opens. */
    private val loadPreferences: suspend () -> AppPreferences = { AppPreferences() },
    /** Android 17's local network permission; asked only to explain a failure. */
    private val localNetworkAllowed: () -> Boolean = { true },
    /** Keeps a reduced copy of the last frame as the computer's library thumbnail. */
    private val saveThumbnail: (Bitmap) -> Unit = {},
    /** Keeps the zoom mode and other choices made on the session screen for the next session. */
    private val choices: SessionChoices = SessionChoices.None,
    /** TalkBack is on: the "Not Secure" banner stays longer, so there is time to hear it. */
    private val touchExploration: () -> Boolean = { false },
    /** Connects one rung of the ladder; tests replace the network. */
    private val rung: suspend (Computer, Backend, RungRequest, ConnectionPrompts) -> RemoteConnection = ::connectRung,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    private val _display = MutableStateFlow(SessionDisplay())

    /** The live viewport and pointer, read while drawing. */
    val display: StateFlow<SessionDisplay> = _display.asStateFlow()

    private val _frame = MutableStateFlow<Frame?>(null)

    /** The latest framebuffer; kept while reconnecting. */
    val frame: StateFlow<Frame?> = _frame.asStateFlow()

    private val _cursor = MutableStateFlow<CursorShape?>(null)

    /** The pointer's shape to draw over the picture, when the server sends one. */
    val cursor: StateFlow<CursorShape?> = _cursor.asStateFlow()

    private val _link = MutableStateFlow(LinkStats())

    /** What is measured about the link, sampled while the session shows (see [sampleLink]). */
    val link: StateFlow<LinkStats> = _link.asStateFlow()
    private val linkMeter = LinkMeter()

    private val policy = ReconnectionPolicy()
    private val mapper = PointerMapper(Viewport(0f, 0f, 0, 0))
    private var clipboard = ClipboardBridge(enabled = false)
    private var connection: RemoteConnection? = null
    private var connectJob: Job? = null
    private var sessionJobs: List<Job> = emptyList()
    private var reconnectJob: Job? = null
    private var backgroundJob: Job? = null
    private var reconnectAttempt = 0
    private var pendingRightClick: Job? = null

    /** Where the waiting right click goes, fixed when the fingers lifted, and where they were. */
    private var pendingRightClickAt: RemotePoint? = null
    private var pendingRightClickView: ViewPoint? = null
    private var endedInBackground = false

    /** The Mac hid its pointer. */
    private var pointerHidden = false
    private var loupeAt: ViewPoint? = null
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var coveredBottom = 0f

    private val known = KnownCredentials()
    private var savedIsProtected = false
    private var credentialAnswer: CompletableDeferred<Credentials?>? = null
    private var choiceAnswer: CompletableDeferred<SessionChoice?>? = null
    private var unencryptedAnswer: CompletableDeferred<Boolean>? = null
    private var declinedUnencrypted = false
    private var acceptedChoice: SessionChoice? = null
    private var promptCancelled = false

    /** The "Not Secure" banner shows once a session; a reconnection keeps the icon only. */
    private var notSecureBannerShown = false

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
            val preferences = loadPreferences()
            clipboard = ClipboardBridge(enabled = computer.config.shareClipboard, mode = preferences.clipboardMode)
            mapper.naturalScrolling = preferences.naturalScrolling
            mapper.pointerSpeed = preferences.pointerSpeed
            mapper.mode = preferences.inputMode
            mapper.viewport = mapper.viewport.copy(mode = preferences.zoomMode)
            _uiState.update {
                it.copy(
                    inputMode = preferences.inputMode,
                    zoomMode = preferences.zoomMode,
                    fullScreen = preferences.fullScreen,
                    controlsEdge = preferences.controlsEdge,
                    controlsCollapsed = preferences.controlsCollapsed,
                    gestureHintsDue = !preferences.gestureHintsSeen,
                )
            }
            known.username = computer.config.username
            _uiState.update { it.copy(computer = computer, status = SessionStatus.Connecting) }
            if (computer.isDemo) connect() else loadPasswordAndConnect()
        }
    }

    // region Connecting

    private suspend fun loadPasswordAndConnect() {
        val computer = _uiState.value.computer ?: return
        when (secrets.status(computer)) {
            SecretStore.Status.NONE -> connect()
            SecretStore.Status.SAVED -> {
                known.setOwn(runCatching { secrets.password(computer) }.getOrNull(), saved = true)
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
                known.setOwn(
                    try {
                        secrets.password(computer)
                    } catch (error: Exception) {
                        if (!isKeystoreRefusal(error)) throw error
                        null
                    },
                    saved = true,
                )
            }
            connect()
        }
    }

    private fun connect() {
        val computer = _uiState.value.computer ?: return
        if (computer.isDemo) {
            connectDemo()
            return
        }
        closeConnection()
        connectJob?.cancel()
        promptCancelled = false
        declinedUnencrypted = false
        known.discardTyped()
        connectJob = viewModelScope.launch {
            val own = computer.backend
            val requiresServerAuthentication =
                own == Backend.APPLE && !allowUnverified && secrets.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
            val requiresEncryption = secrets.hasMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE)
            val outcome = try {
                ConnectionLadder.connect<RemoteConnection>(
                    own = own,
                    computerName = computer.displayName,
                    isFirstContact = computer.isFirstContact,
                    requiresServerAuthentication = requiresServerAuthentication,
                    requiresEncryption = requiresEncryption,
                    allowUnencrypted = prompts::allowUnencrypted,
                ) { backend, request -> rung(computer, backend, request, prompts) }
            } catch (error: ConnectionException) {
                // A rung stopped by a cancel says so as a closed socket; a cancelled attempt is not a failure.
                ensureActive()
                failed(error.failure)
                return@launch
            } finally {
                _uiState.update { it.copy(credentialPrompt = null, sessionChoice = null, waitingFor = null, unencryptedWarning = null) }
            }
            connected(computer, own, outcome)
        }
    }

    /** The demo needs no ladder, password or network, and leaves nothing behind in the library. */
    private fun connectDemo() {
        closeConnection()
        val session = DemoConnection()
        attach(session)
        _uiState.update {
            it.copy(status = SessionStatus.Connected, info = session.info, isEncrypted = true, unencryptedFallback = false)
        }
    }

    /** The questions the ladder's rungs ask, answered from memory where they may be. */
    private val prompts = object : ConnectionPrompts {
        override suspend fun credentials(request: CredentialRequest): Credentials? {
            known.withoutAsking(request)?.let { return it }
            val answer = CompletableDeferred<Credentials?>()
            credentialAnswer = answer
            _uiState.update { it.copy(credentialPrompt = CredentialPrompt(request, known.username), waitingFor = null) }
            val given = answer.await()
            _uiState.update { it.copy(credentialPrompt = null) }
            if (given == null) {
                promptCancelled = true
                return null
            }
            return known.typed(request, given)
        }

        override fun knownPassword(fromFallbackRung: Boolean): ByteArray? = known.known(fromFallbackRung)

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

        override suspend fun allowUnencrypted(reason: UnencryptedReason): Boolean {
            val answer = CompletableDeferred<Boolean>()
            unencryptedAnswer = answer
            _uiState.update { it.copy(unencryptedWarning = reason, waitingFor = null) }
            val agreed = answer.await()
            _uiState.update { it.copy(unencryptedWarning = null) }
            if (!agreed) declinedUnencrypted = true
            return agreed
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

    /** The answer to [SessionUiState.unencryptedWarning]. */
    fun answerUnencrypted(agree: Boolean) {
        unencryptedAnswer?.complete(agree)
    }

    private suspend fun connected(computer: Computer, own: Backend, outcome: ConnectionLadder.Outcome<RemoteConnection>) {
        val session = outcome.session
        // Attached first, so that a cancel from here on closes it.
        attach(session)
        reconnectAttempt = 0
        val fellBack = outcome.fallbacks.isNotEmpty() && !outcome.usesOwnProtocol && !session.isEncrypted
        _uiState.update {
            it.copy(
                status = SessionStatus.Connected,
                info = session.info,
                isEncrypted = session.isEncrypted,
                unencryptedFallback = fellBack,
            )
        }
        if (!session.isEncrypted && !notSecureBannerShown) showNotSecureBanner()

        keepTypedCredentials(computer, outcome.usesOwnProtocol)
        _uiState.update { it.copy(hasLoginPassword = known.password != null && outcome.usesOwnProtocol) }

        // What this connection showed about the computer, for the next one.
        val backend = ConnectionLadder.detectedBackend(outcome, own, computer.isFirstContact) ?: own
        val config = computer.config.copy(
            backend = backend,
            username = if (outcome.usesOwnProtocol && backend == Backend.APPLE && known.username.isNotEmpty()) known.username else computer.config.username,
        )
        if (config != computer.config) repository.update(computer.copy(config = config))
        repository.markConnected(computer.id, if (outcome.backend == Backend.APPLE) "apple" else "vnc")
        repository.get(computer.id)?.let { updated -> _uiState.update { it.copy(computer = updated) } }
        if (session.isServerAuthenticated && outcome.backend == Backend.APPLE) {
            secrets.setMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
        }
        if (session.isEncrypted) secrets.setMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE)
    }

    /** The full warning first, so it is seen; then it moves to the strip, off the picture. */
    private fun showNotSecureBanner() {
        notSecureBannerShown = true
        _uiState.update { it.copy(notSecureBanner = true) }
        viewModelScope.launch {
            delay(if (touchExploration()) NOT_SECURE_BANNER_TALKBACK_MS else NOT_SECURE_BANNER_MS)
            _uiState.update { it.copy(notSecureBanner = false) }
        }
    }

    /**
     * A typed password that worked becomes the session's; on the computer's own rung it may be
     * saved. A protected key may refuse: its unlock lasts [KeystoreCipher.UNLOCK_SECONDS], and
     * the person may have taken longer. Then they are told, and a saved password that was turned
     * down is still forgotten, as it would only fail again.
     */
    private suspend fun keepTypedCredentials(computer: Computer, ownRung: Boolean) {
        val given = known.connected(ownRung) ?: return
        try {
            var notSaved = false
            if (given.remember) {
                try {
                    secrets.savePassword(computer, given.password, protected = savedIsProtected)
                    known.markSaved()
                    return
                } catch (error: Exception) {
                    if (!isKeystoreRefusal(error)) throw error
                    Log.w(TAG, "Could not save the password", error)
                    notSaved = true
                }
            }
            if (known.savedRejected) {
                secrets.forgetPassword(computer.id)
                known.savedRejected = false
            }
            if (notSaved) _uiState.update { it.copy(passwordNotSaved = true) }
        } finally {
            given.password.fill(0)
        }
    }

    fun dismissPasswordNotSaved() {
        _uiState.update { it.copy(passwordNotSaved = false) }
    }

    private fun attach(session: RemoteConnection) {
        connection = session
        linkMeter.start(System.nanoTime())
        if (clipboard.sendsAutomatically(session.isEncrypted && session.supportsClipboard)) {
            clipboardManager.addPrimaryClipChangedListener(localClipboardListener)
        }
        session.onEnded { reason -> viewModelScope.launch { if (connection === session) ended(reason) } }
        session.onClipboard { text -> viewModelScope.launch { if (connection === session) remoteClipboard(text) } }
        sessionJobs = listOf(
            viewModelScope.launch { session.frame.filterNotNull().collect(::onFrame) },
            viewModelScope.launch {
                session.cursor.collect {
                    _cursor.value = it
                    updateStockPointer()
                }
            },
            viewModelScope.launch {
                session.pointerHidden.collect {
                    pointerHidden = it
                    updateStockPointer()
                }
            },
            viewModelScope.launch {
                session.displays.collect { layout ->
                    _uiState.update { it.copy(displays = layout?.takeIf { l -> l.screens.size > 1 }) }
                }
            },
        )
    }

    /** In Automatic clipboard mode, what this device copies goes over while the app is in front. */
    private val localClipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        val target = connection ?: return@OnPrimaryClipChangedListener
        val clip = clipboardManager.primaryClip?.takeIf { it.itemCount > 0 } ?: return@OnPrimaryClipChangedListener
        val text = clip.getItemAt(0).text?.toString().orEmpty()
        if (text.isEmpty()) return@OnPrimaryClipChangedListener
        val sensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        val outgoing = clipboard.localChanged(text, sensitive, isEncrypted = target.isEncrypted && target.supportsClipboard)
        if (outgoing != null) target.send(RemoteInput.Clipboard(outgoing))
    }

    /** Sampling of the link starts again; until now, it was stopped. */
    fun startLinkSampling(now: Long = System.nanoTime()) = linkMeter.start(now)

    fun stopLinkSampling(now: Long = System.nanoTime()) = linkMeter.stop(now)

    /** Called about once a second while the session shows. */
    fun sampleLink(now: Long = System.nanoTime()) {
        val session = connection
        _link.value = if (session == null || _uiState.value.status != SessionStatus.Connected) {
            LinkStats()
        } else {
            linkMeter.sample(now, session.screenUpdates, session.heardAt, session.roundTripMillis, session.measuresRoundTrip)
        }
    }

    private fun closeConnection() {
        _link.value = LinkStats()
        clipboardManager.removePrimaryClipChangedListener(localClipboardListener)
        sessionJobs.forEach { it.cancel() }
        sessionJobs = emptyList()
        connection?.close()
        connection = null
    }

    private fun failed(failure: ConnectionFailure) {
        if (failure == ConnectionFailure.Cancelled) {
            // A refused warning or a cancelled sign-in leaves the screen with a way to try again; a
            // closed screen needs nothing.
            if (declinedUnencrypted) {
                _uiState.update { it.copy(status = SessionStatus.Failed(ConnectionFailure.NotEncrypted(null))) }
                return
            }
            if (promptCancelled) _uiState.update { it.copy(status = SessionStatus.Failed(ConnectionFailure.AuthenticationFailed(null, cancelled = true))) }
            return
        }
        val lostAgain = failure is ConnectionFailure.Unreachable || failure == ConnectionFailure.TimedOut
        if (reconnectAttempt in 1 until policy.attempts && lostAgain) {
            scheduleReconnect(reconnectAttempt + 1)
            return
        }
        reconnectAttempt = 0
        // The address may be on the internet, so the attempt went ahead; it failed the way a
        // blocked local network fails, so that is the likely cause.
        val blocked = lostAgain && !localNetworkAllowed()
        _uiState.update { it.copy(status = SessionStatus.Failed(failure, localNetworkBlocked = blocked)) }
    }

    private fun ended(reason: DisconnectReason) {
        captureThumbnail()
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
        if (known.password != null) {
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
        if (connection != null) captureThumbnail()
        reconnectJob?.cancel()
        connectJob?.cancel()
        releaseHeldInput()
        closeConnection()
    }

    /**
     * The app went to the background: the Mac stops pushing pictures, and after a grace period
     * the session, or an attempt or reconnection still going on, ends cleanly.
     */
    fun onBackground() {
        connection?.setSuspended(true)
        backgroundJob?.cancel()
        backgroundJob = viewModelScope.launch {
            delay(BACKGROUND_GRACE_MS)
            val status = _uiState.value.status
            if (status == SessionStatus.Connected || status == SessionStatus.Connecting || status is SessionStatus.Reconnecting) {
                endedInBackground = true
                disconnect()
                // Not connected any more; the way back is a fresh attempt.
                _uiState.update { it.copy(status = SessionStatus.Connecting) }
            }
        }
    }

    /** Back in the foreground: a session ended by [onBackground] connects again. */
    fun onForeground() {
        backgroundJob?.cancel()
        if (endedInBackground) {
            endedInBackground = false
            retry()
        } else {
            connection?.setSuspended(false)
        }
    }

    override fun onCleared() {
        closeConnection()
        known.wipe()
    }

    /** The last frame becomes the library's picture of the computer, as in the iOS app. */
    private fun captureThumbnail() {
        if (_uiState.value.computer?.isDemo != false) return
        val frame = _frame.value?.bitmap ?: return
        val reduced = try {
            ThumbnailStore.reduce(frame)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not copy the frame for a thumbnail", error)
            return
        }
        saveThumbnail(reduced)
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

    /**
     * The size the framebuffer is drawn into, in pixels, and how much of its bottom the system
     * keyboard and the key bar cover.
     */
    fun layout(width: Float, height: Float, coveredBottom: Float = 0f) {
        if (width == viewWidth && height == viewHeight && coveredBottom == this.coveredBottom) return
        val sized = width != viewWidth || height != viewHeight
        viewWidth = width
        viewHeight = height
        this.coveredBottom = coveredBottom
        if (sized) updateViewport() else cover()
    }

    private fun cover() {
        if (mapper.viewport.remoteWidth == 0) return
        mapper.viewport = mapper.viewport.covered(coveredBottom, mapper.pointer, PointerMapper.FOLLOW_MARGIN)
        publishViewport()
    }

    private fun updateViewport() {
        val bitmap = _frame.value?.bitmap ?: return
        if (viewWidth <= 0f || viewHeight <= 0f) return
        val first = mapper.viewport.remoteWidth == 0
        mapper.viewport = mapper.viewport.resized(viewWidth, viewHeight, bitmap.width, bitmap.height)
        // The server does not say where its pointer is, so it starts in the middle, not the corner.
        if (first) mapper.centrePointer()
        cover()
    }

    private fun publishViewport() {
        val viewport = mapper.viewport
        _display.value = SessionDisplay(
            viewport.takeIf { it.remoteWidth > 0 },
            mapper.pointer.takeIf { viewport.remoteWidth > 0 },
            loupeAt.takeIf { viewport.remoteWidth > 0 },
        )
        // Unchanged values do not emit, so the screen recomposes only when these change.
        _uiState.update { it.copy(zoomMode = viewport.mode, remoteWidth = viewport.remoteWidth, remoteHeight = viewport.remoteHeight) }
    }

    private fun updateStockPointer() {
        val shows = StockPointer.shows(mapper.mode, _cursor.value, pointerHidden, connection?.drawsPointer == true)
        _uiState.update { it.copy(stockPointer = shows) }
    }

    /**
     * Shows the loupe over the finger at [at], or puts it away with `null`. Only in touch mode
     * with a session that takes input: there the finger aims, and the loupe shows at what.
     */
    fun loupe(at: ViewPoint?) {
        val shown = at?.takeIf { takesTouch && mapper.mode == InputMode.TOUCH }
        if (shown == loupeAt) return
        loupeAt = shown
        publishViewport()
    }

    /** A touch can click: the session takes input and the first frame came. */
    val takesTouch: Boolean get() = mapper.viewport.remoteWidth > 0 && _uiState.value.acceptsInput

    /** One step of a touch gesture, through the [PointerMapper]. */
    fun gesture(step: PointerMapper.() -> PointerMapper.Output) {
        if (mapper.viewport.remoteWidth == 0) return
        // Another gesture: the two-finger tap before it was not the first of a double tap.
        flushRightClick()
        apply(step)
    }

    private fun apply(step: PointerMapper.() -> PointerMapper.Output) {
        val output = mapper.step()
        publishViewport()
        if (!_uiState.value.acceptsInput) return
        send(output.events)
        if (output.clicked) consumeOneShots()
    }

    /**
     * A two-finger tap. Its right click waits [DOUBLE_TAP_MS] for a second tap within
     * [doubleTapSlop] view pixels, which instead zooms in on the fingers or back out (a one-finger
     * double tap stays a double click). The click goes where the fingers were when they lifted.
     */
    fun twoFingerTap(at: ViewPoint, doubleTapSlop: Float) {
        if (mapper.viewport.remoteWidth == 0) return
        val previous = pendingRightClickView
        if (pendingRightClick?.isActive == true && previous != null &&
            hypot(at.x - previous.x, at.y - previous.y) <= doubleTapSlop
        ) {
            dropRightClick()
            mapper.viewport = mapper.viewport.toggledZoom(at)
            publishViewport()
            return
        }
        flushRightClick()
        pendingRightClickAt = mapper.target(at)
        pendingRightClickView = at
        pendingRightClick = viewModelScope.launch {
            delay(DOUBLE_TAP_MS)
            flushRightClick()
        }
    }

    /** Sends a waiting right click now. */
    private fun flushRightClick() {
        val point = pendingRightClickAt ?: return
        dropRightClick()
        apply { rightClick(point) }
    }

    private fun dropRightClick() {
        pendingRightClick?.cancel()
        pendingRightClick = null
        pendingRightClickAt = null
        pendingRightClickView = null
    }

    /** A fling can move the picture: touch mode, and the picture is bigger than the view. */
    fun canPan(): Boolean = mapper.mode == InputMode.TOUCH && mapper.viewport.isPannable

    /** One step of a fling. False once the picture reached its edges and stopped. */
    fun pan(delta: ViewPoint): Boolean {
        if (!canPan()) return false
        val before = mapper.viewport.offset
        mapper.viewport = mapper.viewport.pannedBy(delta)
        if (mapper.viewport.offset == before) return false
        publishViewport()
        return true
    }

    /**
     * How fast the picture follows a drag held at [at] near an edge: only for a touch-mode drag
     * that holds the button, and only where there is more of the picture to bring in.
     */
    fun autoPanVelocity(at: ViewPoint, edgeWidth: Float, maxSpeed: Float): ViewPoint {
        val none = ViewPoint(0f, 0f)
        if (mapper.mode != InputMode.TOUCH || mapper.buttons == 0 || !takesTouch) return none
        return mapper.viewport.edgeAutoPanVelocity(at, edgeWidth, maxSpeed)
    }

    /**
     * One frame of edge auto-pan, [seconds] after the last: the picture moves, and the held
     * button follows what is now under the resting finger. False once there is nothing to do.
     */
    fun autoPan(at: ViewPoint, seconds: Float, edgeWidth: Float, maxSpeed: Float): Boolean {
        val velocity = autoPanVelocity(at, edgeWidth, maxSpeed)
        if (velocity == ViewPoint(0f, 0f)) return false
        val step = seconds.coerceIn(0f, MAX_AUTO_PAN_STEP_S)
        val before = mapper.viewport.offset
        mapper.viewport = mapper.viewport.pannedBy(ViewPoint(velocity.x * step, velocity.y * step))
        if (mapper.viewport.offset == before) return step == 0f
        gesture { drag(at, ViewPoint(0f, 0f)) }
        return true
    }

    /** A pinch: local zoom only, allowed in view-only sessions too. */
    fun zoom(factor: Float, focus: ViewPoint, pan: ViewPoint) {
        // Before the first frame there is nothing to zoom, and the saved mode must stay.
        if (mapper.viewport.remoteWidth == 0) return
        flushRightClick()
        mapper.zoom(factor, focus, pan)
        publishViewport()
    }

    fun zoomEnded() {
        if (mapper.viewport.remoteWidth == 0) return
        mapper.zoomEnded()
        publishViewport()
        // A pinch that snapped to a mode chose it; a free zoom is not kept.
        val mode = mapper.viewport.mode
        if (mode != ZoomMode.FREE) viewModelScope.launch { choices.setZoomMode(mode) }
    }

    /** The zoom button: the next of fit, fill and actual size. */
    fun nextZoomMode() = setZoomMode(mapper.viewport.nextMode())

    /** Fit, fill or actual size, kept for the next session. */
    fun setZoomMode(mode: ZoomMode) {
        flushRightClick()
        mapper.viewport = mapper.viewport.withMode(mode)
        publishViewport()
        viewModelScope.launch { choices.setZoomMode(mode) }
    }

    fun setFullScreen(on: Boolean) {
        _uiState.update { it.copy(fullScreen = on) }
        viewModelScope.launch { choices.setFullScreen(on) }
    }

    /** The gesture hints were read: they are not shown again. */
    fun dismissGestureHints() {
        _uiState.update { it.copy(gestureHintsDue = false) }
        viewModelScope.launch { choices.setGestureHintsSeen() }
    }

    /** Moves the control strip to [edge], for this and later sessions. */
    fun setControlsEdge(edge: ControlsEdge) {
        _uiState.update { it.copy(controlsEdge = edge) }
        viewModelScope.launch { choices.setControlsEdge(edge) }
    }

    /** Folds the control strip to a handle, or unfolds it, for this and later sessions. */
    fun setControlsCollapsed(collapsed: Boolean) {
        _uiState.update { it.copy(controlsCollapsed = collapsed) }
        viewModelScope.launch { choices.setControlsCollapsed(collapsed) }
    }

    fun setInputMode(mode: InputMode) {
        flushRightClick()
        send(mapper.cancel().events)
        loupe(null)
        mapper.mode = mode
        _uiState.update { it.copy(inputMode = mode) }
        updateStockPointer()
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

    /**
     * A key from a hardware keyboard. Its own modifiers are pressed around the stroke, on top of
     * any latched in the key bar.
     */
    fun hardwareKey(action: HardwareKeys.Action) {
        if (!_uiState.value.acceptsInput) return
        when (action) {
            is HardwareKeys.Action.Text -> typeText(action.text)
            is HardwareKeys.Action.Stroke -> {
                val latched = _uiState.value.modifiers.active
                val extra = Modifier.pressOrder.filter { it in action.modifiers && it !in latched }.mapNotNull { it.keysym(style) }
                send(
                    extra.map { RemoteInput.Key(it, true) } +
                        translator.stroke(action.key, latched + action.modifiers) +
                        extra.reversed().map { RemoteInput.Key(it, false) },
                )
                consumeOneShots()
            }
        }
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
        val password = known.password ?: return
        if (!_uiState.value.acceptsInput || !_uiState.value.hasLoginPassword) return
        releaseHeldInput()
        send(translator.text(String(password), emptySet()))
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
        dropRightClick()
        val change = _uiState.value.modifiers.releaseAll(style)
        _uiState.update { it.copy(modifiers = change.latch) }
        send(change.events + mapper.cancel().events)
    }

    private fun send(events: List<RemoteInput>) {
        val target = connection ?: return
        events.forEach(target::send)
    }

    // endregion

    companion object {
        private const val TAG = "SessionViewModel"
        private const val BACKGROUND_GRACE_MS = 25_000L

        /** How long a two-finger tap waits for a second one; Android's double-tap timeout. */
        const val DOUBLE_TAP_MS = 300L

        /** A late frame moves the picture no further than this much time's worth, as on iOS. */
        const val MAX_AUTO_PAN_STEP_S = 0.1f

        /** How long "Not Secure" shows in full after connecting. */
        const val NOT_SECURE_BANNER_MS = 4_000L

        /** The same with TalkBack on: long enough to hear it and find it by touch. */
        const val NOT_SECURE_BANNER_TALKBACK_MS = 10_000L
    }
}

private suspend fun connectRung(computer: Computer, backend: Backend, request: RungRequest, prompts: ConnectionPrompts): RemoteConnection {
    val host = computer.config.host
    val port = computer.config.port ?: ComputerConfig.DEFAULT_PORT
    return when (backend) {
        Backend.APPLE -> AppleRung.connect(host, port, request, computer.config.viewOnly, prompts)
        Backend.VNC -> VncRung.connect(host, port, request, prompts)
    }
}
