package com.itsmatin.marionette.android.vnc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/UX.md item 16: a still VNC screen is asked for one pixel, which gives liveness and a round trip. */
class IdleProbeTest {
    private val s = 1_000_000_000L
    private val ms = 1_000_000L

    @Test
    fun aBusyLinkIsNotProbed() {
        val probe = IdleProbe(0)
        for (t in 0L..10L) {
            probe.heard(t * 500 * ms)
            assertFalse(probe.due(t * 500 * ms + 10 * ms))
        }
        assertNull(probe.roundTripMillis)
    }

    @Test
    fun afterASecondOfQuietTheAnswerToTheProbeGivesTheRoundTrip() {
        val probe = IdleProbe(0)
        assertFalse(probe.due(999 * ms))
        assertTrue(probe.due(s))
        // Not again while the answer is on its way.
        assertFalse(probe.due(s + 10 * ms))
        assertTrue(probe.pending)
        probe.heard(s + 42 * ms)
        assertFalse(probe.pending)
        assertEquals(42, probe.roundTripMillis)
        assertEquals(s + 42 * ms, probe.heardAt)
    }

    @Test
    fun anUnansweredProbeIsSentAgainButTimedFromTheFirst() {
        val probe = IdleProbe(0)
        assertTrue(probe.due(s))
        assertFalse(probe.due(2 * s))
        assertTrue(probe.due(3 * s))
        probe.heard(3 * s + 500 * ms)
        assertEquals(2500, probe.roundTripMillis)
    }

    @Test
    fun aStillScreenIsProbedEveryTwoSecondsAndKeepsItsLastRoundTrip() {
        val probe = IdleProbe(0)
        assertTrue(probe.due(s))
        probe.heard(s + 20 * ms)
        // A second of quiet after the answer, but two seconds since the last probe are needed.
        assertFalse(probe.due(2 * s + 20 * ms))
        assertTrue(probe.due(3 * s))
        assertEquals(20, probe.roundTripMillis)
        probe.heard(3 * s + 30 * ms)
        assertEquals(30, probe.roundTripMillis)
    }

    @Test
    fun aMessageWithNoProbeOutKeepsTheLastRoundTrip() {
        val probe = IdleProbe(0)
        assertTrue(probe.due(s))
        probe.heard(s + 20 * ms)
        probe.heard(s + 900 * ms)
        assertEquals(20, probe.roundTripMillis)
    }
}
