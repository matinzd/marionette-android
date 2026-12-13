// Ported from Marionette for iOS (Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/ShortcutCatalog.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.input

import androidx.annotation.StringRes
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.vnc.RemoteInput

/** A named key combination sent with one tap. */
data class Shortcut(
    val id: String,
    @param:StringRes val title: Int,
    val category: Category,
    val modifiers: Set<Modifier>,
    val key: KeyCode,
) {
    enum class Category(@param:StringRes val title: Int) {
        SYSTEM(R.string.shortcuts_system),
        WINDOWS(R.string.shortcuts_windows),
        EDITING(R.string.shortcuts_editing),
        SCREENSHOTS(R.string.shortcuts_screenshots),
    }

    /** As Mac menus print it, for example "⌃⌘Q". */
    val symbols: String get() = Modifier.pressOrder.filter { it in modifiers }.joinToString("") { it.symbol } + key.label

    /** Modifier keys down in order, then the key down. */
    fun pressEvents(style: ModifierStyle): List<RemoteInput.Key> {
        val held = Modifier.pressOrder.filter { it in modifiers }
        return held.mapNotNull { it.keysym(style) }.map { RemoteInput.Key(it, true) } +
            KeyTranslator(style).stroke(key, modifiers).first()
    }

    /** The key up, then the modifier keys up in reverse order. */
    fun releaseEvents(style: ModifierStyle): List<RemoteInput.Key> {
        val held = Modifier.pressOrder.filter { it in modifiers }
        return listOf(KeyTranslator(style).stroke(key, modifiers).last()) +
            held.reversed().mapNotNull { it.keysym(style) }.map { RemoteInput.Key(it, false) }
    }

    companion object {
        /**
         * How long to hold the chord between [pressEvents] and [releaseEvents]. Sent in one burst,
         * a chord is over before some apps look, and they take the key alone.
         */
        const val HOLD_MILLIS = 75L

        private val CMD = setOf(Modifier.COMMAND)
        private val CTRL = setOf(Modifier.CONTROL)
        private val OPT_CMD = setOf(Modifier.OPTION, Modifier.COMMAND)
        private val CTRL_CMD = setOf(Modifier.CONTROL, Modifier.COMMAND)
        private val SHIFT_CMD = setOf(Modifier.SHIFT, Modifier.COMMAND)

        /** macOS shortcuts that are awkward or impossible to type on a touch keyboard. */
        val catalog: List<Shortcut> = listOf(
            Shortcut("system.spotlight", R.string.shortcut_spotlight, Category.SYSTEM, CMD, KeyCode.SPACE),
            Shortcut("system.appSwitcher", R.string.shortcut_app_switcher, Category.SYSTEM, CMD, KeyCode.TAB),
            Shortcut("system.missionControl", R.string.shortcut_mission_control, Category.SYSTEM, CTRL, KeyCode.UP),
            Shortcut("system.appWindows", R.string.shortcut_app_windows, Category.SYSTEM, CTRL, KeyCode.DOWN),
            Shortcut("system.spaceLeft", R.string.shortcut_space_left, Category.SYSTEM, CTRL, KeyCode.LEFT),
            Shortcut("system.spaceRight", R.string.shortcut_space_right, Category.SYSTEM, CTRL, KeyCode.RIGHT),
            Shortcut("system.forceQuit", R.string.shortcut_force_quit, Category.SYSTEM, OPT_CMD, KeyCode.ESCAPE),
            Shortcut("system.lockScreen", R.string.shortcut_lock_screen, Category.SYSTEM, CTRL_CMD, KeyCode.of('q')),
            Shortcut("system.logOut", R.string.shortcut_log_out, Category.SYSTEM, SHIFT_CMD, KeyCode.of('q')),
            Shortcut("system.toggleDock", R.string.shortcut_dock_hiding, Category.SYSTEM, OPT_CMD, KeyCode.of('d')),
            Shortcut("system.characterViewer", R.string.shortcut_emoji, Category.SYSTEM, CTRL_CMD, KeyCode.SPACE),
            Shortcut("windows.close", R.string.shortcut_close_window, Category.WINDOWS, CMD, KeyCode.of('w')),
            Shortcut("windows.minimise", R.string.shortcut_minimise, Category.WINDOWS, CMD, KeyCode.of('m')),
            Shortcut("windows.hide", R.string.shortcut_hide_app, Category.WINDOWS, CMD, KeyCode.of('h')),
            Shortcut("windows.quit", R.string.shortcut_quit_app, Category.WINDOWS, CMD, KeyCode.of('q')),
            Shortcut("windows.new", R.string.shortcut_new_window, Category.WINDOWS, CMD, KeyCode.of('n')),
            Shortcut("windows.newTab", R.string.shortcut_new_tab, Category.WINDOWS, CMD, KeyCode.of('t')),
            Shortcut("windows.cycle", R.string.shortcut_next_window, Category.WINDOWS, CMD, KeyCode.of('`')),
            Shortcut("windows.fullScreen", R.string.shortcut_full_screen, Category.WINDOWS, CTRL_CMD, KeyCode.of('f')),
            Shortcut("windows.settings", R.string.shortcut_settings, Category.WINDOWS, CMD, KeyCode.of(',')),
            Shortcut("editing.copy", R.string.shortcut_copy, Category.EDITING, CMD, KeyCode.of('c')),
            Shortcut("editing.cut", R.string.shortcut_cut, Category.EDITING, CMD, KeyCode.of('x')),
            Shortcut("editing.paste", R.string.shortcut_paste, Category.EDITING, CMD, KeyCode.of('v')),
            Shortcut("editing.undo", R.string.shortcut_undo, Category.EDITING, CMD, KeyCode.of('z')),
            Shortcut("editing.redo", R.string.shortcut_redo, Category.EDITING, SHIFT_CMD, KeyCode.of('z')),
            Shortcut("editing.selectAll", R.string.shortcut_select_all, Category.EDITING, CMD, KeyCode.of('a')),
            Shortcut("editing.find", R.string.shortcut_find, Category.EDITING, CMD, KeyCode.of('f')),
            Shortcut("editing.save", R.string.shortcut_save, Category.EDITING, CMD, KeyCode.of('s')),
            Shortcut("screenshots.screen", R.string.shortcut_screenshot_screen, Category.SCREENSHOTS, SHIFT_CMD, KeyCode.of('3')),
            Shortcut("screenshots.selection", R.string.shortcut_screenshot_selection, Category.SCREENSHOTS, SHIFT_CMD, KeyCode.of('4')),
            Shortcut("screenshots.toolbar", R.string.shortcut_screenshot_options, Category.SCREENSHOTS, SHIFT_CMD, KeyCode.of('5')),
        )
    }
}
