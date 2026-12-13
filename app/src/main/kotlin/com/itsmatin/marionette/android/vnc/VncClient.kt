// SPDX-License-Identifier: GPL-3.0-or-later
package com.itsmatin.marionette.android.vnc

import android.graphics.Bitmap
import androidx.annotation.Keep

/**
 * One LibVNCClient `rfbClient`, owned through JNI (`app/src/main/cpp/vnc_jni.c`).
 *
 * Every method must be called on the same thread, the session thread of [VncConnection]: the
 * native callbacks ([onResize], [onFrame], [onClipboard], [onCursor]) run on it, inside [connect] and
 * [process]. Failure details are kept per thread by the native code, so read them on that thread.
 */
internal class VncClient(private val callbacks: Callbacks) {
    interface Callbacks {
        /** The desktop is now [width] × [height]: return the Bitmap the frames go into. */
        fun resize(width: Int, height: Int): Bitmap

        /** A framebuffer update is complete and is in the Bitmap. */
        fun frame()

        /** The server's clipboard, as sent (see [ClipboardText.decode]). */
        fun clipboard(bytes: ByteArray)

        /** A new pointer shape: [argb] is [width] × [height] Android colours, clear where there is no pointer. */
        fun cursor(argb: IntArray, width: Int, height: Int, hotspotX: Int, hotspotY: Int)
    }

    private var handle = 0L

    val isConnected: Boolean get() = handle != 0L

    /**
     * Runs the RFB handshake over [fd], a connected socket that this call takes over. [password]
     * is wiped once it has been handed to the native code. Returns false on failure; see [lastFailure].
     */
    fun connect(fd: Int, password: ByteArray?): Boolean {
        check(handle == 0L) { "already connected" }
        try {
            handle = nativeConnect(fd, password)
        } finally {
            password?.fill(0)
        }
        return handle != 0L
    }

    /** Waits up to [timeoutMs] for server data: 1 when there is some, 0 on timeout, -1 on error. */
    fun waitForData(timeoutMs: Int): Int = nativeWait(handle, timeoutMs)

    /** Handles one server message. False when the connection is over. */
    fun process(): Boolean = nativeProcess(handle)

    fun sendKey(keysym: Int, down: Boolean): Boolean = nativeSendKey(handle, keysym, down)

    fun sendPointer(x: Int, y: Int, buttons: Int): Boolean = nativeSendPointer(handle, x, y, buttons)

    fun sendClipboard(latin1: ByteArray): Boolean = nativeSendClipboard(handle, latin1)

    /** A non-incremental update request for one pixel, which the server must answer. */
    fun requestPixel(): Boolean = nativeRequestPixel(handle)

    val desktopName: String get() = ClipboardText.decode(nativeDesktopName(handle))

    /** Closes the socket and frees the native client. Safe to call twice. */
    fun destroy() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    @Keep
    private fun onResize(width: Int, height: Int): Bitmap = callbacks.resize(width, height)

    @Keep
    private fun onFrame() = callbacks.frame()

    @Keep
    private fun onClipboard(bytes: ByteArray) = callbacks.clipboard(bytes)

    @Keep
    private fun onCursor(argb: IntArray, width: Int, height: Int, hotspotX: Int, hotspotY: Int) =
        callbacks.cursor(argb, width, height, hotspotX, hotspotY)

    private external fun nativeConnect(fd: Int, password: ByteArray?): Long

    companion object {
        init {
            System.loadLibrary("marionette_vnc")
        }

        /** The LibVNCServer release the native library was built from, for example `0.9.15`. */
        val libraryVersion: String
            get() = nativeVersion()

        /** Why this thread's last failed [connect] failed, as [HandshakeFailure.Kind]. */
        fun lastFailure(): HandshakeFailure = HandshakeFailure(
            kind = HandshakeFailure.Kind.entries.getOrElse(nativeLastFailure()) { HandshakeFailure.Kind.OTHER },
            reason = ClipboardText.decode(nativeLastReason()),
        )

        /** The version the server announced on this thread, as `major * 1000 + minor`, or 0. */
        fun serverVersion(): Int = nativeServerVersion()

        /** How this thread's session ended, once [process] or [waitForData] said it is over. */
        fun endState(): SessionEnd = SessionEnd(serverClosed = nativeServerClosed(), error = ClipboardText.decode(nativeLastError()))

        @JvmStatic private external fun nativeVersion(): String
        @JvmStatic private external fun nativeLastFailure(): Int
        @JvmStatic private external fun nativeLastReason(): ByteArray
        @JvmStatic private external fun nativeServerVersion(): Int
        @JvmStatic private external fun nativeServerClosed(): Boolean
        @JvmStatic private external fun nativeLastError(): ByteArray
        @JvmStatic private external fun nativeDesktopName(handle: Long): ByteArray
        @JvmStatic private external fun nativeWait(handle: Long, timeoutMs: Int): Int
        @JvmStatic private external fun nativeProcess(handle: Long): Boolean
        @JvmStatic private external fun nativeSendKey(handle: Long, keysym: Int, down: Boolean): Boolean
        @JvmStatic private external fun nativeSendPointer(handle: Long, x: Int, y: Int, buttons: Int): Boolean
        @JvmStatic private external fun nativeSendClipboard(handle: Long, latin1: ByteArray): Boolean
        @JvmStatic private external fun nativeRequestPixel(handle: Long): Boolean
        @JvmStatic private external fun nativeDestroy(handle: Long)
    }
}

/** What the native code learnt about a failed handshake. */
data class HandshakeFailure(val kind: Kind, val reason: String) {
    /** Same order as the FAILURE_* codes in vnc_jni.c. */
    enum class Kind { OTHER, REFUSED, REJECTED, TOO_MANY_ATTEMPTS, UNSUPPORTED_AUTHENTICATION, PASSWORD_NEEDED }
}

/** How an established session ended, as the native code saw it. */
data class SessionEnd(val serverClosed: Boolean, val error: String)
