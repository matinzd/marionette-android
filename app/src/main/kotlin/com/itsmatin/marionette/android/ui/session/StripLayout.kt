package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Rect
import androidx.window.core.layout.WindowSizeClass
import com.itsmatin.marionette.android.data.ControlsEdge

/**
 * Buttons get labels from Material's expanded width (840dp) up, on a window at least of medium
 * height (480dp): a tablet or an open foldable, not a phone on its side, where the taller strip
 * would take room the picture needs.
 */
fun stripLabels(sizeClass: WindowSizeClass): Boolean =
    sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) &&
        sizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)

/**
 * Where along [edge] of a [width]×[height] box the strip is centred, as start and end in the
 * box's pixels: all of it, or, when a fold or hinge would cross the strip, the part after the
 * fold (right of a vertical one, below a horizontal one), as the iOS app keeps the strip on one
 * half. [hinges] are in the box's pixels.
 */
fun stripSpan(edge: ControlsEdge, width: Float, height: Float, hinges: List<Rect>): Pair<Float, Float> {
    val across = edge.isVertical
    val length = if (across) height else width
    // A fold crosses a bottom or top strip when it runs from top to bottom, and a side strip
    // when it runs from side to side.
    val fold = hinges.firstOrNull { hinge ->
        if (across) hinge.width > hinge.height && hinge.top > 0f && hinge.bottom < height
        else hinge.height > hinge.width && hinge.left > 0f && hinge.right < width
    } ?: return 0f to length
    return (if (across) fold.bottom else fold.right) to length
}
