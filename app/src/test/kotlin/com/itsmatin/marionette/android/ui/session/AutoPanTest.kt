package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Offset
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import com.itsmatin.marionette.android.vnc.PointerButtons
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** docs/UX.md item 15: a held drag near an edge of a zoomed picture brings in what is beyond it. */
@RunWith(RobolectricTestRunner::class)
class AutoPanTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private fun gestures(viewModel: SessionViewModel) = TouchGestures(
        viewModel, 20f, minFling = 50f, maxFling = 8000f, doubleTapSlop = 100f, onLongPress = {},
        autoPanEdge = 44f, autoPanSpeed = 900f,
    )

    @Test
    fun aHeldDragAtTheEdgePansAndTheButtonFollows() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        // Twice actual size, showing the top-left quarter.
        viewModel.zoom(2f, ViewPoint(0f, 0f), ViewPoint(0f, 0f))
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        gesture.longPress()
        assertFalse("no drag yet", gesture.autoPans)
        gesture.event(listOf(Touch(0, Offset(1270f, 400f), true)), 600)
        assertTrue(gesture.autoPans)
        val before = viewModel.display.value.viewport!!.offset.x
        val target = remote.pointer.last().x

        assertTrue(gesture.tick(0.05f))
        // 44 - 10 of 44 px into the band: about 695 px/s, for 50 ms.
        assertEquals(before - 900f * (34f / 44f) * 0.05f, viewModel.display.value.viewport!!.offset.x, 0.5f)
        // The finger did not move, but what is under it did: the held button goes there.
        assertTrue("moved right from $target", remote.pointer.last().x > target)
        assertEquals(PointerButtons.LEFT, remote.pointer.last().buttons)

        // A late frame moves no more than 100 ms' worth.
        val offset = viewModel.display.value.viewport!!.offset.x
        gesture.tick(5f)
        assertEquals(offset - 900f * (34f / 44f) * 0.1f, viewModel.display.value.viewport!!.offset.x, 0.5f)

        // At the picture's edge it stops.
        repeat(200) { gesture.tick(0.1f) }
        assertFalse(gesture.tick(0.1f))
        assertFalse(gesture.autoPans)
        gesture.event(listOf(Touch(0, Offset(1270f, 400f), false)), 9000)
        assertEquals(0, remote.pointer.last().buttons)
        viewModel.disconnect()
    }

    @Test
    fun liftingTheDraggingFingerEndsTheDragWhileAnotherFingerRests() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.zoom(2f, ViewPoint(0f, 0f), ViewPoint(0f, 0f))
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        gesture.longPress()
        gesture.event(listOf(Touch(0, Offset(1270f, 400f), true)), 600)
        assertTrue(gesture.autoPans)
        // A thumb brushes the screen, then the dragging finger lifts to drop.
        gesture.event(listOf(Touch(0, Offset(1270f, 400f), true), Touch(1, Offset(100f, 700f), true)), 700)
        assertFalse(gesture.event(listOf(Touch(0, Offset(1270f, 400f), false), Touch(1, Offset(100f, 700f), true)), 800))
        assertFalse(gesture.autoPans)
        assertFalse(gesture.tick(0.05f))
        assertNull(viewModel.display.value.loupe)
        assertEquals(0, remote.pointer.last().buttons)
        // The thumb moving and lifting sends nothing more.
        val sent = remote.pointer.size
        gesture.event(listOf(Touch(1, Offset(300f, 600f), true)), 900)
        assertTrue(gesture.event(listOf(Touch(1, Offset(300f, 600f), false)), 1000))
        assertEquals(sent, remote.pointer.size)
        viewModel.disconnect()
    }

    @Test
    fun liftingTheLongPressFingerRightClicksOnceWhileAnotherFingerRests() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        gesture.longPress()
        val before = remote.pointer.size
        gesture.event(listOf(Touch(0, Offset(600f, 400f), true), Touch(1, Offset(100f, 700f), true)), 700)
        gesture.event(listOf(Touch(0, Offset(600f, 400f), false), Touch(1, Offset(100f, 700f), true)), 800)
        assertNull(viewModel.display.value.loupe)
        val clicked = remote.pointer.drop(before)
        assertTrue("a right click: $clicked", clicked.any { it.buttons == PointerButtons.RIGHT })
        assertEquals(0, remote.pointer.last().buttons)
        val sent = remote.pointer.size
        assertTrue(gesture.event(listOf(Touch(1, Offset(100f, 700f), false)), 1000))
        assertEquals(sent, remote.pointer.size)
        viewModel.disconnect()
    }

    @Test
    fun aPanWithoutTheButtonDoesNotAutoPan() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        viewModel.zoom(2f, ViewPoint(0f, 0f), ViewPoint(0f, 0f))
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        // No long press: a one-finger move pans the picture with the finger, as before.
        gesture.event(listOf(Touch(0, Offset(1270f, 400f), true)), 100)
        assertFalse(gesture.autoPans)
        assertFalse(gesture.tick(0.05f))
        viewModel.disconnect()
    }

    @Test
    fun aFittedPictureDoesNotAutoPan() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        gesture.longPress()
        gesture.event(listOf(Touch(0, Offset(1279f, 400f), true)), 600)
        assertFalse(gesture.autoPans)
        viewModel.disconnect()
    }
}
