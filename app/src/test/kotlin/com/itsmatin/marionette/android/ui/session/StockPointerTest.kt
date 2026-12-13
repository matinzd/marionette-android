package com.itsmatin.marionette.android.ui.session

import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** docs/UX.md item 13: a plain arrow marks the trackpad pointer when nothing else does. */
@RunWith(RobolectricTestRunner::class)
class StockPointerTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private val shape = CursorShape(1, 2, 2, 0, 0, IntArray(4))

    @Test
    fun onlyTheTrackpadPointerWithNothingElseToShowItGetsTheArrow() {
        assertTrue(StockPointer.shows(InputMode.TRACKPAD, shape = null, hidden = false, drawnByServer = false))
        // The finger is the pointer in touch mode.
        assertFalse(StockPointer.shows(InputMode.TOUCH, shape = null, hidden = false, drawnByServer = false))
        // The server's own shape is drawn instead.
        assertFalse(StockPointer.shows(InputMode.TRACKPAD, shape, hidden = false, drawnByServer = false))
        // The Mac hid its pointer: nothing is drawn.
        assertFalse(StockPointer.shows(InputMode.TRACKPAD, shape = null, hidden = true, drawnByServer = false))
        // The server paints its pointer into the picture: a second one would only confuse.
        assertFalse(StockPointer.shows(InputMode.TRACKPAD, shape = null, hidden = false, drawnByServer = true))
    }

    @Test
    fun theOutlineStartsAtTheTipAndStaysBelowAndRightOfIt() {
        assertTrue(StockPointer.outline.first().x == 0f && StockPointer.outline.first().y == 0f)
        assertTrue(StockPointer.outline.all { it.x >= 0f && it.y >= 0f })
    }

    @Test
    fun theSessionFollowsModeShapeAndHiding() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        assertFalse("touch mode", viewModel.uiState.value.stockPointer)
        viewModel.setInputMode(InputMode.TRACKPAD)
        assertTrue("trackpad, no shape", viewModel.uiState.value.stockPointer)
        remote.cursorFlow.value = shape
        testScheduler.runCurrent()
        assertFalse("a shape came", viewModel.uiState.value.stockPointer)
        remote.cursorFlow.value = null
        remote.hiddenFlow.value = true
        testScheduler.runCurrent()
        assertFalse("hidden", viewModel.uiState.value.stockPointer)
        remote.hiddenFlow.value = false
        testScheduler.runCurrent()
        assertTrue("shown again", viewModel.uiState.value.stockPointer)
        viewModel.disconnect()
    }

    @Test
    fun aServerThatPaintsItsPointerGetsNoSecondOne() = runTest {
        val viewModel = connectedSession(repository, folder.root, RecordingRemote(drawsPointer = true))
        viewModel.setInputMode(InputMode.TRACKPAD)
        assertFalse(viewModel.uiState.value.stockPointer)
        viewModel.disconnect()
    }
}
