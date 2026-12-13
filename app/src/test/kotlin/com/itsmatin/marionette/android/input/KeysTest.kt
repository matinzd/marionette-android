package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Test

class KeysTest {
    private fun strokes(vararg keysyms: Int) = keysyms.flatMap { listOf(RemoteInput.Key(it, true), RemoteInput.Key(it, false)) }

    @Test
    fun plainTextGoesAsLatin1AndUnicodeKeysyms() {
        assertEquals(strokes('h'.code, 'I'.code, 0xe9, 0x0100_20ac), KeyTranslator().text("hIé€"))
    }

    @Test
    fun newlineAndTabAreKeyStrokes() {
        assertEquals(strokes('a'.code, Keysym.RETURN, Keysym.TAB), KeyTranslator().text("a\r\n\t"))
    }

    @Test
    fun decomposedAccentsAreComposedFirst() {
        assertEquals(strokes(0xe9), KeyTranslator().text("é"))
    }

    @Test
    fun charactersBeyondTheBmpAreSurrogatesOnlyForAMac() {
        assertEquals(strokes(0x0101_f44d), KeyTranslator(ModifierStyle.STANDARD).text("👍"))
        assertEquals(strokes(0x0100_d83d, 0x0100_dc4d), KeyTranslator(ModifierStyle.MAC).text("👍"))
    }

    @Test
    fun withCommandLatchedTextBecomesKeyStrokes() {
        // "?" needs Shift, which was not latched: Shift goes down around the stroke.
        val events = KeyTranslator().text("c?", setOf(Modifier.COMMAND))
        assertEquals(
            strokes('c'.code) + RemoteInput.Key(Keysym.SHIFT_LEFT, true) + strokes('?'.code) + RemoteInput.Key(Keysym.SHIFT_LEFT, false),
            events,
        )
    }

    @Test
    fun shiftChoosesTheShiftedCharacter() {
        assertEquals(strokes('Q'.code), KeyTranslator().stroke(KeyCode.of('q'), setOf(Modifier.SHIFT)))
        assertEquals(strokes('#'.code), KeyTranslator().stroke(KeyCode.of('3'), setOf(Modifier.SHIFT, Modifier.COMMAND)))
    }

    @Test
    fun fnLayerTurnsKeysIntoTheirCompactKeyboardMeaning() {
        val fn = setOf(Modifier.FUNCTION)
        val translator = KeyTranslator()
        assertEquals(strokes(Keysym.HOME), translator.stroke(KeyCode.LEFT, fn))
        assertEquals(strokes(Keysym.PAGE_DOWN), translator.stroke(KeyCode.DOWN, fn))
        assertEquals(strokes(Keysym.DELETE), translator.deleteBackward(fn))
        assertEquals(strokes(Keysym.F1), translator.text("1", fn))
        assertEquals(strokes(Keysym.F1 + 11), translator.stroke(KeyCode.of('='), fn))
        assertEquals(strokes(Keysym.BACKSPACE), translator.deleteBackward())
    }

    @Test
    fun optionIsAltOnX11AndMetaOnAMac() {
        assertEquals(Keysym.ALT_LEFT, Modifier.OPTION.keysym(ModifierStyle.STANDARD))
        assertEquals(Keysym.META_LEFT, Modifier.OPTION.keysym(ModifierStyle.MAC))
        assertEquals(Keysym.SUPER_LEFT, Modifier.COMMAND.keysym(ModifierStyle.MAC))
        assertEquals(null, Modifier.FUNCTION.keysym(ModifierStyle.MAC))
    }
}
