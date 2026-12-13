package com.itsmatin.marionette.android.ui.session

/** What the More menu and the strip show about the link. Only what was measured; nothing is guessed. */
data class LinkStats(
    /** Screen updates in the last second; `null` before two samples. */
    val updatesPerSecond: Int? = null,
    /** The last measured round trip; `null` until one is measured, or when the protocol has none. */
    val roundTripMillis: Int? = null,
    val measuresRoundTrip: Boolean = false,
    /** Whole seconds since the computer last sent anything, once that is too long; `null` while all is well. */
    val silentSeconds: Int? = null,
) {
    val weak: Boolean get() = silentSeconds != null
}

/**
 * Turns samples of a session, taken about once a second while the screen shows, into [LinkStats].
 * Times are on the `System.nanoTime()` clock.
 */
class LinkMeter {
    private var startedAt = 0L
    private var lastCount: Long? = null
    private var lastAt = 0L

    /** Sampling starts again (a new session, or the app back in front): old counts and silences do not count. */
    fun start(now: Long) {
        startedAt = now
        lastCount = null
    }

    fun sample(now: Long, screenUpdates: Long, heardAt: Long?, roundTripMillis: Int?, measuresRoundTrip: Boolean): LinkStats {
        val previous = lastCount
        // The count only grows within a session; a smaller one is a new session's.
        val updates = if (previous != null && screenUpdates >= previous && now > lastAt) {
            Math.round((screenUpdates - previous) * 1e9 / (now - lastAt)).toInt()
        } else {
            null
        }
        lastCount = screenUpdates
        lastAt = now
        // A silence while sampling was stopped (the app in the background) is not the link's.
        val silence = heardAt?.let { now - maxOf(it, startedAt) }
        return LinkStats(
            updatesPerSecond = updates,
            roundTripMillis = roundTripMillis,
            measuresRoundTrip = measuresRoundTrip,
            silentSeconds = silence?.takeIf { it >= WEAK_AFTER_NANOS }?.let { (it / 1_000_000_000).toInt() },
        )
    }

    companion object {
        /**
         * A Mac's status comes every 2.1 s (4.2 s at most seen), and a plain VNC server answers a
         * probe sent after 1 s of quiet: this long a silence is not a healthy link.
         */
        const val WEAK_AFTER_NANOS = 6_000_000_000L
    }
}
