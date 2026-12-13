// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/ClipboardBridge.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.vnc

/**
 * The clipboard rules of one computer's sessions, kept across reconnects.
 *
 * What the remote computer copies arrives here by itself. What this device copies goes over only
 * when the person pastes it ("When You Paste"): a plain VNC session is not encrypted, so the iOS
 * app's "Automatic" mode acts the same way on it. With sharing off nothing crosses either way.
 *
 * Echoes are dropped: a server that announces the text just sent as its own change does not get
 * it written back here, and a repeat of what the server delivered last is not written again (it
 * could replace something copied here since).
 */
class ClipboardBridge(private val enabled: Boolean) {
    private var lastSent: String? = null
    private var lastRemote: String? = null

    /** The server's clipboard changed: the text to put on this device's clipboard, or `null`. */
    fun fromRemote(text: String): String? {
        if (!enabled || text.isEmpty()) return null
        val isRepeat = text == lastRemote
        lastRemote = text
        return if (isRepeat || text == lastSent) null else text
    }

    /** The person pasted [text]: what to send to the server, or `null` when sharing is off. */
    fun toRemote(text: String): String? {
        if (!enabled || text.isEmpty()) return null
        lastSent = text
        // Whatever the server delivers next is news there, even what it held before.
        lastRemote = null
        return text
    }
}
