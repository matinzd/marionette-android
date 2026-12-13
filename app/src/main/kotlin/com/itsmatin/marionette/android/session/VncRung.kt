package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import com.itsmatin.marionette.android.vnc.VncConnection
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The plain VNC rung, over LibVNCClient. It first tries the password known without asking (none
 * on a Mac's fallback rung), then asks when the server wants one, up to three times.
 */
object VncRung {
    const val MAX_PROMPTS = 3

    /**
     * TCP connect (up to 20 s for a sleeping computer) and the RFB handshake. LibVNCClient reads
     * the handshake with no timeout of its own, so a server that accepts TCP and then says
     * nothing would otherwise keep the attempt waiting for ever.
     */
    const val ATTEMPT_TIMEOUT_MS = 40_000L

    suspend fun connect(host: String, port: Int, request: RungRequest, prompts: ConnectionPrompts): VncRemote {
        var password = prompts.knownPassword(fromFallbackRung = !request.isOwn)
        var prompted = 0
        while (true) {
            val remote = VncRemote(host, port, password)
            val tried = password != null
            password?.fill(0)
            val result = try {
                withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) { remote.connected.await() }
            } catch (cancel: CancellationException) {
                remote.close()
                throw cancel
            }
            if (result == null) {
                remote.close()
                throw ConnectionException(ConnectionFailure.TimedOut)
            }
            when (result) {
                is VncRemote.Result.Connected -> return remote
                is VncRemote.Result.Failed -> {
                    if (!result.needsPassword || prompted == MAX_PROMPTS) throw ConnectionException(result.failure)
                    prompted++
                    val credentials = prompts.credentials(
                        CredentialRequest(prompted, rejected = tried, fromFallbackRung = !request.isOwn, needsUsername = false),
                    ) ?: throw ConnectionException(ConnectionFailure.Cancelled)
                    password = credentials.password
                }
            }
        }
    }
}

/** A plain VNC session. It proves nothing about the server and is never encrypted. */
class VncRemote(host: String, port: Int, password: ByteArray?) : RemoteConnection {
    sealed interface Result {
        data object Connected : Result
        class Failed(val failure: ConnectionFailure, val needsPassword: Boolean) : Result
    }

    val connected = CompletableDeferred<Result>()
    private var endHandler: ((DisconnectReason) -> Unit)? = null
    private var pendingEnd: DisconnectReason? = null
    // Set on the main thread, read on the session thread.
    @Volatile private var clipboardHandler: ((String) -> Unit)? = null
    @Volatile private var serverInfo: ServerInfo? = null

    private val connection = VncConnection(
        host,
        port,
        password,
        object : VncConnection.Listener {
            override fun onConnected(info: ServerInfo) {
                serverInfo = info
                connected.complete(Result.Connected)
            }

            override fun onFailed(failure: ConnectionFailure, needsPassword: Boolean) {
                connected.complete(Result.Failed(failure, needsPassword))
            }

            override fun onEnded(reason: DisconnectReason) {
                val handler = synchronized(this@VncRemote) { endHandler.also { if (it == null) pendingEnd = reason } }
                handler?.invoke(reason)
            }

            override fun onClipboard(text: String) {
                clipboardHandler?.invoke(text)
            }
        },
    ).also { it.start() }

    override val info: ServerInfo get() = checkNotNull(serverInfo)
    override val frame: StateFlow<Frame?> = connection.frame
    override val cursor: StateFlow<CursorShape?> = connection.cursor
    override val displays: StateFlow<DisplayLayout?> = MutableStateFlow(null)
    override val supportsClipboard = true
    override val screenUpdates: Long get() = connection.screenUpdates
    override val heardAt: Long? get() = connection.heardAt
    override val roundTripMillis: Int? get() = connection.roundTripMillis
    override val measuresRoundTrip = true
    override val isEncrypted = false
    override val isServerAuthenticated = false

    override fun onEnded(handler: (DisconnectReason) -> Unit) {
        val pending = synchronized(this) {
            endHandler = handler
            pendingEnd
        }
        pending?.let(handler)
    }

    override fun onClipboard(handler: (String) -> Unit) {
        clipboardHandler = handler
    }

    override fun send(input: RemoteInput) = connection.send(input)

    override fun selectDisplay(id: Long?) = Unit

    override fun setSuspended(suspended: Boolean) = connection.setSuspended(suspended)

    override fun close() = connection.close()
}
