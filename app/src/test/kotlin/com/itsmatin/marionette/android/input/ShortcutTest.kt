package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutTest {
    private fun shortcut(id: String) = Shortcut.catalog.single { it.id == id }

    @Test
    fun chordPressesModifiersInOrderAndReleasesInReverse() {
        val lock = shortcut("system.lockScreen")
        assertEquals("⌃⌘Q", lock.symbols)
        assertEquals(
            listOf(RemoteInput.Key(Keysym.CONTROL_LEFT, true), RemoteInput.Key(Keysym.SUPER_LEFT, true), RemoteInput.Key('q'.code, true)),
            lock.pressEvents(ModifierStyle.MAC),
        )
        assertEquals(
            listOf(RemoteInput.Key('q'.code, false), RemoteInput.Key(Keysym.SUPER_LEFT, false), RemoteInput.Key(Keysym.CONTROL_LEFT, false)),
            lock.releaseEvents(ModifierStyle.MAC),
        )
    }

    @Test
    fun shiftedShortcutsSendTheShiftedCharacter() {
        val screenshot = shortcut("screenshots.screen")
        assertEquals(RemoteInput.Key('#'.code, true), screenshot.pressEvents(ModifierStyle.MAC).last())
        assertEquals(RemoteInput.Key('Z'.code, true), shortcut("editing.redo").pressEvents(ModifierStyle.MAC).last())
    }

    @Test
    fun forceQuitUsesOptionAsTheServerExpects() {
        val press = shortcut("system.forceQuit").pressEvents(ModifierStyle.STANDARD)
        assertEquals(RemoteInput.Key(Keysym.ALT_LEFT, true), press.first())
        assertEquals(RemoteInput.Key(Keysym.ESCAPE, true), press.last())
    }

    @Test
    fun idsAreUnique() {
        assertEquals(Shortcut.catalog.size, Shortcut.catalog.map { it.id }.toSet().size)
        assertTrue(Shortcut.Category.entries.all { category -> Shortcut.catalog.any { it.category == category } })
    }
}
