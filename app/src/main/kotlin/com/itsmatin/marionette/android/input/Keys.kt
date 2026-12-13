// Ported from Marionette for iOS (Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/KeyTranslator.swift
// and Packages/RemoteDesktopCore/Sources/RemoteDesktopCore/X11Keysym.swift), Copyright © 2026 Turing Software, LLC,
// licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.RemoteInput
import java.text.Normalizer

/** Which keysyms Option and Command go out as. */
enum class ModifierStyle {
    /** Option is Alt and Command is Super, as X11 servers expect. */
    STANDARD,

    /**
     * A Mac's own VNC server: Meta lands on Option, and it reads a Unicode keysym as one UTF-16
     * unit, so characters beyond U+FFFF go as their two surrogates.
     */
    MAC,
}

/** The modifier keys of a Mac keyboard. fn exists only on this side: it picks the fn layer. */
enum class Modifier(val symbol: String) {
    CONTROL("⌃"),
    OPTION("⌥"),
    SHIFT("⇧"),
    COMMAND("⌘"),
    FUNCTION("fn"),
    ;

    /** The left-hand key's keysym, or `null` for fn, which is never sent. */
    fun keysym(style: ModifierStyle): Int? = when (this) {
        CONTROL -> Keysym.CONTROL_LEFT
        OPTION -> if (style == ModifierStyle.MAC) Keysym.META_LEFT else Keysym.ALT_LEFT
        SHIFT -> Keysym.SHIFT_LEFT
        COMMAND -> Keysym.SUPER_LEFT
        FUNCTION -> null
    }

    companion object {
        /** The order a person presses them in, and Mac menus print them in. */
        val pressOrder = listOf(CONTROL, OPTION, SHIFT, COMMAND)
    }
}

object Keysym {
    const val BACKSPACE = 0xff08
    const val TAB = 0xff09
    const val RETURN = 0xff0d
    const val ESCAPE = 0xff1b
    const val DELETE = 0xffff
    const val HOME = 0xff50
    const val LEFT = 0xff51
    const val UP = 0xff52
    const val RIGHT = 0xff53
    const val DOWN = 0xff54
    const val PAGE_UP = 0xff55
    const val PAGE_DOWN = 0xff56
    const val END = 0xff57
    const val KEYPAD_ENTER = 0xff8d
    const val F1 = 0xffbe
    const val SHIFT_LEFT = 0xffe1
    const val CONTROL_LEFT = 0xffe3
    const val META_LEFT = 0xffe7
    const val ALT_LEFT = 0xffe9
    const val SUPER_LEFT = 0xffeb

    /**
     * The keysyms that type one code point: Latin-1 maps to itself, everything else to its
     * Unicode keysym. Empty for control characters with no key.
     */
    fun forCodePoint(codePoint: Int, style: ModifierStyle = ModifierStyle.STANDARD): List<Int> = when (codePoint) {
        0x0a, 0x0d -> listOf(RETURN)
        0x09 -> listOf(TAB)
        0x08 -> listOf(BACKSPACE)
        0x1b -> listOf(ESCAPE)
        0x7f -> listOf(DELETE)
        in 0x20..0x7e, in 0xa0..0xff -> listOf(codePoint)
        in 0x100..0xffff -> listOf(0x0100_0000 or codePoint)
        in 0x10000..0x10ffff ->
            if (style == ModifierStyle.MAC) {
                String(Character.toChars(codePoint)).map { 0x0100_0000 or it.code }
            } else {
                listOf(0x0100_0000 or codePoint)
            }
        else -> emptyList()
    }
}

/**
 * A key on a US Mac keyboard. Character keys know what they type with and without Shift; the
 * others know their keysym.
 */
class KeyCode private constructor(val label: String, private val keysym: Int, val plain: Char?, val shifted: Char?) {
    /** The keysym with Shift [shift] held: servers derive Shift from it ("A", not "a"). */
    fun keysym(shift: Boolean): Int = plain?.let { (if (shift) shifted!! else it).code } ?: keysym

    override fun toString() = label

    companion object {
        val RETURN = named("↩", Keysym.RETURN)
        val ESCAPE = named("esc", Keysym.ESCAPE)
        val TAB = named("⇥", Keysym.TAB)
        val BACKSPACE = named("⌫", Keysym.BACKSPACE)
        val DELETE = named("⌦", Keysym.DELETE)
        val SPACE = named("Space", 0x20)
        val LEFT = named("←", Keysym.LEFT)
        val RIGHT = named("→", Keysym.RIGHT)
        val UP = named("↑", Keysym.UP)
        val DOWN = named("↓", Keysym.DOWN)
        val HOME = named("↖", Keysym.HOME)
        val END = named("↘", Keysym.END)
        val PAGE_UP = named("⇞", Keysym.PAGE_UP)
        val PAGE_DOWN = named("⇟", Keysym.PAGE_DOWN)
        val KEYPAD_ENTER = named("⌤", Keysym.KEYPAD_ENTER)
        val F = (1..12).map { named("F$it", Keysym.F1 + it - 1) }

        private const val ROWS = "aAbBcCdDeEfFgGhHiIjJkKlLmMnNoOpPqQrRsStTuUvVwWxXyYzZ" +
            "1!2@3#4$5%6^7&8*9(0)-_=+[{]}\\|;:'\"`~,<.>/?"

        private val characterKeys: Map<Char, KeyCode> = ROWS.chunked(2).associate { pair ->
            pair[0] to KeyCode(pair[0].uppercase(), 0, pair[0], pair[1])
        }

        private val keysByCharacter: Map<Char, Pair<KeyCode, Boolean>> = buildMap {
            put(' ', SPACE to false)
            for (key in characterKeys.values) {
                put(key.plain!!, key to false)
                put(key.shifted!!, key to true)
            }
        }

        private fun named(label: String, keysym: Int) = KeyCode(label, keysym, null, null)

        /** The key whose unshifted character is [plain], for example `of('q')`. */
        fun of(plain: Char): KeyCode = characterKeys.getValue(plain)

        /** The key that types [character] on a US keyboard, and whether Shift must be held. */
        fun forCharacter(character: Char): Pair<KeyCode, Boolean>? = keysByCharacter[character]

        /** The key fn turns [key] into, as on a compact Mac keyboard, or `null`. */
        fun functionLayer(key: KeyCode): KeyCode? = when {
            key === LEFT -> HOME
            key === RIGHT -> END
            key === UP -> PAGE_UP
            key === DOWN -> PAGE_DOWN
            key === BACKSPACE -> DELETE
            key === RETURN -> KEYPAD_ENTER
            key.plain != null && key.plain in '1'..'9' -> F[key.plain - '1']
            key.plain == '0' -> F[9]
            key.plain == '-' -> F[10]
            key.plain == '=' -> F[11]
            else -> null
        }
    }
}

/** Turns keys, text and modifiers into the key events a VNC server expects. Stateless. */
class KeyTranslator(private val style: ModifierStyle = ModifierStyle.STANDARD) {
    /** A key going down and up with [modifiers] held (they are already down on the server). */
    fun stroke(key: KeyCode, modifiers: Set<Modifier> = emptySet()): List<RemoteInput.Key> {
        val translated = if (Modifier.FUNCTION in modifiers) KeyCode.functionLayer(key) ?: key else key
        val keysym = translated.keysym(shift = Modifier.SHIFT in modifiers)
        return listOf(RemoteInput.Key(keysym, true), RemoteInput.Key(keysym, false))
    }

    /**
     * What to send when the system keyboard inserts [text] while [modifiers] are latched.
     *
     * Without modifiers (or with only Shift) text goes out as text; a newline is a Return stroke and
     * a tab a Tab stroke. With Control, Option, Command or fn latched the person means a shortcut,
     * so each character becomes a key stroke on the US layout; characters it cannot type go as text.
     */
    fun text(text: String, modifiers: Set<Modifier> = emptySet()): List<RemoteInput.Key> {
        val chord = modifiers.any { it != Modifier.SHIFT }
        val events = mutableListOf<RemoteInput.Key>()
        val normalized = Normalizer.normalize(text.replace("\r\n", "\n"), Normalizer.Form.NFC)
        normalized.codePoints().forEach { codePoint ->
            val character = if (codePoint <= 0xffff) codePoint.toChar() else null
            when {
                character == '\n' || character == '\r' -> events += stroke(KeyCode.RETURN, modifiers)
                character == '\t' -> events += stroke(KeyCode.TAB, modifiers)
                chord && character != null && KeyCode.forCharacter(character) != null -> {
                    val (key, needsShift) = KeyCode.forCharacter(character)!!
                    if (needsShift && Modifier.SHIFT !in modifiers) {
                        // The shortcut needs a shifted key Shift was not latched for ("?" on ⌘?).
                        events += RemoteInput.Key(Keysym.SHIFT_LEFT, true)
                        events += stroke(key, modifiers + Modifier.SHIFT)
                        events += RemoteInput.Key(Keysym.SHIFT_LEFT, false)
                    } else {
                        events += stroke(key, modifiers)
                    }
                }
                else -> for (keysym in Keysym.forCodePoint(codePoint, style)) {
                    events += RemoteInput.Key(keysym, true)
                    events += RemoteInput.Key(keysym, false)
                }
            }
        }
        return events
    }

    /** The system keyboard deleted backwards (fn makes it a forward delete). */
    fun deleteBackward(modifiers: Set<Modifier> = emptySet()) = stroke(KeyCode.BACKSPACE, modifiers)
}
