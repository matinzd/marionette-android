package com.itsmatin.marionette.android.input

import kotlin.math.max
import kotlin.math.min

/** A point in view pixels, or a distance between two. */
data class ViewPoint(val x: Float, val y: Float) {
    operator fun plus(other: ViewPoint) = ViewPoint(x + other.x, y + other.y)
    operator fun minus(other: ViewPoint) = ViewPoint(x - other.x, y - other.y)
}

/** A framebuffer pixel. */
data class RemotePoint(val x: Int, val y: Int)

/**
 * How the remote framebuffer sits in the view: fitted and centred at [zoom] 1, bigger when zoomed
 * in, and never smaller than fitted. [offset] is where the framebuffer's top-left corner is.
 * Immutable; every change returns a new viewport with the offset clamped.
 */
data class Viewport(
    val viewWidth: Float,
    val viewHeight: Float,
    val remoteWidth: Int,
    val remoteHeight: Int,
    val zoom: Float = 1f,
    val offset: ViewPoint = ViewPoint(0f, 0f),
) {
    /** View pixels per framebuffer pixel. */
    val scale: Float get() = fitScale * zoom

    private val fitScale: Float
        get() = if (remoteWidth <= 0 || remoteHeight <= 0) 1f else min(viewWidth / remoteWidth, viewHeight / remoteHeight)

    val contentWidth: Float get() = remoteWidth * scale
    val contentHeight: Float get() = remoteHeight * scale

    /** The framebuffer is bigger than the view, so a finger can move it. */
    val isPannable: Boolean get() = contentWidth > viewWidth + 0.5f || contentHeight > viewHeight + 0.5f

    /** The zoom at which one framebuffer pixel is one view pixel ("Actual Size"). */
    val actualSizeZoom: Float get() = max(1f, 1f / fitScale)

    /** The framebuffer pixel under a view point, always a valid pixel. */
    fun toRemote(point: ViewPoint): RemotePoint = RemotePoint(
        ((point.x - offset.x) / scale).toInt().coerceIn(0, max(remoteWidth - 1, 0)),
        ((point.y - offset.y) / scale).toInt().coerceIn(0, max(remoteHeight - 1, 0)),
    )

    /** The view point at the centre of a framebuffer pixel. */
    fun toView(point: RemotePoint): ViewPoint = ViewPoint(offset.x + (point.x + 0.5f) * scale, offset.y + (point.y + 0.5f) * scale)

    fun resized(viewWidth: Float, viewHeight: Float, remoteWidth: Int, remoteHeight: Int): Viewport =
        copy(viewWidth = viewWidth, viewHeight = viewHeight, remoteWidth = remoteWidth, remoteHeight = remoteHeight).clamped()

    /** Zooms by [factor] keeping the framebuffer point under [focus] where it is. */
    fun zoomedBy(factor: Float, focus: ViewPoint): Viewport = zoomedTo(zoom * factor, focus)

    fun zoomedTo(newZoom: Float, focus: ViewPoint = ViewPoint(viewWidth / 2, viewHeight / 2)): Viewport {
        val target = newZoom.coerceIn(1f, max(MAX_ZOOM, actualSizeZoom))
        val ratio = target / zoom
        val newOffset = ViewPoint(focus.x - (focus.x - offset.x) * ratio, focus.y - (focus.y - offset.y) * ratio)
        return copy(zoom = target, offset = newOffset).clamped()
    }

    fun pannedBy(delta: ViewPoint): Viewport = copy(offset = offset + delta).clamped()

    /** Pans as little as needed so that [point] is at least [margin] inside the view. */
    fun showing(point: RemotePoint, margin: Float): Viewport {
        val view = toView(point)
        var dx = 0f
        var dy = 0f
        if (view.x < margin) dx = margin - view.x else if (view.x > viewWidth - margin) dx = viewWidth - margin - view.x
        if (view.y < margin) dy = margin - view.y else if (view.y > viewHeight - margin) dy = viewHeight - margin - view.y
        return if (dx == 0f && dy == 0f) this else pannedBy(ViewPoint(dx, dy))
    }

    /** A zoom within [SNAP] of fitted becomes fitted, so a pinch back out lands exactly on it. */
    fun snapped(): Viewport = if (zoom != 1f && zoom < 1f + SNAP) zoomedTo(1f) else this

    /** Centred along an axis where the framebuffer is smaller than the view; no gaps elsewhere. */
    private fun clamped(): Viewport {
        fun axis(offset: Float, content: Float, view: Float) =
            if (content <= view) (view - content) / 2 else offset.coerceIn(view - content, 0f)
        return copy(offset = ViewPoint(axis(offset.x, contentWidth, viewWidth), axis(offset.y, contentHeight, viewHeight)))
    }

    companion object {
        const val MAX_ZOOM = 4f

        /** How close to a zoom stop a pinch must end to snap to it, as a share of the zoom. */
        const val SNAP = 0.06f
    }
}
