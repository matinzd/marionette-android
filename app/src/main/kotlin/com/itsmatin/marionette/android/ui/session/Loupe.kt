package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.input.Viewport
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A magnifier above the finger while a long press in touch mode aims a right click or a drag:
 * at fit scale a Mac's targets are smaller than a finger, and the finger hides them.
 */
object Loupe {
    val RADIUS = 56.dp

    /** Between the finger and the loupe's edge, so the finger does not cover it. */
    val GAP = 36.dp

    /** How much bigger than the picture around it the loupe shows. */
    const val ZOOM = 2f

    /** The loupe never shows fewer view pixels than framebuffer pixels. */
    const val MIN_SCALE = 1f

    /** View pixels per framebuffer pixel inside the loupe, for a picture drawn at [pictureScale]. */
    fun scale(pictureScale: Float): Float = max(pictureScale * ZOOM, MIN_SCALE)

    /**
     * Where the loupe's centre goes for a finger at [finger] in a [width] × [height] box: above
     * the finger, or below it when there is no room above, and moved sideways to stay in the box.
     * A box too small for the loupe gets it in its middle along that axis.
     */
    fun centre(finger: Offset, radius: Float, gap: Float, width: Float, height: Float): Offset {
        val above = finger.y - gap - radius
        val below = finger.y + gap + radius
        // A dragging finger can leave the box (down onto the key bar, say): each side must fit whole.
        fun fits(y: Float) = y - radius >= 0f && y + radius <= height
        val y = when {
            fits(above) -> above
            fits(below) -> below
            else -> clamp(above, radius, height)
        }
        return Offset(clamp(finger.x, radius, width), y)
    }

    private fun clamp(value: Float, radius: Float, length: Float): Float =
        if (length < 2 * radius) length / 2 else value.coerceIn(radius, length - radius)
}

/**
 * Draws the loupe for a finger at [finger]: the part of [picture] under it, [Loupe.scale] times
 * bigger, in a circle, with a cross on the pixel a click would go to.
 */
fun DrawScope.drawLoupe(picture: ImageBitmap, viewport: Viewport, finger: Offset) {
    val radius = Loupe.RADIUS.toPx()
    val edge = 2.dp.toPx()
    // Placed by its outer edge (the rings outside the picture), so no ring is cut off at the box's edge.
    val outer = radius + edge
    val centre = Loupe.centre(finger, outer, Loupe.GAP.toPx() - edge, size.width, viewport.visibleHeight)
    val scale = Loupe.scale(viewport.scale)
    // The framebuffer point under the finger lands on the loupe's centre.
    val remoteX = (finger.x - viewport.offset.x) / viewport.scale
    val remoteY = (finger.y - viewport.offset.y) / viewport.scale
    val circle = Path().apply { addOval(Rect(centre, radius)) }
    clipPath(circle) {
        drawRect(Color.Black, topLeft = centre - Offset(radius, radius), size = Size(2 * radius, 2 * radius))
        drawImage(
            picture,
            dstOffset = IntOffset((centre.x - remoteX * scale).roundToInt(), (centre.y - remoteY * scale).roundToInt()),
            dstSize = IntSize((viewport.remoteWidth * scale).roundToInt(), (viewport.remoteHeight * scale).roundToInt()),
            filterQuality = FilterQuality.None,
        )
    }
    // A white ring and, just outside it with no gap, a thin dark one: seen on light and dark pictures.
    drawCircle(Color.White, radius, centre, style = Stroke(edge))
    drawCircle(Color.Black.copy(alpha = 0.4f), radius + edge * 0.75f, centre, style = Stroke(edge / 2))
    // A cross with a gap in the middle, so the pixel itself stays visible.
    val arm = 8.dp.toPx()
    val hole = 3.dp.toPx()
    for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
        val from = centre + Offset(dx * hole, dy * hole)
        val to = centre + Offset(dx * arm, dy * arm)
        drawLine(Color.White, from, to, strokeWidth = 3.dp.toPx())
        drawLine(Color.Black, from, to, strokeWidth = 1.dp.toPx())
    }
}
