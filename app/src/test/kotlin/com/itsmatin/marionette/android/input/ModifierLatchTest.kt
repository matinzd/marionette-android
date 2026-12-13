package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModifierLatchTest {
    private val style = ModifierStyle.STANDARD

    @Test
    fun tapsCycleOffOneShotLockedOff() {
        val first = ModifierLatch().tap(Modifier.COMMAND, style)
        assertEquals(ModifierLatch.State.ONE_SHOT, first.latch.state(Modifier.COMMAND))
        assertEquals(listOf(RemoteInput.Key(Keysym.SUPER_LEFT, true)), first.events)

        val second = first.latch.tap(Modifier.COMMAND, style)
        assertEquals(ModifierLatch.State.LOCKED, second.latch.state(Modifier.COMMAND))
        assertTrue("already down, nothing to send", second.events.isEmpty())

        val third = second.latch.tap(Modifier.COMMAND, style)
        assertEquals(ModifierLatch.State.OFF, third.latch.state(Modifier.COMMAND))
        assertEquals(listOf(RemoteInput.Key(Keysym.SUPER_LEFT, false)), third.events)
    }

    @Test
    fun consumingReleasesOneShotsOnlyInReverseOrder() {
        var latch = ModifierLatch()
        latch = latch.tap(Modifier.CONTROL, style).latch
        latch = latch.tap(Modifier.SHIFT, style).latch
        latch = latch.tap(Modifier.COMMAND, style).latch.tap(Modifier.COMMAND, style).latch // locked

        val change = latch.consumeOneShots(style)
        assertEquals(listOf(RemoteInput.Key(Keysym.SHIFT_LEFT, false), RemoteInput.Key(Keysym.CONTROL_LEFT, false)), change.events)
        assertEquals(setOf(Modifier.COMMAND), change.latch.active)

        val released = change.latch.releaseAll(style)
        assertEquals(listOf(RemoteInput.Key(Keysym.SUPER_LEFT, false)), released.events)
        assertTrue(released.latch.active.isEmpty())
    }

    @Test
    fun fnLatchesButIsNeverSent() {
        val change = ModifierLatch().tap(Modifier.FUNCTION, style)
        assertEquals(setOf(Modifier.FUNCTION), change.latch.active)
        assertTrue(change.events.isEmpty())
        assertTrue(change.latch.releaseAll(style).events.isEmpty())
    }
}
