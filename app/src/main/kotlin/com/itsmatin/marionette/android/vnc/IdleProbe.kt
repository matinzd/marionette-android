// SPDX-License-Identifier: GPL-3.0-or-later
package com.itsmatin.marionette.android.vnc

/**
 * Keeps a plain VNC link measurable when the screen is still. A server sends nothing while
 * nothing changes, so silence alone says nothing. After [IDLE_NANOS] without a message the probe
 * asks for one pixel, which the server must answer: then a longer silence means the link is weak,
 * and the time to the next message is a round trip.
 *
 * Only for a still screen: while updates flow they show the link is alive, and a probe answer
 * could not be told from them. Times are on the `System.nanoTime()` clock. Used on the session
 * thread; [heardAt] and [roundTripMillis] are read from any thread.
 */
class IdleProbe(now: Long) {
    /** When the server last sent a message. */
    @Volatile var heardAt: Long = now
        private set

    /** The time from the oldest unanswered probe to the next message, the last time one was measured. */
    @Volatile var roundTripMillis: Int? = null
        private set

    private var sentAt: Long? = null
    private var pendingSince: Long? = null

    /** Whether to send a probe now. An unanswered probe is sent again, but times from the first. */
    fun due(now: Long): Boolean {
        if (now - heardAt < IDLE_NANOS) return false
        sentAt?.let { if (now - it < INTERVAL_NANOS) return false }
        sentAt = now
        if (pendingSince == null) pendingSince = now
        return true
    }

    /** A probe is waiting for its answer: the next update is most likely that answer. */
    val pending: Boolean get() = pendingSince != null

    /** A server message arrived. */
    fun heard(now: Long) {
        heardAt = now
        pendingSince?.let { roundTripMillis = ((now - it) / 1_000_000).toInt() }
        pendingSince = null
    }

    companion object {
        const val IDLE_NANOS = 1_000_000_000L
        const val INTERVAL_NANOS = 2_000_000_000L
    }
}
