package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Offset
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** docs/UX.md item 14: the magnifier over a long press in touch mode. */
@RunWith(RobolectricTestRunner::class)
class LoupeTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private val radius = 100f
    private val gap = 50f

    private fun centre(x: Float, y: Float, width: Float = 1000f, height: Float = 2000f) =
        Loupe.centre(Offset(x, y), radius, gap, width, height)

    @Test
    fun theLoupeSitsAboveTheFinger() {
        assertEquals(Offset(500f, 850f), centre(500f, 1000f))
    }

    @Test
    fun nearTheTopItGoesBelowTheFinger() {
        // Above would be at y = 50, half out of the box.
        assertEquals(Offset(500f, 350f), centre(500f, 200f))
        // Exactly enough room above: it stays above.
        assertEquals(Offset(500f, 100f), centre(500f, 250f))
    }

    @Test
    fun atASideItMovesInToStayWhole() {
        assertEquals(Offset(100f, 850f), centre(10f, 1000f))
        assertEquals(Offset(900f, 850f), centre(995f, 1000f))
    }

    @Test
    fun inABoxTooShortForEitherSideItIsClampedInside() {
        // A landscape keyboard leaves 300 px: no room above or below a finger at 150, so it goes
        // as high as it can.
        assertEquals(Offset(500f, 100f), centre(500f, 150f, height = 300f))
        // Narrower than the loupe: the middle.
        assertEquals(Offset(75f, 850f), centre(10f, 1000f, width = 150f))
    }

    @Test
    fun aFingerDraggedOutOfTheBoxKeepsTheLoupeInside() {
        // Down onto the key bar, below a 400 px box: not behind the keyboard.
        assertEquals(Offset(500f, 300f), centre(500f, 600f, height = 400f))
        // Above the top of the box: not cut off at the top.
        assertEquals(Offset(500f, 100f), centre(500f, -200f, height = 400f))
    }

    @Test
    fun theLoupeMagnifiesTwiceAndNeverBelowOnePixelEach() {
        assertEquals(1f, Loupe.scale(0.3f))
        assertEquals(2f, Loupe.scale(1f))
        assertEquals(1.2f, Loupe.scale(0.6f), 0.0001f)
    }

    private fun gestures(viewModel: SessionViewModel) =
        TouchGestures(viewModel, 20f, minFling = 50f, maxFling = 8000f, doubleTapSlop = 100f, onLongPress = {})

    @Test
    fun aLongPressShowsItAndTheDragMovesItUntilTheFingerLifts() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(300f, 300f), true), 0)
        assertNull("not before the long press", viewModel.display.value.loupe)
        gesture.longPress()
        assertEquals(ViewPoint(300f, 300f), viewModel.display.value.loupe)
        gesture.event(listOf(Touch(0, Offset(400f, 320f), true)), 600)
        assertEquals(ViewPoint(400f, 320f), viewModel.display.value.loupe)
        gesture.event(listOf(Touch(0, Offset(400f, 320f), false)), 700)
        assertNull("gone when the finger lifts", viewModel.display.value.loupe)
        viewModel.disconnect()
    }

    @Test
    fun aCancelledLongPressPutsItAway() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        gestures(viewModel).apply {
            down(Touch(0, Offset(300f, 300f), true), 0)
            longPress()
            cancel()
        }
        assertNull(viewModel.display.value.loupe)
        viewModel.disconnect()
    }

    @Test
    fun theTrackpadGetsNone() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        viewModel.setInputMode(InputMode.TRACKPAD)
        gestures(viewModel).apply { down(Touch(0, Offset(300f, 300f), true), 0); longPress() }
        assertNull(viewModel.display.value.loupe)
        viewModel.disconnect()
    }

    @Test
    fun aViewOnlySessionGetsNone() = runTest {
        val viewOnly = connectedSession(repository, folder.root, RecordingRemote(), viewOnly = true)
        gestures(viewOnly).apply { down(Touch(0, Offset(300f, 300f), true), 0); longPress() }
        assertNull("view only", viewOnly.display.value.loupe)
        viewOnly.disconnect()
    }

    @Test
    fun switchingToTheTrackpadMidPressPutsItAway() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        gestures(viewModel).apply { down(Touch(0, Offset(300f, 300f), true), 0); longPress() }
        viewModel.setInputMode(InputMode.TRACKPAD)
        assertNull(viewModel.display.value.loupe)
        viewModel.disconnect()
    }
}
