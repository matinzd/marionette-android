// SPDX-License-Identifier: GPL-3.0-or-later
package com.itsmatin.marionette.android.vnc

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.graphics.createBitmap
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import com.itsmatin.marionette.android.ard.CursorShape
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What goes to the server. Queued and sent from the session thread, in order. */
sealed interface RemoteInput {
    /** An X11 keysym going down or up. */
    data class Key(val keysym: Int, val down: Boolean) : RemoteInput

    /** The pointer at a framebuffer pixel, with RFB's button mask (see [PointerButtons]). */
    data class Pointer(val x: Int, val y: Int, val buttons: Int) : RemoteInput

    data class Clipboard(val text: String) : RemoteInput
}

/**
 * The framebuffer as the screen draws it. [version] changes with every update. The [bitmap] is
 * never written after it is published: the RenderThread reads it without a lock, so a session
 * that kept drawing into it would tear the picture.
 */
class Frame(val bitmap: Bitmap, val version: Long) {
    companion object {
        /** An immutable copy of [working], which the session goes on writing into. */
        fun copyOf(working: Bitmap, version: Long) = Frame(working.copy(Bitmap.Config.ARGB_8888, false), version)
    }
}

data class ServerInfo(val desktopName: String, val width: Int, val height: Int, val isMac: Boolean)

/**
 * One connection to a plain VNC server, on a dedicated thread: TCP connect, the RFB handshake
 * (None or VNC Authentication only), then the update loop until [close] or the server ends it.
 *
 * Listener calls come from the session thread. A connection is used once; reconnecting makes a
 * new one.
 */
class VncConnection(
    private val host: String,
    private val port: Int,
    password: ByteArray?,
    private val listener: Listener,
) {
    interface Listener {
        fun onConnected(info: ServerInfo)

        /** [needsPassword]: the server wants a password that was not given, or refused the one given. */
        fun onFailed(failure: ConnectionFailure, needsPassword: Boolean)

        fun onEnded(reason: DisconnectReason)

        fun onClipboard(text: String)
    }

    private val password: ByteArray? = password?.copyOf()
    private val inputs = ConcurrentLinkedQueue<RemoteInput>()
    private val _frame = MutableStateFlow<Frame?>(null)
    val frame: StateFlow<Frame?> = _frame.asStateFlow()
    private val _cursor = MutableStateFlow<CursorShape?>(null)

    /** The pointer's shape, once the server sent one. */
    val cursor: StateFlow<CursorShape?> = _cursor.asStateFlow()

    /** Set when the session loop starts. */
    @Volatile private var probe: IdleProbe? = null

    /** When the server last sent a message, on the `System.nanoTime()` clock; `null` before the session. */
    val heardAt: Long? get() = probe?.heardAt

    /** Updates of the screen so far, without the answers to probes: those change nothing. */
    @Volatile var screenUpdates = 0L
        private set

    /** The last round trip measured on a still screen (see [IdleProbe]). */
    val roundTripMillis: Int? get() = probe?.roundTripMillis

    @Volatile private var closed = false

    /** The app is in the background: no probes, so nothing is measured there (docs/UX.md item 16). */
    @Volatile private var suspended = false
    @Volatile private var socket: Socket? = null
    private var thread: Thread? = null

    fun start() {
        check(thread == null) { "already started" }
        thread = Thread(::run, "vnc-session").apply { start() }
    }

    fun send(input: RemoteInput) {
        if (!closed) inputs.add(input)
    }

    fun setSuspended(suspended: Boolean) {
        this.suspended = suspended
    }

    /** Ends the session, or stops the attempt. The listener hears `UserInitiated` or `Cancelled`. */
    fun close() {
        closed = true
        // Unblocks a connect or handshake that waits on the network. LibVNCClient reads a duplicate
        // of the socket's descriptor, so closing ours alone would not wake it; a shutdown does.
        socket?.let { tcp ->
            runCatching { tcp.shutdownInput() }
            runCatching { tcp.shutdownOutput() }
            runCatching { tcp.close() }
        }
    }

    private fun run() {
        val client = VncClient(callbacks)
        val tcp = Socket()
        socket = tcp
        try {
            // A close() that came before the socket was set found nothing to shut down.
            if (closed) {
                listener.onFailed(ConnectionFailure.Cancelled, false)
                return
            }
            try {
                tcp.tcpNoDelay = true
                // A sleeping computer can take 10 s to accept TCP after network wake.
                tcp.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            } catch (error: IOException) {
                listener.onFailed(if (closed) ConnectionFailure.Cancelled else ConnectionFailure.forSocket(error, host), false)
                return
            }
            if (closed) {
                listener.onFailed(ConnectionFailure.Cancelled, false)
                return
            }
            // Closed in the meantime, the socket has no descriptor left to duplicate.
            val fd = runCatching { ParcelFileDescriptor.fromSocket(tcp).detachFd() }.getOrElse {
                listener.onFailed(ConnectionFailure.Cancelled, false)
                return
            }
            if (!client.connect(fd, password)) {
                val failure = VncClient.lastFailure()
                Log.i(TAG, "Handshake failed: ${failure.kind}")
                val needsPassword = failure.kind == HandshakeFailure.Kind.PASSWORD_NEEDED ||
                    (failure.kind == HandshakeFailure.Kind.REJECTED && password != null)
                listener.onFailed(
                    if (closed) ConnectionFailure.Cancelled else ConnectionFailure.forHandshake(failure, host),
                    needsPassword && !closed,
                )
                return
            }
            val bitmap = _frame.value?.bitmap
            listener.onConnected(
                ServerInfo(
                    desktopName = client.desktopName,
                    width = bitmap?.width ?: 0,
                    height = bitmap?.height ?: 0,
                    isMac = VncClient.serverVersion() == APPLE_VERSION,
                ),
            )
            listener.onEnded(loop(client))
        } finally {
            password?.fill(0)
            client.destroy()
            runCatching { tcp.close() }
        }
    }

    private fun loop(client: VncClient): DisconnectReason {
        val probe = IdleProbe(System.nanoTime()).also { probe = it }
        while (!closed) {
            while (true) {
                val input = inputs.poll() ?: break
                if (!send(client, input)) return ended()
            }
            when (client.waitForData(WAIT_MS)) {
                -1 -> return ended()
                1 -> if (client.process()) probe.heard(System.nanoTime()) else return ended()
                // Only after a wait found nothing: a message already queued is not the answer,
                // and would be timed as a round trip of 0 ms.
                0 -> if (!suspended && probe.due(System.nanoTime()) && !client.requestPixel()) return ended()
            }
        }
        return DisconnectReason.UserInitiated
    }

    private fun ended() = if (closed) DisconnectReason.UserInitiated else DisconnectReason.forEnd(VncClient.endState())

    private fun send(client: VncClient, input: RemoteInput): Boolean = when (input) {
        is RemoteInput.Key -> client.sendKey(input.keysym, input.down)
        is RemoteInput.Pointer -> client.sendPointer(input.x, input.y, input.buttons)
        is RemoteInput.Clipboard -> client.sendClipboard(ClipboardText.encode(input.text))
    }

    private var frameVersion = 0L
    private var cursorSerial = 0L

    /** The Bitmap the native code draws into; only copies of it are published. */
    private var working: Bitmap? = null

    private val callbacks = object : VncClient.Callbacks {
        override fun resize(width: Int, height: Int): Bitmap {
            val bitmap = createBitmap(width, height)
            bitmap.eraseColor(android.graphics.Color.BLACK)
            working = bitmap
            _frame.value = Frame.copyOf(bitmap, ++frameVersion)
            return bitmap
        }

        override fun frame() {
            val current = working ?: return
            if (probe?.pending != true) screenUpdates++
            _frame.value = Frame.copyOf(current, ++frameVersion)
        }

        override fun cursor(argb: IntArray, width: Int, height: Int, hotspotX: Int, hotspotY: Int) {
            _cursor.value = CursorShape(++cursorSerial, width, height, hotspotX, hotspotY, argb)
        }

        override fun clipboard(bytes: ByteArray) {
            // Never logged: the clipboard may hold a password.
            listener.onClipboard(ClipboardText.decode(bytes))
        }
    }

    private companion object {
        const val TAG = "VncConnection"
        const val CONNECT_TIMEOUT_MS = 20_000
        /** How long the loop waits for server data before it looks at the input queue again. */
        const val WAIT_MS = 8
        /** RFB 3.889: Apple's Screen Sharing server. */
        const val APPLE_VERSION = 3889
    }
}

/** RFB pointer button bits. */
object PointerButtons {
    const val LEFT = 1
    const val MIDDLE = 2
    const val RIGHT = 4
    const val WHEEL_UP = 8
    const val WHEEL_DOWN = 16
    const val WHEEL_LEFT = 32
    const val WHEEL_RIGHT = 64
}
