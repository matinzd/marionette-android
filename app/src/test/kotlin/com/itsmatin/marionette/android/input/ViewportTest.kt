package com.itsmatin.marionette.android.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTest {
    /** A 1600×1000 framebuffer in a landscape phone view, 2000×900: fitted by height. */
    private fun landscape(mode: ZoomMode = ZoomMode.FIT) = Viewport(0f, 0f, 0, 0, mode = mode).resized(2000f, 900f, 1600, 1000)

    @Test
    fun fitLetterboxesAndCentres() {
        val viewport = landscape()
        assertEquals(0.9f, viewport.scale, 1e-4f)
        assertEquals(ViewPoint(280f, 0f), viewport.offset)
        assertFalse(viewport.isPannable)
    }

    @Test
    fun fillCoversTheViewAndCanPanTheRest() {
        val viewport = landscape(ZoomMode.FILL)
        assertEquals(1.25f, viewport.scale, 1e-4f)
        assertEquals(2000f, viewport.contentWidth, 0.01f)
        assertTrue(viewport.contentHeight > 900f)
        // Centred, then only as far as the edges.
        assertEquals(-175f, viewport.offset.y, 0.01f)
        assertEquals(0f, viewport.pannedBy(ViewPoint(0f, 1000f)).offset.y, 0.01f)
        assertEquals(-350f, viewport.pannedBy(ViewPoint(0f, -1000f)).offset.y, 0.01f)
        assertEquals(0f, viewport.pannedBy(ViewPoint(500f, 0f)).offset.x, 0.01f)
    }

    @Test
    fun actualSizeIsOnePixelPerPixel() {
        assertEquals(1f, landscape(ZoomMode.ACTUAL_SIZE).scale, 1e-4f)
        // A framebuffer smaller than the view is never shown smaller than fitted.
        val small = Viewport(0f, 0f, 0, 0, mode = ZoomMode.ACTUAL_SIZE).resized(2000f, 900f, 800, 500)
        assertEquals(1f, small.zoom)
    }

    @Test
    fun aRotationAppliesTheModeAgain() {
        val portrait = landscape(ZoomMode.FILL).resized(900f, 2000f, 1600, 1000)
        assertEquals(2000f, portrait.contentHeight, 0.01f)
        val fitted = landscape().zoomedBy(2f, ViewPoint(1000f, 450f)).withMode(ZoomMode.FIT).resized(900f, 2000f, 1600, 1000)
        assertEquals(900f, fitted.contentWidth, 0.01f)
    }

    @Test
    fun aFreeZoomKeepsTheMiddleThroughARotation() {
        val zoomed = landscape().zoomedBy(2f, ViewPoint(500f, 300f))
        assertEquals(ZoomMode.FREE, zoomed.mode)
        val middle = zoomed.toRemote(ViewPoint(1000f, 450f))
        val rotated = zoomed.resized(900f, 2000f, 1600, 1000)
        val after = rotated.toRemote(ViewPoint(450f, 1000f))
        assertEquals(middle.x.toFloat(), after.x.toFloat(), 2f)
        // Shorter than the portrait view, the picture is centred: the middle row is the framebuffer's.
        assertEquals(500f, after.y.toFloat(), 2f)
    }

    @Test
    fun zoomIsClampedBetweenFitAndTheMaximum() {
        val viewport = landscape()
        assertEquals(1f, viewport.zoomedBy(0.1f, ViewPoint(0f, 0f)).zoom)
        assertEquals(viewport.maxZoom, viewport.zoomedBy(100f, ViewPoint(0f, 0f)).zoom)
        assertEquals(Viewport.MAX_ZOOM, viewport.maxZoom)
        // A big framebuffer on a small view may zoom to twice actual size.
        val big = Viewport(0f, 0f, 0, 0).resized(400f, 300f, 4000, 3000)
        assertEquals(20f, big.maxZoom)
    }

    @Test
    fun aPinchSnapsToTheNearestStop() {
        val viewport = landscape()
        val nearFill = viewport.zoomedTo(viewport.fillZoom * 1.03f).snapped()
        assertEquals(ZoomMode.FILL, nearFill.mode)
        assertEquals(viewport.fillZoom, nearFill.zoom, 1e-4f)
        assertEquals(ZoomMode.FIT, viewport.zoomedTo(1.05f).snapped().mode)
        assertEquals(ZoomMode.FREE, viewport.zoomedTo(2f).snapped().mode)
    }

    @Test
    fun theZoomButtonStepsThroughDistinctStops() {
        val viewport = landscape()
        assertEquals(ZoomMode.FILL, viewport.nextMode())
        assertEquals(ZoomMode.ACTUAL_SIZE, viewport.withMode(ZoomMode.FILL).nextMode())
        assertEquals(ZoomMode.FIT, viewport.withMode(ZoomMode.ACTUAL_SIZE).nextMode())
        assertEquals(ZoomMode.FIT, viewport.zoomedTo(3f).nextMode())
        // Same shape as the view: fill is fit, so it is skipped.
        val same = Viewport(0f, 0f, 0, 0).resized(1600f, 1000f, 3200, 2000)
        assertEquals(ZoomMode.ACTUAL_SIZE, same.nextMode())
    }

    @Test
    fun storedModesReadBackAndAFreeZoomIsNeverStored() {
        assertEquals(ZoomMode.ACTUAL_SIZE, ZoomMode.of("actualSize"))
        assertEquals(ZoomMode.FILL, ZoomMode.of("fill"))
        assertEquals(ZoomMode.FIT, ZoomMode.of("free"))
        assertEquals(ZoomMode.FIT, ZoomMode.of(null))
    }

    @Test
    fun aDoubleTapZoomsInOnTheFingersAndBackOut() {
        val viewport = landscape()
        val focus = ViewPoint(700f, 300f)
        val zoomed = viewport.toggledZoom(focus)
        assertEquals(Viewport.TAP_ZOOM, zoomed.zoom)
        assertEquals(viewport.toRemote(focus), zoomed.toRemote(focus))
        assertEquals(ZoomMode.FIT, zoomed.toggledZoom(focus).mode)
        // Filled, which is close to fitted here, still zooms in.
        assertEquals(Viewport.TAP_ZOOM, landscape(ZoomMode.FILL).toggledZoom(focus).zoom)
    }

    @Test
    fun theKeyboardCoversThePictureWithoutShrinkingIt() {
        // Portrait: 900×2000 view, the fitted 1600×1000 framebuffer is 900×562.5, centred.
        val viewport = Viewport(0f, 0f, 0, 0).resized(900f, 2000f, 1600, 1000)
        val covered = viewport.covered(1200f, RemotePoint(800, 500), margin = 48f)
        assertEquals(viewport.scale, covered.scale)
        // Centred in the 800 pixels above the keyboard instead.
        assertEquals((800f - 562.5f) / 2, covered.offset.y, 0.01f)
        assertEquals(viewport.offset, covered.covered(0f, RemotePoint(800, 500), margin = 48f).offset)
    }

    @Test
    fun theKeyboardPansAZoomedPictureToKeepThePointerInView() {
        val zoomed = landscape().zoomedTo(3f)
        // The pointer near the bottom of the framebuffer, where a Dock or a text field would be.
        val caret = RemotePoint(800, 950)
        val covered = zoomed.covered(500f, caret, margin = 48f)
        assertEquals(zoomed.scale, covered.scale)
        val at = covered.toView(caret)
        assertTrue(at.y <= 400f - 48f + 0.01f)
        // The framebuffer's bottom edge can be brought just above the keyboard, no further.
        assertEquals(400f - covered.contentHeight, covered.pannedBy(ViewPoint(0f, -1e6f)).offset.y, 0.01f)
        assertTrue(covered.isPannable)
    }

    /** Finding #9: less room above the keyboard than two margins: the pointer settles, it does not bounce. */
    @Test
    fun aPointerInATinyUncoveredStripStaysPut() {
        // A zoomed picture with only 60 px left above the keyboard.
        val zoomed = Viewport(1000f, 800f, 1000, 800).zoomedTo(2f).covered(740f, RemotePoint(500, 400), 48f)
        val once = zoomed.showing(RemotePoint(500, 400), 48f)
        val twice = once.showing(RemotePoint(500, 400), 48f)
        assertEquals(once.offset, twice.offset)
        // In the middle of what is left.
        assertEquals(30f, once.toView(RemotePoint(500, 400)).y, 1f)
    }
}

