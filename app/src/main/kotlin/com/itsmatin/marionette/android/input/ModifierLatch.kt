// Ported from Marionette for iOS (Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ModifierLatch.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.RemoteInput

/**
 * The on-screen modifier keys of the key bar, which stay down without a finger on them.
 *
 * Each tap advances a modifier: off → one-shot (applies to the next key stroke or click) → locked
 * (stays until tapped again) → off. Each change returns the key events that make the server agree,
 * so a latched ⌘ also modifies clicks. fn never reaches the server. Immutable: every change returns
 * a new latch with the events to send.
 */
data class ModifierLatch(private val states: Map<Modifier, State> = emptyMap()) {
    enum class State { OFF, ONE_SHOT, LOCKED }

    data class Change(val latch: ModifierLatch, val events: List<RemoteInput.Key>)

    fun state(of: Modifier): State = states[of] ?: State.OFF

    val active: Set<Modifier> get() = states.keys

    fun tap(modifier: Modifier, style: ModifierStyle): Change = set(
        modifier,
        when (state(modifier)) {
            State.OFF -> State.ONE_SHOT
            State.ONE_SHOT -> State.LOCKED
            State.LOCKED -> State.OFF
        },
        style,
    )

    /** After a key stroke or a click: releases one-shot modifiers, keeps locked ones. */
    fun consumeOneShots(style: ModifierStyle): Change = release(style) { it == State.ONE_SHOT }

    fun releaseAll(style: ModifierStyle): Change = release(style) { true }

    private fun set(modifier: Modifier, state: State, style: ModifierStyle): Change {
        val wasDown = modifier in states
        val next = ModifierLatch(if (state == State.OFF) states - modifier else states + (modifier to state))
        val keysym = modifier.keysym(style)
        val isDown = state != State.OFF
        val events = if (wasDown != isDown && keysym != null) listOf(RemoteInput.Key(keysym, isDown)) else emptyList()
        return Change(next, events)
    }

    private fun release(style: ModifierStyle, which: (State) -> Boolean): Change {
        var latch = this
        val events = mutableListOf<RemoteInput.Key>()
        // Reverse of the press order, like letting go of a chord.
        for (modifier in Modifier.entries.reversed()) {
            if (latch.state(modifier) != State.OFF && which(latch.state(modifier))) {
                val change = latch.set(modifier, State.OFF, style)
                latch = change.latch
                events += change.events
            }
        }
        return Change(latch, events)
    }
}
