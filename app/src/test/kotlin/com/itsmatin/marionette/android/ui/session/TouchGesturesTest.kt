package com.itsmatin.marionette.android.ui.session

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.input.RemotePoint
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.input.ZoomMode
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import com.itsmatin.marionette.android.vnc.PointerButtons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.hypot

/** Frames every 16 ms of the test's virtual time. */
private class TestFrameClock : MonotonicFrameClock {
    private var now = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        delay(16)
        now += 16_000_000L
        return onFrame(now)
    }
}

/** The gestures, from pointer events to what the remote computer gets. */
@RunWith(RobolectricTestRunner::class)
class TouchGesturesTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private val slop = 20f

    private fun gestures(viewModel: SessionViewModel, onLongPress: () -> Unit = {}) =
        TouchGestures(viewModel, slop, minFling = 50f, maxFling = 8000f, doubleTapSlop = 100f, onLongPress = onLongPress)

    /** Finding #1: the first frame of a fling has not moved yet, and must not count as the edge. */
    @Test
    fun aFlingMovesAZoomedPicture() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        viewModel.zoom(2f, ViewPoint(640f, 400f), ViewPoint(0f, 0f))
        val before = viewModel.display.value.viewport!!.offset.x
        withContext(TestFrameClock()) { fling(viewModel, Offset(-2000f, 0f)) }
        assertTrue("moved left from $before", viewModel.display.value.viewport!!.offset.x < before - 100f)
        viewModel.disconnect()
    }

    /** Finding #1: a flick is no faster than the system's maximum fling speed. */
    @Test
    fun aFlingIsNoFasterThanTheMaximum() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        viewModel.zoom(2f, ViewPoint(640f, 400f), ViewPoint(0f, 0f))
        val gesture = gestures(viewModel)
        gesture.down(Touch(0, Offset(600f, 400f), true), 0)
        // 600 px in 8 ms: 75,000 px/s.
        gesture.event(listOf(Touch(0, Offset(500f, 400f), true)), 4)
        gesture.event(listOf(Touch(0, Offset(0f, 400f), true)), 8)
        gesture.event(listOf(Touch(0, Offset(0f, 400f), false)), 8)
        assertNotNull(gesture.fling)
        val speed = gesture.fling!!
        assertTrue("speed ${speed.x}", hypot(speed.x, speed.y) <= 8000f * 1.01f)
        viewModel.disconnect()
    }

    /** Finding #2: the system took the touch (an edge swipe, a rotation): nothing is clicked. */
    @Test
    fun aCancelledGestureClicksNothing() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        val at = Offset(300f, 300f)

        gestures(viewModel).apply { down(Touch(0, at, true), 0); cancel() }
        gestures(viewModel).apply { down(Touch(0, at, true), 0); longPress(); cancel() }
        gestures(viewModel).apply {
            down(Touch(0, at, true), 0)
            event(listOf(Touch(0, at, true), Touch(1, at + Offset(100f, 0f), true)), 10)
            cancel()
        }
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertTrue("no button went down: ${remote.pointer}", remote.pointer.all { it.buttons == 0 })
        viewModel.disconnect()
    }

    /** Finding #2: a drag the system cancelled lets go of the button, without a right click. */
    @Test
    fun aCancelledDragLetsGoOfTheButton() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        gestures(viewModel).apply {
            down(Touch(0, Offset(300f, 300f), true), 0)
            longPress()
            event(listOf(Touch(0, Offset(400f, 300f), true)), 600)
            assertEquals(PointerButtons.LEFT, remote.pointer.last().buttons)
            cancel()
        }
        assertEquals(0, remote.pointer.last().buttons)
        assertTrue(remote.pointer.none { it.buttons == PointerButtons.RIGHT })
        viewModel.disconnect()
    }

    private fun RecordingRemote.rightClicks() = pointer.filter { it.buttons == PointerButtons.RIGHT }

    /** Finding #3: a pinch right after a two-finger tap does not move its right click. */
    @Test
    fun aRightClickStaysWhereTheFingersWereWhenTheViewMoves() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.twoFingerTap(ViewPoint(200f, 200f), doubleTapSlop = 100f)
        viewModel.zoom(2f, ViewPoint(640f, 400f), ViewPoint(0f, 0f))
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertEquals(listOf(RemotePoint(200, 200)), remote.rightClicks().map { RemotePoint(it.x, it.y) })
        viewModel.disconnect()
    }

    /** Finding #3: a drag right after a two-finger tap gets the right click first, and keeps its button. */
    @Test
    fun aGestureAfterATwoFingerTapSendsTheRightClickFirst() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.twoFingerTap(ViewPoint(200f, 200f), doubleTapSlop = 100f)
        gestures(viewModel).apply {
            down(Touch(0, Offset(600f, 400f), true), 0)
            longPress()
            event(listOf(Touch(0, Offset(700f, 400f), true)), 600)
        }
        val rightAt = remote.pointer.indexOfFirst { it.buttons == PointerButtons.RIGHT }
        val leftAt = remote.pointer.indexOfFirst { it.buttons == PointerButtons.LEFT }
        assertTrue("right click at $rightAt, drag at $leftAt", rightAt in 0 until leftAt)
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertEquals(1, remote.rightClicks().size)
        assertEquals("the drag still holds its button", PointerButtons.LEFT, remote.pointer.last().buttons)
        viewModel.disconnect()
    }

    /** Finding #3: two-finger taps far apart are two right clicks, not a zoom. */
    @Test
    fun twoFingerTapsFarApartAreTwoRightClicks() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.twoFingerTap(ViewPoint(100f, 100f), doubleTapSlop = 100f)
        viewModel.twoFingerTap(ViewPoint(1000f, 700f), doubleTapSlop = 100f)
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertEquals(2, remote.rightClicks().size)
        assertEquals(1f, viewModel.display.value.viewport!!.zoom)
        viewModel.disconnect()
    }

    /** Finding #3: a right click still waiting when the session closes is not sent. */
    @Test
    fun aWaitingRightClickGoesWithTheSession() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.twoFingerTap(ViewPoint(200f, 200f), doubleTapSlop = 100f)
        viewModel.disconnect()
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertTrue(remote.rightClicks().isEmpty())
    }

    /** Finding #7: one of two fingers lifted and the other dragged away: not a tap. */
    @Test
    fun aFingerThatDragsAfterTheOtherLiftedIsNotATwoFingerTap() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        gestures(viewModel).apply {
            down(Touch(0, Offset(300f, 300f), true), 0)
            event(listOf(Touch(0, Offset(300f, 300f), true), Touch(1, Offset(400f, 300f), true)), 10)
            event(listOf(Touch(0, Offset(300f, 300f), false), Touch(1, Offset(400f, 300f), true)), 50)
            event(listOf(Touch(1, Offset(800f, 300f), true)), 100)
            event(listOf(Touch(1, Offset(800f, 300f), false)), 150)
        }
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertTrue(remote.rightClicks().isEmpty())
        viewModel.disconnect()
    }

    /** Finding #7: a second finger brushing the screen during a move is not a tap. */
    @Test
    fun aSecondFingerDuringAMoveIsNotATwoFingerTap() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        gestures(viewModel).apply {
            down(Touch(0, Offset(300f, 300f), true), 0)
            event(listOf(Touch(0, Offset(400f, 300f), true)), 50)
            event(listOf(Touch(0, Offset(410f, 300f), true), Touch(1, Offset(600f, 300f), true)), 60)
            event(listOf(Touch(0, Offset(410f, 300f), false), Touch(1, Offset(600f, 300f), false)), 100)
        }
        advanceTimeBy(SessionViewModel.DOUBLE_TAP_MS * 2)
        assertTrue(remote.rightClicks().isEmpty())
        viewModel.disconnect()
    }

    /** Finding #7: a pinch finger that lifts and lands again elsewhere does not make the zoom jump. */
    @Test
    fun aPinchFingerThatLandsAgainDoesNotJump() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        val zoom = { viewModel.display.value.viewport!!.zoom }
        gestures(viewModel).apply {
            down(Touch(0, Offset(500f, 400f), true), 0)
            event(listOf(Touch(0, Offset(500f, 400f), true), Touch(1, Offset(700f, 400f), true)), 10)
            event(listOf(Touch(0, Offset(400f, 400f), true), Touch(1, Offset(800f, 400f), true)), 20)
            val pinched = zoom()
            assertEquals(2f, pinched, 0.01f)
            event(listOf(Touch(0, Offset(400f, 400f), true), Touch(1, Offset(800f, 400f), false)), 30)
            event(listOf(Touch(0, Offset(400f, 400f), true), Touch(2, Offset(450f, 400f), true)), 40)
            assertEquals("the new finger only sets a new start", pinched, zoom(), 0.01f)
            event(listOf(Touch(0, Offset(400f, 400f), true), Touch(2, Offset(500f, 400f), true)), 50)
            assertEquals(2 * pinched, zoom(), 0.01f)
        }
        viewModel.disconnect()
    }

    /** Finding #7: a third finger landing during a scroll sends no burst of wheel clicks. */
    @Test
    fun aThirdFingerDuringAScrollSendsNoBurst() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        gestures(viewModel).apply {
            down(Touch(0, Offset(500f, 300f), true), 0)
            event(listOf(Touch(0, Offset(500f, 300f), true), Touch(1, Offset(600f, 300f), true)), 10)
            event(listOf(Touch(0, Offset(500f, 350f), true), Touch(1, Offset(600f, 350f), true)), 20)
            val before = remote.pointer.size
            event(listOf(Touch(0, Offset(500f, 350f), true), Touch(1, Offset(600f, 350f), true), Touch(2, Offset(550f, 750f), true)), 30)
            assertEquals("no wheel clicks", before, remote.pointer.size)
            assertEquals("and no zoom", 1f, viewModel.display.value.viewport!!.zoom)
        }
        viewModel.disconnect()
    }

    private fun longPressFelt(viewModel: SessionViewModel): Boolean {
        var felt = false
        gestures(viewModel) { felt = true }.apply { down(Touch(0, Offset(300f, 300f), true), 0); longPress(); cancel() }
        viewModel.disconnect()
        return felt
    }

    /** Finding #17: a long press is felt when it can right-click or drag. */
    @Test
    fun aLongPressIsFelt() = runTest {
        assertTrue(longPressFelt(connectedSession(repository, folder.root, RecordingRemote())))
    }

    /** Finding #17: a view-only session cannot click, so a long press is not felt. */
    @Test
    fun aLongPressInAViewOnlySessionIsNotFelt() = runTest {
        assertFalse(longPressFelt(connectedSession(repository, folder.root, RecordingRemote(), viewOnly = true)))
    }

    /** Finding #17: before the first frame nothing can be clicked, so a long press is not felt. */
    @Test
    fun aLongPressBeforeTheFirstFrameIsNotFelt() = runTest {
        assertFalse(longPressFelt(connectedSession(repository, folder.root, RecordingRemote(sendFrame = false))))
    }

    /** Finding #18: a pinch before the first frame does not replace the saved zoom mode. */
    @Test
    fun aPinchBeforeTheFirstFrameKeepsTheSavedZoomMode() = runTest {
        val remote = RecordingRemote(sendFrame = false)
        val viewModel = connectedSession(repository, folder.root, remote, preferences = AppPreferences(zoomMode = ZoomMode.FILL))
        assertEquals("the strip shows the saved mode", ZoomMode.FILL, viewModel.uiState.value.zoomMode)
        viewModel.zoom(1.5f, ViewPoint(640f, 400f), ViewPoint(0f, 0f))
        viewModel.zoomEnded()
        remote.sendFrame()
        val viewport = viewModel.display.first { it.viewport != null }.viewport!!
        assertEquals(ZoomMode.FILL, viewport.mode)
        viewModel.disconnect()
    }

    /** Finding #19: the pointer starts in the middle of the remote screen, not its corner. */
    @Test
    fun thePointerStartsInTheMiddle() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote())
        assertEquals(RemotePoint(640, 400), viewModel.display.value.pointer)
        viewModel.disconnect()
    }
}
