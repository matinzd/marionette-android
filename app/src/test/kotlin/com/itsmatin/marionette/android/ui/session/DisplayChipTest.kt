package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** docs/UX.md items 16 and 17: the display button and the weak link mark on the strip. */
@RunWith(RobolectricTestRunner::class)
class DisplayChipTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private fun screen(id: Long) = DisplayLayout.Screen(id, 1.0, 1.0, 0, 0, 1280, 800, 0, 0, 1280, 800, 0)

    private fun layout(vararg ids: Long, current: Long? = null) =
        DisplayLayout(1, 1280 * ids.size, 800, 1280, 800, current, 0, ids.map(::screen))

    @Test
    fun theStripShowsDisplaysOnlyForAMacWithMoreThanOne() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        remote.displaysFlow.value = layout(7)
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.displays)
        val two = layout(7, 9, current = 9)
        remote.displaysFlow.value = two
        advanceUntilIdle()
        assertEquals(two, viewModel.uiState.value.displays)
        viewModel.selectDisplay(null)
        assertEquals(listOf<Long?>(null), remote.selected)
    }

    @Test
    fun theDisplayButtonAndTheMarksKeepTheirRoomOnTheStrip() {
        // A 430dp phone in portrait: grip, More, Hide and padding take 176dp, leaving room for five buttons.
        assertEquals(5, stripFits(430.dp, notSecure = false, weak = false, displays = false))
        assertEquals(4, stripFits(430.dp, notSecure = false, weak = false, displays = true))
        assertEquals(3, stripFits(430.dp, notSecure = true, weak = false, displays = true))
        assertEquals(2, stripFits(430.dp, notSecure = true, weak = true, displays = true))
        // Never fewer than none, never more than the five optional ones.
        assertEquals(0, stripFits(100.dp, notSecure = true, weak = true, displays = true))
        assertEquals(5, stripFits(2000.dp, notSecure = true, weak = true, displays = true))
    }
}
