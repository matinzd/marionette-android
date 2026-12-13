package com.itsmatin.marionette.android.input

import android.view.KeyEvent

/**
 * A hardware keyboard's keys, as the session sends them. Characters typed without Control, Alt
 * or Meta go as text, so the keyboard's own layout decides them. Named keys, and any key with
 * Control, Alt (Option) or Meta (Command) held, go as a stroke on the US layout with those
 * modifiers. Keys this does not know (Back, volume) are left to the system.
 */
object HardwareKeys {
    sealed interface Action {
        data class Text(val text: String) : Action

        data class Stroke(val key: KeyCode, val modifiers: Set<Modifier>) : Action
    }

    /** [keyCode] is Android's `KeyEvent.KEYCODE_*`; [codePoint] the character it types, or 0. */
    fun translate(keyCode: Int, codePoint: Int, ctrl: Boolean, alt: Boolean, meta: Boolean, shift: Boolean): Action? {
        val modifiers = buildSet {
            if (ctrl) add(Modifier.CONTROL)
            if (alt) add(Modifier.OPTION)
            if (shift) add(Modifier.SHIFT)
            if (meta) add(Modifier.COMMAND)
        }
        named[keyCode]?.let { return Action.Stroke(it, modifiers) }
        val chord = ctrl || alt || meta
        if (!chord && codePoint > 0 && !Character.isISOControl(codePoint)) return Action.Text(String(Character.toChars(codePoint)))
        val plain = characters[keyCode] ?: return null
        return Action.Stroke(KeyCode.of(plain), modifiers)
    }

    private val named: Map<Int, KeyCode> = buildMap {
        put(KeyEvent.KEYCODE_ENTER, KeyCode.RETURN)
        put(KeyEvent.KEYCODE_NUMPAD_ENTER, KeyCode.KEYPAD_ENTER)
        put(KeyEvent.KEYCODE_ESCAPE, KeyCode.ESCAPE)
        put(KeyEvent.KEYCODE_TAB, KeyCode.TAB)
        put(KeyEvent.KEYCODE_SPACE, KeyCode.SPACE)
        put(KeyEvent.KEYCODE_DEL, KeyCode.BACKSPACE)
        put(KeyEvent.KEYCODE_FORWARD_DEL, KeyCode.DELETE)
        put(KeyEvent.KEYCODE_DPAD_LEFT, KeyCode.LEFT)
        put(KeyEvent.KEYCODE_DPAD_RIGHT, KeyCode.RIGHT)
        put(KeyEvent.KEYCODE_DPAD_UP, KeyCode.UP)
        put(KeyEvent.KEYCODE_DPAD_DOWN, KeyCode.DOWN)
        put(KeyEvent.KEYCODE_MOVE_HOME, KeyCode.HOME)
        put(KeyEvent.KEYCODE_MOVE_END, KeyCode.END)
        put(KeyEvent.KEYCODE_PAGE_UP, KeyCode.PAGE_UP)
        put(KeyEvent.KEYCODE_PAGE_DOWN, KeyCode.PAGE_DOWN)
        for (n in 0 until 12) put(KeyEvent.KEYCODE_F1 + n, KeyCode.F[n])
    }

    /** The unshifted character of each key on a US keyboard, for chords. */
    private val characters: Map<Int, Char> = buildMap {
        for (n in 0 until 26) put(KeyEvent.KEYCODE_A + n, 'a' + n)
        for (n in 0 until 10) put(KeyEvent.KEYCODE_0 + n, '0' + n)
        put(KeyEvent.KEYCODE_GRAVE, '`')
        put(KeyEvent.KEYCODE_MINUS, '-')
        put(KeyEvent.KEYCODE_EQUALS, '=')
        put(KeyEvent.KEYCODE_LEFT_BRACKET, '[')
        put(KeyEvent.KEYCODE_RIGHT_BRACKET, ']')
        put(KeyEvent.KEYCODE_BACKSLASH, '\\')
        put(KeyEvent.KEYCODE_SEMICOLON, ';')
        put(KeyEvent.KEYCODE_APOSTROPHE, '\'')
        put(KeyEvent.KEYCODE_COMMA, ',')
        put(KeyEvent.KEYCODE_PERIOD, '.')
        put(KeyEvent.KEYCODE_SLASH, '/')
    }
}
