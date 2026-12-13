package com.itsmatin.marionette.android.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.ZoomMode
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppPreferencesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun nothingStoredGivesTheDefaults() {
        assertEquals(AppPreferences(), PreferencesRepository.read(mutablePreferencesOf()))
    }

    @Test
    fun unknownAndOutOfRangeValuesFallBack() {
        val stored = mutablePreferencesOf(
            PreferencesRepository.INPUT_MODE to "deckKeyboard",
            PreferencesRepository.POINTER_SPEED to 9f,
            PreferencesRepository.CLIPBOARD_MODE to "sometimes",
        )
        val read = PreferencesRepository.read(stored)
        assertEquals(InputMode.TOUCH, read.inputMode)
        assertEquals(2f, read.pointerSpeed)
        assertEquals(ClipboardMode.WHEN_YOU_PASTE, read.clipboardMode)
        assertEquals(1f, PreferencesRepository.read(mutablePreferencesOf(PreferencesRepository.POINTER_SPEED to Float.NaN)).pointerSpeed)
    }

    @Test
    fun choicesAreStoredUnderTheIosKeyNames() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "settings.preferences_pb") }
        val repository = PreferencesRepository(store)
        repository.setInputMode(InputMode.TRACKPAD)
        repository.setNaturalScrolling(false)
        repository.setPointerSpeed(0.1f)
        repository.setClipboardMode(ClipboardMode.AUTOMATIC)

        repository.setZoomMode(ZoomMode.ACTUAL_SIZE)
        repository.setFullScreen(false)
        repository.setControlsEdge(ControlsEdge.LEFT)
        repository.setControlsCollapsed(true)
        repository.setGestureHintsSeen()

        assertEquals(
            AppPreferences(
                InputMode.TRACKPAD, false, 0.5f, ClipboardMode.AUTOMATIC, ZoomMode.ACTUAL_SIZE,
                fullScreen = false, controlsEdge = ControlsEdge.LEFT, controlsCollapsed = true, gestureHintsSeen = true,
            ),
            repository.current(),
        )
        val raw = store.data.first()
        assertEquals("automatic", raw[PreferencesRepository.CLIPBOARD_MODE])
        assertEquals("trackpad", raw[PreferencesRepository.INPUT_MODE])
        assertEquals("actualSize", raw[PreferencesRepository.ZOOM_MODE])
        assertEquals(false, raw[PreferencesRepository.FULL_SCREEN])
        assertEquals("left", raw[PreferencesRepository.CONTROLS_EDGE])
        assertEquals(true, raw[PreferencesRepository.CONTROLS_COLLAPSED])
        assertEquals(true, raw[PreferencesRepository.GESTURE_HINTS_SEEN])

        // A free zoom is not a choice to keep: the next session fits.
        repository.setZoomMode(ZoomMode.FREE)
        assertEquals(ZoomMode.FIT, repository.current().zoomMode)
    }
}
