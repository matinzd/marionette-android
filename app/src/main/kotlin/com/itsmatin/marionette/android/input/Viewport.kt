package com.itsmatin.marionette.android.input

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A point in view pixels, or a distance between two. */
data class ViewPoint(val x: Float, val y: Float) {
    operator fun plus(other: ViewPoint) = ViewPoint(x + other.x, y + other.y)
    operator fun minus(other: ViewPoint) = ViewPoint(x - other.x, y - other.y)
}

/** A framebuffer pixel. */
data class RemotePoint(val x: Int, val y: Int)

/** How the framebuffer is sized in the view. Raw values follow the iOS app's `session.zoomMode`. */
enum class ZoomMode(val raw: String) {
    /** The whole framebuffer, letterboxed; fitted again whenever the view or the framebuffer changes size. */
    FIT("fit"),

    /** The view covered edge to edge, cropping the longer side; filled again after a rotation. */
    FILL("fill"),

    /** One framebuffer pixel per view pixel. */
    ACTUAL_SIZE("actualSize"),

    /** Whatever the person pinched to. Never stored. */
    FREE("free"),
    ;

    companion object {
        /** A stored mode; anything else, [FREE] included, is [FIT]. */
        fun of(raw: String?): ZoomMode = entries.firstOrNull { it.raw == raw && it != FREE } ?: FIT
    }
}

/**
 * How the remote framebuffer sits in the view: fitted and centred at [zoom] 1, bigger when zoomed
 * in, and never smaller than fitted. [offset] is where the framebuffer's top-left corner is.
 * [mode] is applied again on every resize. [coveredBottom] view pixels at the bottom are under the
 * system keyboard: they do not change the scale, only where the framebuffer may sit, so it can be
 * panned clear of the keyboard. Immutable; every change returns a new viewport with the offset
 * clamped.
 */
data class Viewport(
    val viewWidth: Float,
    val viewHeight: Float,
    val remoteWidth: Int,
    val remoteHeight: Int,
    val zoom: Float = 1f,
    val offset: ViewPoint = ViewPoint(0f, 0f),
    val mode: ZoomMode = ZoomMode.FIT,
    val coveredBottom: Float = 0f,
) {
    /** View pixels per framebuffer pixel. */
    val scale: Float get() = fitScale * zoom

    private val hasSize: Boolean get() = remoteWidth > 0 && remoteHeight > 0 && viewWidth > 0f && viewHeight > 0f

    private val fitScale: Float
        get() = if (!hasSize) 1f else min(viewWidth / remoteWidth, viewHeight / remoteHeight)

    val contentWidth: Float get() = remoteWidth * scale
    val contentHeight: Float get() = remoteHeight * scale

    /** The height not under the keyboard. */
    val visibleHeight: Float get() = (viewHeight - coveredBottom).coerceAtLeast(0f)

    /** The framebuffer is bigger than the uncovered view, so a finger can move it. */
    val isPannable: Boolean get() = contentWidth > viewWidth + 0.5f || contentHeight > visibleHeight + 0.5f

    /** The zoom at which one framebuffer pixel is one view pixel ("Actual Size"), never below fitted. */
    val actualSizeZoom: Float get() = max(1f, 1f / fitScale)

    /** The zoom at which the framebuffer covers the whole view. */
    val fillZoom: Float
        get() = if (!hasSize) 1f else max(viewWidth / remoteWidth, viewHeight / remoteHeight) / fitScale

    /** The furthest a pinch goes: [MAX_ZOOM], or further when filling or twice actual size needs it. */
    val maxZoom: Float get() = maxOf(MAX_ZOOM, fillZoom, 2 * actualSizeZoom)

    /** The framebuffer pixel under a view point, always a valid pixel. */
    fun toRemote(point: ViewPoint): RemotePoint = RemotePoint(
        ((point.x - offset.x) / scale).toInt().coerceIn(0, max(remoteWidth - 1, 0)),
        ((point.y - offset.y) / scale).toInt().coerceIn(0, max(remoteHeight - 1, 0)),
    )

    /** The view point at the centre of a framebuffer pixel. */
    fun toView(point: RemotePoint): ViewPoint = ViewPoint(offset.x + (point.x + 0.5f) * scale, offset.y + (point.y + 0.5f) * scale)

    /**
     * The view or the framebuffer changed size: the mode is applied again, and a free zoom keeps
     * the framebuffer point that was in the middle of the view in the middle.
     */
    fun resized(viewWidth: Float, viewHeight: Float, remoteWidth: Int, remoteHeight: Int): Viewport {
        val centre = if (hasSize) {
            ViewPoint((this.viewWidth / 2 - offset.x) / scale / this.remoteWidth, (this.viewHeight / 2 - offset.y) / scale / this.remoteHeight)
        } else {
            ViewPoint(0.5f, 0.5f)
        }
        val sized = copy(viewWidth = viewWidth, viewHeight = viewHeight, remoteWidth = remoteWidth, remoteHeight = remoteHeight)
        val zoom = (if (mode == ZoomMode.FREE) zoom else sized.zoomFor(mode)).coerceIn(1f, sized.maxZoom)
        val scale = sized.fitScale * zoom
        return sized.copy(
            zoom = zoom,
            offset = ViewPoint(viewWidth / 2 - centre.x * remoteWidth * scale, viewHeight / 2 - centre.y * remoteHeight * scale),
        ).clamped()
    }

    /** Zooms by [factor] keeping the framebuffer point under [focus] where it is. */
    fun zoomedBy(factor: Float, focus: ViewPoint): Viewport = zoomedTo(zoom * factor, focus)

    /** A free zoom, keeping the framebuffer point under [focus] where it is. */
    fun zoomedTo(newZoom: Float, focus: ViewPoint = centre): Viewport = scaledTo(newZoom, focus).copy(mode = ZoomMode.FREE)

    /** Switches to [mode], zooming about the middle of the view. */
    fun withMode(mode: ZoomMode): Viewport = if (mode == ZoomMode.FREE) copy(mode = mode) else scaledTo(zoomFor(mode), centre).copy(mode = mode)

    /** The mode the zoom button goes to next: fit, fill, actual size, skipping a stop that looks like the one before. */
    fun nextMode(): ZoomMode {
        val stops = listOf(ZoomMode.FIT, ZoomMode.FILL, ZoomMode.ACTUAL_SIZE)
            .fold(listOf<ZoomMode>()) { kept, mode -> if (kept.any { close(zoomFor(it), zoomFor(mode)) }) kept else kept + mode }
        val index = stops.indexOf(mode)
        return if (index < 0) ZoomMode.FIT else stops[(index + 1) % stops.size]
    }

    /**
     * A two-finger double tap: zoomed out (fitted, or filled when that is close to fitted), it
     * zooms in on [focus], to [TAP_ZOOM] or actual size if that is closer; zoomed in, it fits.
     */
    fun toggledZoom(focus: ViewPoint): Viewport =
        if (zoom > TAP_ZOOM_FROM) withMode(ZoomMode.FIT) else zoomedTo(max(TAP_ZOOM, actualSizeZoom).coerceAtMost(maxZoom), focus)

    fun pannedBy(delta: ViewPoint): Viewport = copy(offset = offset + delta).clamped()

    /**
     * [bottom] view pixels are now under the keyboard. The scale stays; the framebuffer moves as
     * little as needed so [keep] (the pointer, near where the person types) stays in view.
     */
    fun covered(bottom: Float, keep: RemotePoint, margin: Float): Viewport =
        copy(coveredBottom = bottom.coerceIn(0f, viewHeight)).clamped().let { if (bottom > 0f) it.showing(keep, margin) else it }

    /** Pans as little as needed so that [point] is at least [margin] inside the uncovered view, or in its middle. */
    fun showing(point: RemotePoint, margin: Float): Viewport {
        val view = toView(point)
        // No more than half the room: with less than two margins left, the point goes in the middle.
        val mx = min(margin, viewWidth / 2)
        val my = min(margin, visibleHeight / 2)
        var dx = 0f
        var dy = 0f
        if (view.x < mx) dx = mx - view.x else if (view.x > viewWidth - mx) dx = viewWidth - mx - view.x
        if (view.y < my) dy = my - view.y else if (view.y > visibleHeight - my) dy = visibleHeight - my - view.y
        return if (dx == 0f && dy == 0f) this else pannedBy(ViewPoint(dx, dy))
    }

    /**
     * How fast the framebuffer should move, in view pixels a second, while something is dragged
     * at [point]: non-zero only within [edgeWidth] of an edge of the uncovered view, growing to
     * [maxSpeed] at the edge, and only where there is more of the framebuffer to bring in. After
     * Marionette for iOS (`ViewportModel.edgeAutoPanVelocity`). Feed `velocity × seconds` to [pannedBy].
     */
    fun edgeAutoPanVelocity(point: ViewPoint, edgeWidth: Float, maxSpeed: Float): ViewPoint {
        if (edgeWidth <= 0f || maxSpeed <= 0f) return ViewPoint(0f, 0f)
        fun axis(position: Float, upper: Float, origin: Float, extent: Float): Float {
            if (extent <= upper + TOLERANCE) return 0f
            val nearLower = ((edgeWidth - position) / edgeWidth).coerceIn(0f, 1f)
            val nearUpper = ((position - (upper - edgeWidth)) / edgeWidth).coerceIn(0f, 1f)
            // Dragging towards the left or top edge brings in what is beyond it: the framebuffer moves forward.
            if (nearLower >= nearUpper) return if (nearLower > 0f && origin < -TOLERANCE) maxSpeed * nearLower else 0f
            return if (origin > upper - extent + TOLERANCE) -maxSpeed * nearUpper else 0f
        }
        return ViewPoint(
            axis(point.x, viewWidth, offset.x, contentWidth),
            axis(point.y, visibleHeight, offset.y, contentHeight),
        )
    }

    /** A free zoom close to fit, fill or actual size becomes that mode, so a pinch lands exactly on it. */
    fun snapped(): Viewport {
        if (mode != ZoomMode.FREE) return this
        val stop = listOf(ZoomMode.FIT, ZoomMode.FILL, ZoomMode.ACTUAL_SIZE).firstOrNull { close(zoom, zoomFor(it)) } ?: return this
        return scaledTo(zoomFor(stop), centre).copy(mode = stop)
    }

    private val centre: ViewPoint get() = ViewPoint(viewWidth / 2, viewHeight / 2)

    private fun zoomFor(mode: ZoomMode): Float = when (mode) {
        ZoomMode.FIT -> 1f
        ZoomMode.FILL -> fillZoom
        ZoomMode.ACTUAL_SIZE -> actualSizeZoom
        ZoomMode.FREE -> zoom
    }

    private fun close(a: Float, b: Float) = abs(a / b - 1f) < SNAP

    private fun scaledTo(newZoom: Float, focus: ViewPoint): Viewport {
        val target = newZoom.coerceIn(1f, maxZoom)
        val ratio = target / zoom
        val newOffset = ViewPoint(focus.x - (focus.x - offset.x) * ratio, focus.y - (focus.y - offset.y) * ratio)
        return copy(zoom = target, offset = newOffset).clamped()
    }

    /**
     * Centred along an axis where the framebuffer is smaller than the uncovered view; elsewhere no
     * gaps, and both of its edges can be brought into the uncovered view.
     */
    private fun clamped(): Viewport {
        fun axis(offset: Float, content: Float, view: Float) =
            if (content <= view) (view - content) / 2 else offset.coerceIn(view - content, 0f)
        return copy(offset = ViewPoint(axis(offset.x, contentWidth, viewWidth), axis(offset.y, contentHeight, visibleHeight)))
    }

    companion object {
        const val MAX_ZOOM = 4f

        /** How close to a zoom stop a pinch must end to snap to it, as a share of the zoom. */
        const val SNAP = 0.06f

        /** How far a two-finger double tap zooms in, at least. */
        const val TAP_ZOOM = 2.5f

        /** Above this zoom, a two-finger double tap zooms back out. */
        const val TAP_ZOOM_FROM = 1.5f

        /** Below anything visible, above floating-point noise. */
        private const val TOLERANCE = 0.005f
    }
}
