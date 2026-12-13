// Behaviour follows Marionette for iOS (Packages/AppleScreenSharing/Sources/AppleScreenSharing/
// AppleScreenSharingBackend.swift and ARDSessionCore.swift), Copyright © 2026 Turing Software, LLC, licensed under
// the Apache License, Version 2.0.
package com.itsmatin.marionette.android.session

import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.createBitmap
import com.itsmatin.marionette.android.ard.AppleEngine
import com.itsmatin.marionette.android.ard.AppleHandshake
import com.itsmatin.marionette.android.ard.AppleSink
import com.itsmatin.marionette.android.ard.ArdException
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.ard.MalformedException
import com.itsmatin.marionette.android.ard.RecordException
import com.itsmatin.marionette.android.ard.SessionSelectCommand
import com.itsmatin.marionette.android.ard.SessionSelectOffer
import com.itsmatin.marionette.android.ard.SessionSelectResult
import com.itsmatin.marionette.android.ard.ViewerMode
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** The Apple rung: one connection per sign-in attempt, as a refused login leaves the connection unusable. */
object AppleRung {
    private const val TAG = "AppleRung"
    const val CONNECT_TIMEOUT_MS = 20_000

    /** The opening exchange is a few bytes; the time goes on the login's key agreement. */
    const val HANDSHAKE_TIMEOUT_MS = 20_000

    /** Asking the console user waits on a person. The Mac sets no limit; this bounds a request nobody sees. */
    const val CONSOLE_ANSWER_TIMEOUT_MS = 600_000

    /** A first login to an account's own session sets up its home folder. */
    const val SESSION_LOGIN_TIMEOUT_MS = 90_000
    const val MAX_ATTEMPTS = 3

    suspend fun connect(
        host: String,
        port: Int,
        request: RungRequest,
        viewOnly: Boolean,
        prompts: ConnectionPrompts,
    ): AppleConnection {
        var rejected = false
        for (attempt in 1..MAX_ATTEMPTS) {
            val socket = Socket()
            var handedOver = false
            try {
                blocking(socket) {
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                    socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                }
                val handshake = AppleHandshake(
                    BufferedInputStream(socket.getInputStream()),
                    socket.getOutputStream(),
                    AppleHandshake.Config(
                        viewerMode = if (viewOnly) ViewerMode.OBSERVE else ViewerMode.CONTROL,
                        // Apple's pasteboard is not read yet (pasting types the text), so it is not asked for.
                        watchesPasteboard = false,
                        requiresEncryption = request.requiresEncryption,
                    ),
                )
                // What answers is checked before anything is asked: a server that is not a Mac is
                // left to the next rung without a question about a Mac's account.
                blocking(socket) { handshake.expectAppleServer() }
                val credentials = prompts.credentials(CredentialRequest(attempt, rejected, !request.isOwn, needsUsername = true))
                    ?: throw ConnectionException(ConnectionFailure.Cancelled)
                try {
                    val loggedIn = blocking(socket) { handshake.logIn(credentials.username, credentials.password) }
                    // A server that is not a Mac may choose not to encrypt, but the bit that says so
                    // travels in clear. On first contact the person decides before the session opens.
                    if (request.isFirstContact && !request.requiresEncryption && !loggedIn.isMac && !loggedIn.offersEncryption &&
                        !prompts.allowUnencrypted(UnencryptedReason.WILL_NOT_ENCRYPT)
                    ) {
                        throw ConnectionException(ConnectionFailure.Cancelled)
                    }
                    loggedIn.sessionSelect?.let { selectSession(it, socket, handshake, credentials, prompts) }
                    socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                    val established = blocking(socket) { handshake.open() }
                    val connection = AppleConnection(socket, established, host)
                    connection.start()
                    handedOver = true
                    return connection
                } catch (_: ArdException.AuthenticationFailed) {
                    rejected = true
                } catch (_: ArdException.CredentialTooLong) {
                    rejected = true
                } finally {
                    credentials.password.fill(0)
                    handshake.forgetKeys()
                }
            } catch (error: IOException) {
                throw ConnectionException(failure(error, host))
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                // What a server sends before it proves anything must not end the app.
                Log.w(TAG, "Handshake failed", error)
                throw ConnectionException(ConnectionFailure.ProtocolViolation(error.message))
            } finally {
                if (!handedOver) runCatching { socket.close() }
            }
        }
        throw ConnectionException(ConnectionFailure.AuthenticationFailed(null))
    }

    /** Puts the Mac's session-select offer to the person until the Mac accepts an answer. */
    private suspend fun selectSession(
        first: SessionSelectOffer,
        socket: Socket,
        handshake: AppleHandshake,
        credentials: Credentials,
        prompts: ConnectionPrompts,
    ) {
        var offer = first
        var declined = false
        var triedConsole = false
        while (true) {
            val command = if (offer.offers(SessionSelectCommand.CONNECT_TO_CONSOLE) && !triedConsole) {
                // Offered outright: nothing to ask anyone. (Unverified: macOS 27 never offers it.)
                triedConsole = true
                SessionSelectCommand.CONNECT_TO_CONSOLE
            } else {
                val choices = buildList {
                    if (offer.offers(SessionSelectCommand.ASK_CONSOLE_USER)) add(SessionChoice.ASK_TO_SHARE)
                    if (offer.offers(SessionSelectCommand.LOG_IN_AS_SELF)) add(SessionChoice.LOG_IN_AS_SELF)
                }
                if (choices.isEmpty()) throw ConnectionException(ConnectionFailure.PermissionDenied(null))
                val choice = prompts.sessionChoice(SessionChoiceRequest(offer.consoleUser, choices, declined))
                    ?: throw ConnectionException(ConnectionFailure.Cancelled)
                if (choice == SessionChoice.ASK_TO_SHARE) {
                    prompts.waitingForRemoteUser(offer.consoleUser)
                    SessionSelectCommand.ASK_CONSOLE_USER
                } else {
                    SessionSelectCommand.LOG_IN_AS_SELF
                }
            }
            socket.soTimeout = if (command == SessionSelectCommand.LOG_IN_AS_SELF) SESSION_LOGIN_TIMEOUT_MS else CONSOLE_ANSWER_TIMEOUT_MS
            val result = blocking(socket) {
                handshake.selectSession(command, AppleHandshake.VIEWER_NAME, credentials.username, credentials.password)
            }
            when (result) {
                SessionSelectResult.Accepted -> return
                is SessionSelectResult.Declined -> {
                    if (result.offer.commands != 0L) offer = result.offer
                    declined = true
                }
            }
        }
    }

    /**
     * Runs blocking socket work off the main thread. Cancelling the coroutine closes the socket,
     * which is the only way to wake a blocked read, and interrupts the thread, which stops the
     * password stretching of an SRP login.
     */
    private suspend fun <T> blocking(socket: Socket, block: () -> T): T = withContext(Dispatchers.IO) {
        var done = false
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!done) runCatching { socket.close() }
            }
        }
        try {
            runInterruptible { block() }
        } finally {
            done = true
            closer.cancel()
        }
    }

    fun failure(error: IOException, host: String): ConnectionFailure = when (error) {
        is ArdException.Refused -> ConnectionFailure.PermissionDenied(error.reason.ifBlank { null })
        is ArdException.AuthenticationFailed, is ArdException.CredentialTooLong -> ConnectionFailure.AuthenticationFailed(null)
        is ArdException.ServerNotAuthenticated -> ConnectionFailure.ServerNotAuthenticated
        is ArdException.NotEncrypted -> ConnectionFailure.NotEncrypted(error.message)
        is ArdException.Unsupported -> ConnectionFailure.UnsupportedServer(error.message)
        is ArdException.OtherProtocol -> ConnectionFailure.OtherProtocol("RFB ${error.version}")
        is ArdException.ProtocolViolation, is MalformedException, is RecordException -> {
            Log.i(TAG, "Protocol violation: ${error.message}")
            ConnectionFailure.ProtocolViolation(error.message)
        }
        is SocketTimeoutException -> ConnectionFailure.TimedOut
        is EOFException -> ConnectionFailure.Unreachable(host, "The computer closed the connection.")
        else -> ConnectionFailure.forSocket(error, host)
    }
}

/**
 * A Standard-mode session with a Mac, after the handshake: a reader thread that draws into a
 * [Bitmap], and an input thread that sends what the person does, encrypted.
 */
class AppleConnection(
    private val socket: Socket,
    private val established: AppleHandshake.Established,
    host: String,
) : RemoteConnection {
    private val _frame = MutableStateFlow<Frame?>(null)
    override val frame: StateFlow<Frame?> = _frame.asStateFlow()
    private val _cursor = MutableStateFlow<CursorShape?>(null)
    override val cursor: StateFlow<CursorShape?> = _cursor.asStateFlow()
    private val _pointerHidden = MutableStateFlow(false)
    override val pointerHidden: StateFlow<Boolean> = _pointerHidden.asStateFlow()
    private val _displays = MutableStateFlow<DisplayLayout?>(null)
    override val displays: StateFlow<DisplayLayout?> = _displays.asStateFlow()

    override val info = ServerInfo(
        desktopName = established.serverInit.name.ifBlank { host },
        width = established.serverInit.framebufferWidth,
        height = established.serverInit.framebufferHeight,
        isMac = established.isMac,
    )
    override val isEncrypted: Boolean get() = established.isEncrypted

    /** Only SRP logins reach a session, and SRP proves the Mac holds the account's password. */
    override val isServerAuthenticated: Boolean = true

    /** Apple's pasteboard archives are not read yet; pasting types the text instead. */
    override val supportsClipboard: Boolean = false

    /** A Mac sends a status about every 2.1 s, so a still screen is never silent for long. */
    @Volatile override var heardAt: Long? = null
        private set

    @Volatile private var closed = false
    @Volatile private var endedByUser = false

    /** Why the input thread ended the session, when it was that thread. */
    @Volatile private var failure: DisconnectReason? = null
    @Volatile private var endHandler: ((DisconnectReason) -> Unit)? = null
    private var pendingEnd: DisconnectReason? = null
    private val input = Executors.newSingleThreadScheduledExecutor { Thread(it, "apple-input") }
    private var bitmap: Bitmap? = null
    private var version = 0L

    private val sink = object : AppleSink {
        override fun resize(width: Int, height: Int) {
            bitmap = createBitmap(width, height).also { it.eraseColor(android.graphics.Color.BLACK) }
        }

        override fun pixels(x: Int, y: Int, width: Int, height: Int, argb: IntArray) {
            bitmap?.setPixels(argb, 0, width, x, y, width, height)
        }

        override fun updateEnded() {
            val current = bitmap ?: return
            _frame.value = Frame.copyOf(current, ++version)
        }

        override fun cursor(shape: CursorShape?) {
            _cursor.value = shape
        }

        override fun pointerHidden(hidden: Boolean) {
            _pointerHidden.value = hidden
        }

        override fun layout(layout: DisplayLayout) {
            _displays.value = layout
            // The new framebuffer shows once its first update has ended; until then, the old one.
            bitmap?.let { _frame.value = Frame.copyOf(it, ++version) }
        }

        override fun endedByUser() {
            endedByUser = true
        }
    }

    private val engine = AppleEngine(established, sink)

    fun start() {
        // A Mac sends a status about every two seconds, so this long a silence means it is gone.
        socket.soTimeout = SILENCE_LIMIT_MS
        schedule(AppleEngine.LAYOUT_GRACE_MILLIS) {
            if (!engine.assumeLayoutIfNoneCame()) fail(DisconnectReason.ProtocolViolation("The Mac sent no screen size."))
        }
        scheduleFlush()
        Thread(::read, "apple-session").start()
    }

    /** Ends the session from the input thread: the reader wakes on the closed socket and reports [reason]. */
    private fun fail(reason: DisconnectReason) {
        failure = reason
        runCatching { socket.close() }
    }

    private fun read() {
        val reason = try {
            // On this thread, before the first read: it sets the pixel format the parser reads with.
            engine.start()
            heardAt = System.nanoTime()
            while (!closed) {
                engine.next()
                heardAt = System.nanoTime()
            }
            DisconnectReason.UserInitiated
        } catch (error: IOException) {
            val failure = failure
            when {
                closed -> DisconnectReason.UserInitiated
                failure != null -> failure
                endedByUser -> DisconnectReason.RemoteClosed(null)
                error is EOFException -> DisconnectReason.RemoteClosed(null)
                error is SocketTimeoutException -> DisconnectReason.ConnectionLost("Nothing arrived from the Mac for 15 seconds.")
                error is ArdException || error is MalformedException || error is RecordException ->
                    DisconnectReason.ProtocolViolation(error.message)
                else -> DisconnectReason.ConnectionLost(error.message)
            }
        } catch (error: RuntimeException) {
            // A parser bug must end the session, not the app.
            Log.w(TAG, "Session failed", error)
            if (closed) DisconnectReason.UserInitiated else DisconnectReason.ProtocolViolation(error.message)
        }
        engine.close()
        finish(reason)
    }

    private fun finish(reason: DisconnectReason) {
        closed = true
        input.shutdownNow()
        runCatching { socket.close() }
        val handler = synchronized(this) {
            endHandler.also { if (it == null) pendingEnd = reason }
        }
        handler?.invoke(reason)
    }

    override fun onEnded(handler: (DisconnectReason) -> Unit) {
        val pending = synchronized(this) {
            endHandler = handler
            pendingEnd
        }
        pending?.let(handler)
    }

    override fun onClipboard(handler: (String) -> Unit) = Unit

    override fun send(input: RemoteInput) {
        when (input) {
            is RemoteInput.Key -> execute { engine.key(input.keysym, input.down) }
            is RemoteInput.Pointer -> execute { engine.pointer(input.x, input.y, input.buttons) }
            is RemoteInput.Clipboard -> Unit
        }
    }

    override fun selectDisplay(id: Long?) = execute { engine.selectDisplay(id) }

    override fun setSuspended(suspended: Boolean) = execute { engine.setSuspended(suspended) }

    override fun close() {
        if (closed) return
        closed = true
        input.shutdownNow()
        runCatching { socket.close() }
    }

    private fun scheduleFlush() {
        // Rounded up: rounded down, the last part of a millisecond would run the flush again and again.
        val delay = (engine.inputOpensAt - System.nanoTime() + 999_999) / 1_000_000
        schedule(maxOf(0, delay)) { if (engine.flushHeldInput()) scheduleFlush() }
    }

    /** Sends on the input thread; a failed write shows up as a failed read moments later. */
    private fun execute(work: () -> Unit) {
        try {
            input.execute { runCatching(work).onFailure { if (!closed) Log.i(TAG, "Send failed: ${it.message}") } }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun schedule(delayMillis: Long, work: () -> Unit) {
        try {
            input.schedule({ runCatching(work) }, delayMillis, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
        }
    }

    private companion object {
        const val TAG = "AppleConnection"
        const val SILENCE_LIMIT_MS = 15_000
    }
}
