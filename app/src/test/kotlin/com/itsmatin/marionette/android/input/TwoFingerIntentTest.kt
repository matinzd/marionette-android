package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.input.TwoFingerIntent.SCROLL
import com.itsmatin.marionette.android.input.TwoFingerIntent.UNDECIDED
import com.itsmatin.marionette.android.input.TwoFingerIntent.ZOOM
import org.junit.Assert.assertEquals
import org.junit.Test

class TwoFingerIntentTest {
    private val slop = 20f

    @Test
    fun smallMovesStayUndecided() {
        assertEquals(UNDECIDED, UNDECIDED.next(spreadStart = 200f, spread = 210f, travel = 10f, slop = slop))
    }

    @Test
    fun aPinchThatDriftsIsStillAZoom() {
        // Before: a 15% spread change was needed before the centre passed the slop, so this scrolled.
        assertEquals(ZOOM, UNDECIDED.next(spreadStart = 200f, spread = 240f, travel = 30f, slop = slop))
    }

    @Test
    fun fingersMovingTogetherScroll() {
        assertEquals(SCROLL, UNDECIDED.next(spreadStart = 200f, spread = 205f, travel = 40f, slop = slop))
        // A spread change past the slop but small next to the travel is still a scroll.
        assertEquals(SCROLL, UNDECIDED.next(spreadStart = 200f, spread = 225f, travel = 80f, slop = slop))
    }

    @Test
    fun aScrollBecomesAZoomOnlyAfterABigSpreadChange() {
        assertEquals(SCROLL, SCROLL.next(spreadStart = 200f, spread = 250f, travel = 300f, slop = slop))
        assertEquals(ZOOM, SCROLL.next(spreadStart = 200f, spread = 270f, travel = 300f, slop = slop))
        assertEquals(ZOOM, SCROLL.next(spreadStart = 200f, spread = 130f, travel = 300f, slop = slop))
    }

    @Test
    fun closeFingersThatScrollDoNotZoomOnJitter() {
        // Fingers 50px apart: a 10px spread change is 40% of the spread but less than the slop.
        assertEquals(SCROLL, SCROLL.next(spreadStart = 25f, spread = 35f, travel = 300f, slop = slop))
        assertEquals(ZOOM, SCROLL.next(spreadStart = 25f, spread = 50f, travel = 300f, slop = slop))
    }

    @Test
    fun aZoomStaysAZoom() {
        assertEquals(ZOOM, ZOOM.next(spreadStart = 200f, spread = 200f, travel = 500f, slop = slop))
    }
}
