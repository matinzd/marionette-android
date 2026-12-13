// Ported from Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/ClipboardBridge.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.vnc

import com.itsmatin.marionette.android.data.ClipboardMode

/**
 * The clipboard rules of one computer's sessions, kept across reconnects.
 *
 * What the remote computer copies arrives here by itself. What this device copies goes over when
 * the person pastes it ("When You Paste"), and in [ClipboardMode.AUTOMATIC] also as soon as it is
 * copied, but only on an encrypted session: on one that is not (plain VNC), Automatic acts as When
 * You Paste, as in the iOS app, so a copied password never crosses the network unasked. With
 * sharing off (for the computer, or app-wide) nothing crosses either way.
 *
 * Echoes are dropped: a server that announces the text just sent as its own change does not get
 * it written back here, and a repeat of what the server delivered last is not written again (it
 * could replace something copied here since).
 */
class ClipboardBridge(enabled: Boolean, private val mode: ClipboardMode = ClipboardMode.WHEN_YOU_PASTE) {
    private val enabled = enabled && mode != ClipboardMode.OFF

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

    /** Whether what this device copies is sent without a paste. */
    fun sendsAutomatically(isEncrypted: Boolean): Boolean = enabled && mode == ClipboardMode.AUTOMATIC && isEncrypted

    /**
     * This device's clipboard changed to [text]: what to send at once, or `null`. Clips marked
     * sensitive (passwords from a password manager) are never sent this way.
     */
    fun localChanged(text: String, isSensitive: Boolean, isEncrypted: Boolean): String? {
        if (!sendsAutomatically(isEncrypted) || isSensitive) return null
        // What this bridge wrote itself, or sent last, is no news.
        if (text == lastRemote || text == lastSent) return null
        return toRemote(text)
    }
}
