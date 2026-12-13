package com.itsmatin.marionette.android.input

import kotlin.math.abs

/** What two fingers on the screen do: not known yet, scroll the remote computer, or zoom the view. */
enum class TwoFingerIntent {
    UNDECIDED,
    SCROLL,
    ZOOM,
    ;

    /**
     * The intent after the fingers moved. [spreadStart] and [spread] are the fingers' mean distance
     * from their centre when they landed and now; [travel] is how far the centre moved; [slop] is
     * the touch slop. All are in view pixels.
     *
     * Real pinches drift, so a pinch is a change of spread that is large compared with the travel,
     * not a change of spread that comes before the travel passes the slop. A scroll can still turn
     * into a zoom when the spread changes a lot, and by more than the slop; a zoom stays a zoom.
     */
    fun next(spreadStart: Float, spread: Float, travel: Float, slop: Float): TwoFingerIntent {
        val change = abs(spread - spreadStart)
        return when (this) {
            ZOOM -> ZOOM
            SCROLL -> if (change > slop && spreadStart > 0f && change / spreadStart > SCROLL_TO_ZOOM) ZOOM else SCROLL
            UNDECIDED -> when {
                change > slop && change >= travel * PINCH_TRAVEL_RATIO -> ZOOM
                travel > slop -> SCROLL
                else -> UNDECIDED
            }
        }
    }

    companion object {
        /** A spread change of at least half the travel makes a pinch. */
        const val PINCH_TRAVEL_RATIO = 0.5f

        /** A scroll whose spread changed by more than this share becomes a zoom. */
        const val SCROLL_TO_ZOOM = 0.3f
    }
}
