package com.itsmatin.marionette.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ControlsEdgeTest {
    @Test
    fun autoUsesTheLetterbox() {
        // A 16:10 Mac on a phone held sideways leaves bars at the sides.
        assertEquals(ControlsEdge.RIGHT, ControlsEdge.AUTO.resolve(2856f, 1280f, 2880, 1800))
        // Held upright, the bars are above and below.
        assertEquals(ControlsEdge.BOTTOM, ControlsEdge.AUTO.resolve(1280f, 2856f, 2880, 1800))
        // Nothing to show yet.
        assertEquals(ControlsEdge.BOTTOM, ControlsEdge.AUTO.resolve(2856f, 1280f, 0, 0))
    }

    @Test
    fun aChosenEdgeIsKept() {
        assertEquals(ControlsEdge.LEFT, ControlsEdge.LEFT.resolve(2856f, 1280f, 2880, 1800))
        assertEquals(ControlsEdge.TOP, ControlsEdge.TOP.resolve(1280f, 2856f, 2880, 1800))
    }

    @Test
    fun aDroppedStripGoesToTheNearestEdge() {
        assertEquals(ControlsEdge.LEFT, ControlsEdge.nearest(100f, 600f, 2856f, 1280f))
        assertEquals(ControlsEdge.RIGHT, ControlsEdge.nearest(2700f, 600f, 2856f, 1280f))
        assertEquals(ControlsEdge.TOP, ControlsEdge.nearest(1400f, 50f, 2856f, 1280f))
        assertEquals(ControlsEdge.BOTTOM, ControlsEdge.nearest(1400f, 1200f, 2856f, 1280f))
    }

    @Test
    fun storedValuesReadBack() {
        for (edge in ControlsEdge.entries) assertEquals(edge, ControlsEdge.of(edge.raw))
        assertEquals(ControlsEdge.AUTO, ControlsEdge.of("middle"))
        assertEquals(ControlsEdge.AUTO, ControlsEdge.of(null))
    }
}
