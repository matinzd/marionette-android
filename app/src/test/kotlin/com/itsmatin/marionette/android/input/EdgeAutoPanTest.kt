package com.itsmatin.marionette.android.input

import org.junit.Assert.assertEquals
import org.junit.Test

/** docs/UX.md item 15: the speed curve of edge auto-pan, as in the iOS app's ViewportModelTests. */
class EdgeAutoPanTest {
    private val none = ViewPoint(0f, 0f)

    /** An 800×600 framebuffer in a 400×300 view: fitted at scale 0.5, at zoom 2 actual size. */
    private fun fitted() = Viewport(0f, 0f, 0, 0).resized(400f, 300f, 800, 600)

    private fun Viewport.velocity(x: Float, y: Float, edge: Float = 44f, speed: Float = 900f) =
        edgeAutoPanVelocity(ViewPoint(x, y), edge, speed)

    @Test
    fun aFittedPictureNeverPans() {
        assertEquals(none, fitted().velocity(399f, 299f))
    }

    @Test
    fun onlyWhereThereIsMoreToSee() {
        // Showing the top-left quarter.
        val zoomed = fitted().zoomedTo(2f, ViewPoint(0f, 0f))
        assertEquals(ViewPoint(0f, 0f), zoomed.offset)
        assertEquals("the middle", none, zoomed.velocity(200f, 150f))
        assertEquals("the top-left corner: nothing beyond it", none, zoomed.velocity(2f, 2f))
        assertEquals(ViewPoint(-900f, 0f), zoomed.velocity(400f, 150f))
        // Halfway into the edge band, half the speed.
        assertEquals(-450f, zoomed.velocity(378f, 150f).x, 0.01f)
        assertEquals(ViewPoint(-100f, -100f), zoomed.velocity(400f, 300f, edge = 20f, speed = 100f))

        // Now showing the bottom-right quarter.
        val other = zoomed.pannedBy(ViewPoint(-400f, -300f))
        assertEquals(none, other.velocity(400f, 300f))
        assertEquals(ViewPoint(900f, 900f), other.velocity(0f, 0f))
    }

    @Test
    fun theKeyboardsEdgeIsTheBottom() {
        // The bottom 100 px are under the keyboard: the band ends at 200.
        val zoomed = fitted().zoomedTo(2f, ViewPoint(0f, 0f)).covered(100f, RemotePoint(0, 0), 0f)
        assertEquals(-900f, zoomed.velocity(200f, 200f).y, 0.01f)
        assertEquals(0f, zoomed.velocity(200f, 150f).y, 0.01f)
    }
}
