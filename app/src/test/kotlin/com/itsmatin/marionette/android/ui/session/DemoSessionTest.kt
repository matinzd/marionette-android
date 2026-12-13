package com.itsmatin.marionette.android.ui.session

import android.content.ClipboardManager
import androidx.test.core.app.ApplicationProvider
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ControlsEdge
import com.itsmatin.marionette.android.data.SessionChoices
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.data.testSecrets
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.RemotePoint
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.input.Viewport
import com.itsmatin.marionette.android.input.ZoomMode
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DemoSessionTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    @Test
    fun theDemoConnectsWithoutANetworkAndLeavesNoTrace() = runTest {
        val demo = repository.add("Demo", ComputerConfig(host = "demo"))
        var thumbnails = 0
        val viewModel = SessionViewModel(
            repository,
            testSecrets(folder.root),
            ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ClipboardManager::class.java),
            demo.id,
            loadPreferences = { AppPreferences(inputMode = InputMode.TRACKPAD) },
            localNetworkAllowed = { false },
            saveThumbnail = { thumbnails++ },
        )
        val state = viewModel.uiState.first { it.status == SessionStatus.Connected }
        assertEquals(InputMode.TRACKPAD, state.inputMode)
        assertTrue(state.isEncrypted)
        assertNotNull(viewModel.frame.first { it != null })

        viewModel.disconnect()
        assertEquals(0, thumbnails)
        assertNull("the demo is never marked as connected", repository.get(demo.id)?.lastConnected)
    }

    @Test
    fun zoomingMovesTheDisplayAndKeepsAChosenMode() = runTest {
        val demo = repository.add("Demo", ComputerConfig(host = "demo"))
        val saved = mutableListOf<Any>()
        val viewModel = SessionViewModel(
            repository,
            testSecrets(folder.root),
            ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ClipboardManager::class.java),
            demo.id,
            loadPreferences = { AppPreferences(zoomMode = ZoomMode.FILL, controlsEdge = ControlsEdge.TOP) },
            choices = object : SessionChoices {
                override suspend fun setZoomMode(mode: ZoomMode) { saved += mode }
                override suspend fun setFullScreen(on: Boolean) { saved += on }
                override suspend fun setControlsEdge(edge: ControlsEdge) { saved += edge }
                override suspend fun setControlsCollapsed(collapsed: Boolean) { saved += "collapsed $collapsed" }
                override suspend fun setGestureHintsSeen() { saved += "hints seen" }
            },
        )
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        viewModel.frame.first { it != null }
        viewModel.layout(1000f, 2000f)
        val state = viewModel.uiState.first { it.remoteWidth > 0 }
        assertEquals(ZoomMode.FILL, state.zoomMode)
        assertEquals(ControlsEdge.TOP, state.controlsEdge)
        // Filled in a tall view: the picture covers the height.
        assertEquals(2000f, viewModel.display.value.viewport!!.contentHeight, 0.5f)

        viewModel.zoom(1.5f, ViewPoint(500f, 1000f), ViewPoint(0f, 0f))
        assertEquals(ZoomMode.FREE, viewModel.uiState.value.zoomMode)
        viewModel.zoomEnded()
        viewModel.nextZoomMode()
        assertEquals(ZoomMode.FIT, viewModel.uiState.value.zoomMode)
        assertEquals(1000f, viewModel.display.value.viewport!!.contentWidth, 0.5f)

        viewModel.setControlsCollapsed(true)
        viewModel.setControlsEdge(ControlsEdge.LEFT)
        viewModel.setFullScreen(false)
        viewModel.uiState.first { !it.fullScreen }
        assertTrue("a first session shows the gesture hints", viewModel.uiState.value.gestureHintsDue)
        viewModel.dismissGestureHints()
        assertFalse(viewModel.uiState.value.gestureHintsDue)
        assertEquals(listOf(ZoomMode.FIT, "collapsed true", ControlsEdge.LEFT, false, "hints seen"), saved)
        viewModel.disconnect()
    }

    @Test
    fun aTwoFingerDoubleTapZoomsAndOneTapRightClicksAfterAWait() = runTest {
        val demo = repository.add("Demo", ComputerConfig(host = "demo"))
        val viewModel = SessionViewModel(
            repository,
            testSecrets(folder.root),
            ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ClipboardManager::class.java),
            demo.id,
        )
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        viewModel.frame.first { it != null }
        viewModel.layout(1280f, 800f)
        val at = ViewPoint(320f, 200f)

        // A double tap: no click reaches the computer, and the view zooms in on the fingers.
        val before = viewModel.frame.value
        viewModel.twoFingerTap(at, doubleTapSlop = 100f)
        viewModel.twoFingerTap(at, doubleTapSlop = 100f)
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertSame(before, viewModel.frame.value)
        val zoomed = viewModel.display.value.viewport!!
        assertEquals(Viewport.TAP_ZOOM, zoomed.zoom)
        assertEquals(RemotePoint(320, 200), zoomed.toRemote(at))
        // A second double tap goes back to fit.
        viewModel.twoFingerTap(at, doubleTapSlop = 100f)
        viewModel.twoFingerTap(at, doubleTapSlop = 100f)
        assertEquals(1f, viewModel.display.value.viewport!!.zoom)

        // One tap: the right click goes after the wait, not before.
        viewModel.twoFingerTap(at, doubleTapSlop = 100f)
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS - 1)
        assertSame(before, viewModel.frame.value)
        advanceTimeBy(2)
        assertNotSame(before, viewModel.frame.value)
        viewModel.disconnect()
    }

    @Test
    fun aFlingMovesOnlyAZoomedPictureInTouchModeAndStopsAtTheEdge() = runTest {
        val demo = repository.add("Demo", ComputerConfig(host = "demo"))
        val viewModel = SessionViewModel(
            repository,
            testSecrets(folder.root),
            ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ClipboardManager::class.java),
            demo.id,
        )
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        viewModel.frame.first { it != null }
        viewModel.layout(1280f, 800f)
        assertFalse("a fitted picture has nowhere to go", viewModel.canPan())

        viewModel.zoom(2f, ViewPoint(640f, 400f), ViewPoint(0f, 0f))
        assertTrue(viewModel.pan(ViewPoint(-100f, 0f)))
        assertEquals(-740f, viewModel.display.value.viewport!!.offset.x, 0.5f)
        // At the right edge the fling has nothing left to move.
        assertTrue(viewModel.pan(ViewPoint(-10_000f, 0f)))
        assertFalse(viewModel.pan(ViewPoint(-10f, 0f)))

        viewModel.setInputMode(InputMode.TRACKPAD)
        assertFalse(viewModel.pan(ViewPoint(100f, 0f)))
        viewModel.disconnect()
    }
}
