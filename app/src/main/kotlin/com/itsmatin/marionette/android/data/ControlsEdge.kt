package com.itsmatin.marionette.android.data

/** Where the session's control strip sits. Raw values are stored under `session.controlsEdge`. */
enum class ControlsEdge(val raw: String) {
    /** In the letterbox: at the side when the picture is narrower than the view, else at the bottom. */
    AUTO("auto"),
    BOTTOM("bottom"),
    TOP("top"),
    LEFT("left"),
    RIGHT("right"),
    ;

    /** A column at a side rather than a row. */
    val isVertical: Boolean get() = this == LEFT || this == RIGHT

    /**
     * The edge to use in a [viewWidth]×[viewHeight] view showing a [remoteWidth]×[remoteHeight]
     * framebuffer. With the system keyboard up, the strip is a row over the keyboard, which takes
     * the whole width.
     */
    fun resolve(viewWidth: Float, viewHeight: Float, remoteWidth: Int, remoteHeight: Int, keyboardUp: Boolean): ControlsEdge = when {
        keyboardUp -> BOTTOM
        this != AUTO -> this
        remoteWidth <= 0 || remoteHeight <= 0 -> BOTTOM
        // The view is wider than the picture, so a fitted picture leaves bars at the sides.
        viewWidth * remoteHeight > viewHeight * remoteWidth -> RIGHT
        else -> BOTTOM
    }

    companion object {
        fun of(raw: String?): ControlsEdge = entries.firstOrNull { it.raw == raw } ?: AUTO

        /** The edge closest to where a dragged strip was let go. */
        fun nearest(x: Float, y: Float, width: Float, height: Float): ControlsEdge =
            listOf(LEFT to x, RIGHT to width - x, TOP to y, BOTTOM to height - y).minBy { it.second }.first
    }
}
