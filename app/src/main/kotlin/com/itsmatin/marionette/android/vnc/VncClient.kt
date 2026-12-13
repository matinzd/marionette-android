// SPDX-License-Identifier: GPL-3.0-or-later
package com.itsmatin.marionette.android.vnc

/**
 * A LibVNCClient `rfbClient`, owned through JNI (`app/src/main/cpp/vnc_jni.c`).
 *
 * Phase 1 only creates and frees the native client. Connecting, framebuffer updates and input
 * come in the session phase. Call [close] when done; the native memory is not freed otherwise.
 */
class VncClient : AutoCloseable {
    private var handle: Long = nativeCreate()

    init {
        check(handle != 0L) { "LibVNCClient could not allocate a client" }
    }

    val isOpen: Boolean
        @Synchronized get() = handle != 0L

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    companion object {
        init {
            System.loadLibrary("marionette_vnc")
        }

        /** The LibVNCServer release the native library was built from, for example `0.9.15`. */
        val libraryVersion: String
            get() = nativeVersion()

        @JvmStatic
        private external fun nativeVersion(): String

        @JvmStatic
        private external fun nativeCreate(): Long

        @JvmStatic
        private external fun nativeDestroy(handle: Long)
    }
}
