package com.itsmatin.marionette.android.demo

import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.input.Keysym
import com.itsmatin.marionette.android.vnc.PointerButtons
import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoDesktopTest {
    private fun DemoDesktop.keys(vararg keysyms: Int) =
        keysyms.fold(this) { desktop, keysym -> desktop.apply(RemoteInput.Key(keysym, true)).apply(RemoteInput.Key(keysym, false)) }

    @Test
    fun typingShowsTheTextAndTheLastKey() {
        val desktop = DemoDesktop().keys('h'.code, 'i'.code, Keysym.BACKSPACE, 'o'.code, 0xe9, 0x0100_0394)
        assertEquals("hoéΔ", desktop.typed)
        assertEquals("a\n", DemoDesktop().keys('a'.code, Keysym.RETURN).typed)
        assertEquals("Return", DemoDesktop().keys(Keysym.RETURN).lastKey)
    }

    @Test
    fun aShortcutIsNotTyping() {
        val desktop = DemoDesktop()
            .apply(RemoteInput.Key(Keysym.SUPER_LEFT, true))
            .keys('c'.code)
        assertEquals("", desktop.typed)
        assertEquals("⌘ c", desktop.lastKey)
        assertEquals("⌘", desktop.modifiers)
        assertEquals("—", desktop.apply(RemoteInput.Key(Keysym.SUPER_LEFT, false)).modifiers)
    }

    @Test
    fun clicksAndScrollsAreRecorded() {
        val desktop = DemoDesktop()
            .apply(RemoteInput.Pointer(100, 200, 0))
            .apply(RemoteInput.Pointer(100, 200, PointerButtons.LEFT))
        assertEquals("Left", desktop.buttonNames)
        assertEquals(listOf(100 to 200), desktop.clicks)
        val released = desktop.apply(RemoteInput.Pointer(100, 200, 0))
            .apply(RemoteInput.Pointer(5000, -3, PointerButtons.WHEEL_DOWN))
            .apply(RemoteInput.Pointer(5000, -3, 0))
        assertEquals("Down", released.scroll)
        assertEquals(1279 to 0, released.pointerX to released.pointerY)
        assertEquals("a wheel click is not a click", 1, released.clicks.size)
    }

    @Test
    fun pastedTextArrives() {
        assertEquals("hello", DemoDesktop().apply(RemoteInput.Clipboard("hello")).clipboard)
    }

    @Test
    fun theAddressDemoIsTheDemo() {
        assertTrue(Computer("1", "", 0, config = ComputerConfig(host = " Demo ")).isDemo)
        assertFalse(Computer("1", "", 0, config = ComputerConfig(host = "demo.local")).isDemo)
    }
}
