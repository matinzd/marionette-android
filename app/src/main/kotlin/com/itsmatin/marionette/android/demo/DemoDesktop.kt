// Behaviour follows Marionette for iOS (Packages/RemoteDesktopCore/Sources/RemoteDesktopSimulated/),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.demo

import com.itsmatin.marionette.android.input.Keysym
import com.itsmatin.marionette.android.vnc.PointerButtons
import com.itsmatin.marionette.android.vnc.RemoteInput

/**
 * What the demo computer's screen shows: the input it received, in words. Pure data, so that the
 * demo's behaviour is tested without drawing; [DemoConnection] turns it into pixels. Like the iOS
 * app's simulated desktop, it echoes what arrives rather than imitating a real desktop.
 */
data class DemoDesktop(
    val width: Int = 1280,
    val height: Int = 800,
    val typed: String = "",
    val lastKey: String = "—",
    val pointerX: Int = 640,
    val pointerY: Int = 400,
    val buttons: Int = 0,
    val scroll: String = "—",
    val clipboard: String = "—",
    /** Where the last clicks landed, newest last. */
    val clicks: List<Pair<Int, Int>> = emptyList(),
    /** Modifier keys held down, by keysym. */
    val held: Set<Int> = emptySet(),
) {
    fun apply(input: RemoteInput): DemoDesktop = when (input) {
        is RemoteInput.Key -> key(input.keysym, input.down)
        is RemoteInput.Pointer -> pointer(input.x.coerceIn(0, width - 1), input.y.coerceIn(0, height - 1), input.buttons)
        is RemoteInput.Clipboard -> copy(clipboard = input.text.take(MAX_TEXT).ifEmpty { "—" })
    }

    val modifiers: String
        get() = MODIFIER_NAMES.filterKeys { it in held }.values.joinToString(" ").ifEmpty { "—" }

    val buttonNames: String
        get() = listOfNotNull(
            "Left".takeIf { buttons and PointerButtons.LEFT != 0 },
            "Middle".takeIf { buttons and PointerButtons.MIDDLE != 0 },
            "Right".takeIf { buttons and PointerButtons.RIGHT != 0 },
        ).joinToString(" ").ifEmpty { "—" }

    private fun key(keysym: Int, down: Boolean): DemoDesktop {
        if (keysym in MODIFIER_NAMES) return copy(held = if (down) held + keysym else held - keysym)
        if (!down) return this
        val name = NAMED_KEYS[keysym]
        val character = character(keysym)
        val typed = when {
            keysym == Keysym.BACKSPACE -> typed.dropLast(1)
            keysym == Keysym.RETURN || keysym == Keysym.KEYPAD_ENTER -> typed + "\n"
            // A shortcut is not typing.
            character != null && held.none { it in COMMAND_LIKE } -> typed + character
            else -> typed
        }.takeLast(MAX_TEXT)
        val label = (if (modifiers == "—") "" else "$modifiers ") + (name ?: character ?: "0x%x".format(keysym))
        return copy(typed = typed, lastKey = label)
    }

    private fun pointer(x: Int, y: Int, newButtons: Int): DemoDesktop {
        val pressed = newButtons and buttons.inv()
        val wheel = when {
            pressed and PointerButtons.WHEEL_UP != 0 -> "Up"
            pressed and PointerButtons.WHEEL_DOWN != 0 -> "Down"
            pressed and PointerButtons.WHEEL_LEFT != 0 -> "Left"
            pressed and PointerButtons.WHEEL_RIGHT != 0 -> "Right"
            else -> null
        }
        val clicked = pressed and (PointerButtons.LEFT or PointerButtons.RIGHT or PointerButtons.MIDDLE) != 0
        return copy(
            pointerX = x,
            pointerY = y,
            buttons = newButtons and WHEEL_MASK.inv(),
            scroll = wheel ?: scroll,
            clicks = if (clicked) (clicks + (x to y)).takeLast(MAX_CLICKS) else clicks,
        )
    }

    companion object {
        private const val MAX_TEXT = 200
        private const val MAX_CLICKS = 8
        private const val WHEEL_MASK = PointerButtons.WHEEL_UP or PointerButtons.WHEEL_DOWN or
            PointerButtons.WHEEL_LEFT or PointerButtons.WHEEL_RIGHT

        private val MODIFIER_NAMES = linkedMapOf(
            Keysym.CONTROL_LEFT to "⌃",
            Keysym.ALT_LEFT to "⌥",
            Keysym.META_LEFT to "⌥",
            Keysym.SHIFT_LEFT to "⇧",
            Keysym.SUPER_LEFT to "⌘",
        )
        private val COMMAND_LIKE = setOf(Keysym.CONTROL_LEFT, Keysym.SUPER_LEFT)

        private val NAMED_KEYS = mapOf(
            Keysym.BACKSPACE to "Delete",
            Keysym.TAB to "Tab",
            Keysym.RETURN to "Return",
            Keysym.KEYPAD_ENTER to "Enter",
            Keysym.ESCAPE to "Esc",
            Keysym.DELETE to "Forward Delete",
            Keysym.LEFT to "←",
            Keysym.UP to "↑",
            Keysym.RIGHT to "→",
            Keysym.DOWN to "↓",
            Keysym.HOME to "Home",
            Keysym.END to "End",
            Keysym.PAGE_UP to "Page Up",
            Keysym.PAGE_DOWN to "Page Down",
        )

        /** The text a keysym types: Latin-1 directly, the rest as Unicode keysyms. */
        private fun character(keysym: Int): String? = when (keysym) {
            in 0x20..0x7e, in 0xa0..0xff -> keysym.toChar().toString()
            in 0x0100_0100..0x0100_ffff -> (keysym and 0xffff).toChar().toString()
            else -> null
        }
    }
}
