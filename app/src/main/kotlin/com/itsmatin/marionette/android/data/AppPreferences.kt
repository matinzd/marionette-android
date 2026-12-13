// Keys and ranges follow Marionette for iOS (Packages/MarionetteKit/Sources/MarionetteKit/SessionUIState.swift,
// SessionPreferences), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.ZoomMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** How the clipboards of this device and the remote computer are kept in step. App-wide. */
enum class ClipboardMode(val raw: String) {
    /** The default: remote copies arrive by themselves; this device's clipboard goes over on Paste. */
    WHEN_YOU_PASTE("explicit"),

    /** As [WHEN_YOU_PASTE], and what this device copies is sent at once, on encrypted sessions only. */
    AUTOMATIC("automatic"),

    /** Nothing crosses in either direction. */
    OFF("off"),
    ;

    companion object {
        fun of(raw: String?): ClipboardMode = entries.firstOrNull { it.raw == raw } ?: WHEN_YOU_PASTE
    }
}

/** The settings screen's choices, read when a session opens. */
data class AppPreferences(
    /** How a session starts: the finger is the pointer, or the screen is a trackpad. */
    val inputMode: InputMode = InputMode.TOUCH,
    val naturalScrolling: Boolean = true,
    /** Trackpad pointer speed, in [POINTER_SPEED_RANGE]. */
    val pointerSpeed: Float = 1f,
    val clipboardMode: ClipboardMode = ClipboardMode.WHEN_YOU_PASTE,
    /** How a session sizes the remote screen; a free zoom is not kept. */
    val zoomMode: ZoomMode = ZoomMode.FIT,
    /**
     * A connected session hides the system bars (a swipe from an edge shows them for a moment).
     * On by default here, unlike iOS: on a phone held sideways the bars take a tenth of the height.
     */
    val fullScreen: Boolean = true,
    /** Where the control strip sits. */
    val controlsEdge: ControlsEdge = ControlsEdge.AUTO,
    /** The control strip is folded to a handle. */
    val controlsCollapsed: Boolean = false,
    /** The session's gesture hints were shown and put away. */
    val gestureHintsSeen: Boolean = false,
) {
    companion object {
        val POINTER_SPEED_RANGE = 0.5f..2f
        const val POINTER_SPEED_STEP = 0.25f
    }
}

/** What a session screen changes in [AppPreferences] while it is open. Tests pass [None]. */
interface SessionChoices {
    suspend fun setZoomMode(mode: ZoomMode)

    suspend fun setFullScreen(on: Boolean)

    suspend fun setControlsEdge(edge: ControlsEdge)

    suspend fun setControlsCollapsed(collapsed: Boolean)

    suspend fun setGestureHintsSeen()

    object None : SessionChoices {
        override suspend fun setZoomMode(mode: ZoomMode) = Unit

        override suspend fun setFullScreen(on: Boolean) = Unit

        override suspend fun setControlsEdge(edge: ControlsEdge) = Unit

        override suspend fun setControlsCollapsed(collapsed: Boolean) = Unit

        override suspend fun setGestureHintsSeen() = Unit
    }
}

/** [AppPreferences] in a Preferences DataStore, under the iOS app's key names (docs/SPEC.md 4.1). */
class PreferencesRepository(private val dataStore: DataStore<Preferences>) : SessionChoices {
    val preferences: Flow<AppPreferences> = dataStore.data.map(::read)

    suspend fun current(): AppPreferences = preferences.first()

    suspend fun setInputMode(mode: InputMode) = dataStore.edit { it[INPUT_MODE] = mode.name.lowercase() }

    suspend fun setNaturalScrolling(on: Boolean) = dataStore.edit { it[NATURAL_SCROLLING] = on }

    suspend fun setPointerSpeed(speed: Float) = dataStore.edit { it[POINTER_SPEED] = clampSpeed(speed) }

    suspend fun setClipboardMode(mode: ClipboardMode) = dataStore.edit { it[CLIPBOARD_MODE] = mode.raw }

    override suspend fun setZoomMode(mode: ZoomMode) {
        dataStore.edit { if (mode == ZoomMode.FREE) it.remove(ZOOM_MODE) else it[ZOOM_MODE] = mode.raw }
    }

    override suspend fun setFullScreen(on: Boolean) {
        dataStore.edit { it[FULL_SCREEN] = on }
    }

    override suspend fun setControlsEdge(edge: ControlsEdge) {
        dataStore.edit { it[CONTROLS_EDGE] = edge.raw }
    }

    override suspend fun setControlsCollapsed(collapsed: Boolean) {
        dataStore.edit { it[CONTROLS_COLLAPSED] = collapsed }
    }

    override suspend fun setGestureHintsSeen() {
        dataStore.edit { it[GESTURE_HINTS_SEEN] = true }
    }

    companion object {
        val INPUT_MODE = stringPreferencesKey("session.inputMode")
        val NATURAL_SCROLLING = booleanPreferencesKey("input.naturalScrolling")
        val POINTER_SPEED = floatPreferencesKey("input.pointerSpeed")
        val CLIPBOARD_MODE = stringPreferencesKey("clipboard.mode")
        val ZOOM_MODE = stringPreferencesKey("session.zoomMode")
        val FULL_SCREEN = booleanPreferencesKey("session.fullScreen")
        val CONTROLS_COLLAPSED = booleanPreferencesKey("session.controlsCollapsed")

        /** Android only: iOS puts the strip at the bottom, or in the side strip of an iPhone Duo. */
        val CONTROLS_EDGE = stringPreferencesKey("session.controlsEdge")

        /** Android only. */
        val GESTURE_HINTS_SEEN = booleanPreferencesKey("hints.gestures")

        /** Missing or unknown values fall back to the defaults; a speed out of range is clamped. */
        fun read(stored: Preferences): AppPreferences {
            val defaults = AppPreferences()
            return AppPreferences(
                inputMode = InputMode.entries.firstOrNull { it.name.equals(stored[INPUT_MODE], ignoreCase = true) } ?: defaults.inputMode,
                naturalScrolling = stored[NATURAL_SCROLLING] ?: defaults.naturalScrolling,
                pointerSpeed = stored[POINTER_SPEED]?.takeIf { it.isFinite() }?.let(::clampSpeed) ?: defaults.pointerSpeed,
                clipboardMode = ClipboardMode.of(stored[CLIPBOARD_MODE]),
                zoomMode = ZoomMode.of(stored[ZOOM_MODE]),
                fullScreen = stored[FULL_SCREEN] ?: defaults.fullScreen,
                controlsEdge = ControlsEdge.of(stored[CONTROLS_EDGE]),
                controlsCollapsed = stored[CONTROLS_COLLAPSED] ?: defaults.controlsCollapsed,
                gestureHintsSeen = stored[GESTURE_HINTS_SEEN] ?: defaults.gestureHintsSeen,
            )
        }

        private fun clampSpeed(speed: Float) = speed.coerceIn(AppPreferences.POINTER_SPEED_RANGE)
    }
}
