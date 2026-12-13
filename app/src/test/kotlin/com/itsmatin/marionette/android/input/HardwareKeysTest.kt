package com.itsmatin.marionette.android.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding #24: a hardware keyboard types and sends chords without the on-screen keyboard. */
class HardwareKeysTest {
    private fun key(code: Int, char: Int = 0, ctrl: Boolean = false, alt: Boolean = false, meta: Boolean = false, shift: Boolean = false) =
        HardwareKeys.translate(code, char, ctrl = ctrl, alt = alt, meta = meta, shift = shift)

    @Test
    fun plainCharactersAreTyped() {
        assertEquals(HardwareKeys.Action.Text("a"), key(KeyEvent.KEYCODE_A, 'a'.code))
        assertEquals(HardwareKeys.Action.Text("A"), key(KeyEvent.KEYCODE_A, 'A'.code, shift = true))
        assertEquals(HardwareKeys.Action.Text("?"), key(KeyEvent.KEYCODE_SLASH, '?'.code, shift = true))
    }

    @Test
    fun chordsAndNamedKeysAreStrokes() {
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.of('c'), setOf(Modifier.COMMAND)), key(KeyEvent.KEYCODE_C, 0, meta = true))
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.of('c'), setOf(Modifier.CONTROL)), key(KeyEvent.KEYCODE_C, 0, ctrl = true))
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.TAB, setOf(Modifier.COMMAND)), key(KeyEvent.KEYCODE_TAB, '\t'.code, meta = true))
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.F[4], emptySet()), key(KeyEvent.KEYCODE_F5))
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.RETURN, emptySet()), key(KeyEvent.KEYCODE_ENTER, '\n'.code))
        assertEquals(HardwareKeys.Action.Stroke(KeyCode.LEFT, setOf(Modifier.SHIFT)), key(KeyEvent.KEYCODE_DPAD_LEFT, shift = true))
    }

    @Test
    fun keysTheSystemNeedsAreLeftAlone() {
        assertNull(key(KeyEvent.KEYCODE_BACK))
        assertNull(key(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull("a modifier alone goes with the key it modifies", key(KeyEvent.KEYCODE_SHIFT_LEFT, shift = true))
    }
}
