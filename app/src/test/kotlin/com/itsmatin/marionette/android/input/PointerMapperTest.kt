package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.PointerButtons
import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerMapperTest {
    /** A 1000 × 500 framebuffer in a 500 × 500 view: scale 0.5, centred with 125 px bars above and below. */
    private fun mapper() = PointerMapper(Viewport(500f, 500f, 0, 0).resized(500f, 500f, 1000, 500))

    private fun p(x: Int, y: Int, buttons: Int = 0) = RemoteInput.Pointer(x, y, buttons)

    @Test
    fun viewportFitsAndMapsBothWays() {
        val viewport = mapper().viewport
        assertEquals(0.5f, viewport.scale)
        assertEquals(ViewPoint(0f, 125f), viewport.offset)
        assertEquals(RemotePoint(200, 100), viewport.toRemote(ViewPoint(100f, 175f)))
        assertEquals(RemotePoint(0, 0), viewport.toRemote(ViewPoint(-50f, 0f)))
        assertEquals(RemotePoint(999, 499), viewport.toRemote(ViewPoint(900f, 900f)))
        assertFalse(viewport.isPannable)
    }

    @Test
    fun touchTapClicksWhereTheFingerIs() {
        val output = mapper().tap(ViewPoint(100f, 175f))
        assertEquals(listOf(p(200, 100), p(200, 100, PointerButtons.LEFT), p(200, 100)), output.events)
        assertTrue(output.clicked)
    }

    @Test
    fun longPressLiftedIsARightClick() {
        val mapper = mapper()
        assertEquals(listOf(p(200, 100)), mapper.longPress(ViewPoint(100f, 175f)).events)
        val output = mapper.release()
        assertEquals(listOf(p(200, 100), p(200, 100, PointerButtons.RIGHT), p(200, 100)), output.events)
        assertTrue(output.clicked)
    }

    @Test
    fun longPressThenMoveDragsWithTheLeftButtonAndReleases() {
        val mapper = mapper()
        mapper.longPress(ViewPoint(100f, 175f))
        val drag = mapper.drag(ViewPoint(150f, 175f), ViewPoint(50f, 0f))
        assertEquals(listOf(p(200, 100, PointerButtons.LEFT), p(300, 100, PointerButtons.LEFT)), drag.events)
        assertEquals(PointerButtons.LEFT, mapper.buttons)
        assertEquals(listOf(p(300, 100)), mapper.release().events)
        assertEquals(0, mapper.buttons)
    }

    @Test
    fun touchMoveHoversWhenFittedAndPansWhenZoomed() {
        val mapper = mapper()
        assertEquals(listOf(p(200, 100)), mapper.drag(ViewPoint(100f, 175f), ViewPoint(5f, 0f)).events)

        mapper.zoom(2f, ViewPoint(250f, 250f))
        assertTrue(mapper.viewport.isPannable)
        val before = mapper.viewport.offset
        assertTrue(mapper.drag(ViewPoint(0f, 0f), ViewPoint(-40f, 0f)).events.isEmpty())
        assertEquals(before.x - 40f, mapper.viewport.offset.x)
    }

    @Test
    fun trackpadMovesRelativelyAndClicksWhereThePointerIs() {
        val mapper = mapper()
        mapper.mode = InputMode.TRACKPAD
        assertEquals(RemotePoint(500, 250), mapper.pointer)
        // 10 view px at scale 0.5 is 20 framebuffer px.
        assertEquals(listOf(p(520, 250)), mapper.drag(ViewPoint(0f, 0f), ViewPoint(10f, 0f)).events)
        mapper.pointerSpeed = 2f
        assertEquals(listOf(p(520, 290)), mapper.drag(ViewPoint(0f, 0f), ViewPoint(0f, 10f)).events)
        assertEquals(listOf(p(520, 290), p(520, 290, PointerButtons.LEFT), p(520, 290)), mapper.tap(ViewPoint(5f, 5f)).events)
        assertEquals(PointerButtons.RIGHT, mapper.twoFingerTap(ViewPoint(5f, 5f)).events[1].buttons)
    }

    @Test
    fun trackpadKeepsSubPixelMovesAndStaysInside() {
        val mapper = mapper()
        mapper.mode = InputMode.TRACKPAD
        repeat(4) { mapper.drag(ViewPoint(0f, 0f), ViewPoint(0.25f, 0f)) }
        assertEquals(RemotePoint(502, 250), mapper.pointer)
        mapper.drag(ViewPoint(0f, 0f), ViewPoint(10_000f, 10_000f))
        assertEquals(RemotePoint(999, 499), mapper.pointer)
    }

    @Test
    fun twoFingerScrollSendsWheelClicksPerStep() {
        val mapper = mapper()
        val at = ViewPoint(100f, 175f)
        // Natural scrolling: fingers down move the content down, which is the wheel going up.
        val down = mapper.scroll(at, ViewPoint(0f, PointerMapper.SCROLL_STEP * 2 + 5f))
        assertEquals(
            listOf(p(200, 100), p(200, 100, PointerButtons.WHEEL_UP), p(200, 100), p(200, 100, PointerButtons.WHEEL_UP), p(200, 100)),
            down.events,
        )
        // The 5 px left over count towards the next click.
        val more = mapper.scroll(at, ViewPoint(0f, PointerMapper.SCROLL_STEP - 5f))
        assertEquals(listOf(p(200, 100, PointerButtons.WHEEL_UP), p(200, 100)), more.events)

        mapper.scrollEnded()
        mapper.naturalScrolling = false
        val reversed = mapper.scroll(at, ViewPoint(-PointerMapper.SCROLL_STEP, 0f))
        assertEquals(listOf(p(200, 100, PointerButtons.WHEEL_LEFT), p(200, 100)), reversed.events)
    }

    @Test
    fun cancelLetsGoOfAHeldButton() {
        val mapper = mapper()
        mapper.longPress(ViewPoint(100f, 175f))
        mapper.drag(ViewPoint(120f, 175f), ViewPoint(20f, 0f))
        assertEquals(listOf(p(240, 100)), mapper.cancel().events)
        assertTrue(mapper.cancel().events.isEmpty())
    }

    @Test
    fun zoomKeepsTheFocusAndIsClamped() {
        val viewport = mapper().viewport
        // At the vertical centre: zoomed 2×, the framebuffer just fills the view's height and is centred.
        val focus = ViewPoint(100f, 250f)
        val zoomed = viewport.zoomedBy(2f, focus)
        assertEquals(viewport.toRemote(focus), zoomed.toRemote(focus))
        assertEquals(1f, viewport.zoomedBy(0.2f, focus).zoom)
        assertEquals(Viewport.MAX_ZOOM, viewport.zoomedBy(100f, focus).zoom)
        assertEquals(2f, viewport.actualSizeZoom)
    }

    @Test
    fun aPinchFollowsTheFingersAndSnapsBackToFit() {
        val mapper = mapper()
        val focus = ViewPoint(250f, 250f)
        val under = mapper.viewport.toRemote(focus)
        mapper.zoom(3f, focus, ViewPoint(20f, 10f))
        // The framebuffer point under the fingers moved with them.
        assertEquals(under, mapper.viewport.toRemote(ViewPoint(270f, 260f)))

        mapper.zoom(1.04f / 3f, focus)
        mapper.zoomEnded()
        assertEquals(1f, mapper.viewport.zoom)
        assertEquals(ViewPoint(0f, 125f), mapper.viewport.offset)
    }
}
