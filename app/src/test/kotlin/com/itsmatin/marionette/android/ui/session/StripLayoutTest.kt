package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import com.itsmatin.marionette.android.data.ControlsEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/UX.md item 18: labelled buttons on wide windows, and the strip off the fold. */
class StripLayoutTest {
    private fun sizeClass(width: Float, height: Float) = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, height)

    @Test
    fun onlyAnExpandedWidthWindowGetsLabels() {
        assertFalse(stripLabels(sizeClass(412f, 915f))) // phone
        assertFalse(stripLabels(sizeClass(839f, 412f))) // just below expanded
        assertFalse(stripLabels(sizeClass(915f, 412f))) // phone on its side: wide, but too short
        assertTrue(stripLabels(sizeClass(1280f, 800f))) // tablet
        assertTrue(stripLabels(sizeClass(852f, 883f))) // open Pixel 9 Pro Fold
        assertFalse(stripLabels(sizeClass(673f, 841f))) // open foldable in portrait: medium
    }

    @Test
    fun theStripsRoomFollowsItsButtonsAndItsEdge() {
        assertEquals(72.dp, stripReserve(labelled = false, vertical = false))
        assertEquals(72.dp, stripReserve(labelled = false, vertical = true))
        assertEquals(80.dp, stripReserve(labelled = true, vertical = false))
        assertEquals(104.dp, stripReserve(labelled = true, vertical = true))
    }

    @Test
    fun labelledButtonsNeedMoreRoomEach() {
        // The grip and Hide (48dp each), More, the lock and 32dp of padding come first.
        assertEquals(5, stripFits(840.dp, notSecure = true, weak = false, displays = false, item = 80.dp))
        assertEquals(4, stripFits(640.dp, notSecure = true, weak = false, displays = false, item = 80.dp))
        assertEquals(5, stripFits(640.dp, notSecure = true, weak = false, displays = false))
    }

    // A book-style foldable, 2200×2480 px, with a 40 px hinge down the middle.
    private val book = Rect(1080f, 0f, 1120f, 2480f)

    @Test
    fun withoutAFoldTheStripUsesTheWholeEdge() {
        assertEquals(0f to 2200f, stripSpan(ControlsEdge.BOTTOM, 2200f, 2480f, emptyList()))
        assertEquals(0f to 2480f, stripSpan(ControlsEdge.RIGHT, 2200f, 2480f, emptyList()))
    }

    @Test
    fun aFoldDownTheMiddleMovesABottomOrTopStripToTheHalfAfterIt() {
        assertEquals(1120f to 2200f, stripSpan(ControlsEdge.BOTTOM, 2200f, 2480f, listOf(book)))
        assertEquals(1120f to 2200f, stripSpan(ControlsEdge.TOP, 2200f, 2480f, listOf(book)))
        // It does not cross a side strip.
        assertEquals(0f to 2480f, stripSpan(ControlsEdge.LEFT, 2200f, 2480f, listOf(book)))
    }

    @Test
    fun aFoldAcrossTheMiddleMovesASideStripBelowIt() {
        // Tabletop: the hinge runs from side to side.
        val tabletop = Rect(0f, 1220f, 2480f, 1260f)
        assertEquals(1260f to 2200f, stripSpan(ControlsEdge.RIGHT, 2480f, 2200f, listOf(tabletop)))
        assertEquals(0f to 2480f, stripSpan(ControlsEdge.BOTTOM, 2480f, 2200f, listOf(tabletop)))
    }

    @Test
    fun aFoldOutsideTheBoxIsIgnored() {
        // In split screen the app can sit wholly on one side of the hinge.
        assertEquals(0f to 1000f, stripSpan(ControlsEdge.BOTTOM, 1000f, 2480f, listOf(Rect(1080f, 0f, 1120f, 2480f))))
    }
}
