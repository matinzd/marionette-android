package com.itsmatin.marionette.android.ui.session

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import com.itsmatin.marionette.android.input.PointerMapper
import com.itsmatin.marionette.android.input.TwoFingerIntent
import com.itsmatin.marionette.android.input.ViewPoint
import kotlin.math.hypot

/** One finger in a pointer event: [pressed] is false once it lifted. */
data class Touch(val id: Long, val position: Offset, val pressed: Boolean)

private enum class GesturePhase {
    PENDING, MOVING, LONG_PRESSED, TWO_PENDING, SCROLLING, ZOOMING,

    /** The finger that made the gesture lifted while another rests: nothing more until all lift. */
    ENDED,
}

/**
 * Recognises one gesture, from the first finger down to the last finger up, and turns it into
 * [SessionViewModel] calls: tap, long press (then lift or drag), one-finger move, two-finger tap,
 * two-finger scroll and pinch. Apart from Compose's pointer input so it can be tested on its own.
 */
class TouchGestures(
    private val viewModel: SessionViewModel,
    private val slop: Float,
    private val minFling: Float,
    private val maxFling: Float,
    /** How close a second two-finger tap must land to make a double tap. */
    private val doubleTapSlop: Float,
    private val onLongPress: () -> Unit,
    /** How close to an edge a held drag makes the picture follow, in view pixels. */
    private val autoPanEdge: Float = 132f,
    /** How fast the picture follows at the very edge, in view pixels a second. */
    private val autoPanSpeed: Float = 2700f,
) {
    private var phase = GesturePhase.PENDING
    private var firstId = 0L
    private var firstPosition = Offset.Zero
    private var last = Offset.Zero
    private var twoStart = Offset.Zero
    private var twoLast = Offset.Zero
    private var spanStart = 0f
    private var spanLast = 0f
    private var twoStartTime = 0L

    /** The fingers the two-finger values above were measured with. */
    private var twoIds = emptySet<Long>()

    /** Where each finger was when two touched; one that moves past the slop spoils the tap. */
    private val twoLanded = mutableMapOf<Long, Offset>()
    private var twoTap = true
    private var dragging = false
    private val velocity = VelocityTracker()

    /** A drag holds the button near an edge of a zoomed picture: [tick] moves the picture each frame. */
    val autoPans: Boolean
        get() = phase == GesturePhase.LONG_PRESSED && dragging &&
            viewModel.autoPanVelocity(last.view(), autoPanEdge, autoPanSpeed) != ViewPoint(0f, 0f)

    /** One frame of edge auto-pan, [seconds] after the last; false once it has stopped. */
    fun tick(seconds: Float): Boolean =
        phase == GesturePhase.LONG_PRESSED && dragging && viewModel.autoPan(last.view(), seconds, autoPanEdge, autoPanSpeed)

    /** Until this is false, the gesture becomes a long press if no event comes in time. */
    val waitsForLongPress: Boolean get() = phase == GesturePhase.PENDING

    /** Set when the gesture ended with a pan fast enough to carry on: the speed in pixels per second. */
    var fling: Offset? = null
        private set

    fun down(touch: Touch, time: Long) {
        firstId = touch.id
        firstPosition = touch.position
        last = touch.position
        velocity.addPosition(time, touch.position)
    }

    /** The finger rested for the long-press timeout without moving. */
    fun longPress() {
        phase = GesturePhase.LONG_PRESSED
        // Felt, since lifting now right-clicks and moving drags; not when nothing can be clicked.
        if (viewModel.takesTouch) onLongPress()
        viewModel.gesture { longPress(last.view()) }
        viewModel.loupe(last.view())
    }

    /** The system took the touch away (Android's ACTION_CANCEL, or the screen went away). */
    fun cancel() {
        // Nothing is clicked and nothing carries on; a held button is let go where it is.
        viewModel.loupe(null)
        if (phase == GesturePhase.ZOOMING) viewModel.zoomEnded() else viewModel.gesture { cancel() }
    }

    /** A pointer event; true when the last finger lifted and the gesture is over. */
    fun event(touches: List<Touch>, time: Long): Boolean {
        val pressed = touches.filter { it.pressed }
        if (pressed.isEmpty()) {
            viewModel.loupe(null)
            when (phase) {
                GesturePhase.PENDING -> viewModel.gesture { tap(last.view()) }
                GesturePhase.MOVING, GesturePhase.LONG_PRESSED -> {
                    viewModel.gesture { release() }
                    // A pan of a zoomed picture carries on and slows down, stopping at its edges.
                    val speed = velocity.calculateVelocity(Velocity(maxFling, maxFling))
                    if (phase == GesturePhase.MOVING && hypot(speed.x, speed.y) > minFling && viewModel.canPan()) {
                        fling = Offset(speed.x, speed.y)
                    }
                }
                GesturePhase.TWO_PENDING ->
                    if (twoTap && time - twoStartTime < TWO_FINGER_TAP_MS) viewModel.twoFingerTap(twoLast.view(), doubleTapSlop)
                GesturePhase.SCROLLING -> viewModel.gesture { scrollEnded(); PointerMapper.Output(emptyList()) }
                GesturePhase.ZOOMING -> viewModel.zoomEnded()
                GesturePhase.ENDED -> Unit
            }
            return true
        }
        if (pressed.size >= 2 && (phase == GesturePhase.PENDING || phase == GesturePhase.MOVING)) {
            // A finger that was already moving makes no tap: it is a brushed second finger.
            twoTap = phase == GesturePhase.PENDING
            if (phase == GesturePhase.MOVING) viewModel.gesture { release() }
            phase = GesturePhase.TWO_PENDING
            anchor(pressed)
            twoStartTime = time
            return false
        }
        when (phase) {
            GesturePhase.ENDED -> Unit
            GesturePhase.PENDING, GesturePhase.MOVING, GesturePhase.LONG_PRESSED -> {
                val finger = pressed.firstOrNull { it.id == firstId }
                if (finger == null) {
                    // The finger lifted while another (a brushed thumb) rests: the drag or the
                    // right click ends now, and the loupe and the edge auto-pan with it.
                    viewModel.loupe(null)
                    if (phase != GesturePhase.PENDING) viewModel.gesture { release() }
                    dragging = false
                    phase = GesturePhase.ENDED
                    return false
                }
                val position = finger.position
                // A resting finger always jitters: a long press becomes a drag only past the slop.
                val beyondSlop = (position - firstPosition).getDistance() > slop
                if (phase == GesturePhase.PENDING) {
                    if (!beyondSlop) return false
                    phase = GesturePhase.MOVING
                } else if (phase == GesturePhase.LONG_PRESSED && !dragging) {
                    if (!beyondSlop) return false
                    dragging = true
                }
                velocity.addPosition(time, position)
                val delta = position - last
                last = position
                viewModel.gesture { drag(position.view(), delta.view()) }
                if (phase == GesturePhase.LONG_PRESSED) viewModel.loupe(position.view())
            }
            GesturePhase.TWO_PENDING, GesturePhase.SCROLLING, GesturePhase.ZOOMING -> {
                if (phase == GesturePhase.TWO_PENDING) {
                    for (finger in pressed) {
                        val landed = twoLanded.getOrPut(finger.id) { finger.position }
                        if ((finger.position - landed).getDistance() > slop) twoTap = false
                    }
                }
                if (pressed.size < 2) return false
                // A finger lifted and another landed, or a third joined: measure again from here
                // rather than jump by the difference.
                if (pressed.map { it.id }.toSet() != twoIds) {
                    anchor(pressed)
                    return false
                }
                val points = pressed.map { it.position }
                val center = centroid(points)
                val spread = span(points, center)
                val before = phase
                val intent = when (phase) {
                    GesturePhase.SCROLLING -> TwoFingerIntent.SCROLL
                    GesturePhase.ZOOMING -> TwoFingerIntent.ZOOM
                    else -> TwoFingerIntent.UNDECIDED
                }.next(spanStart, spread, (center - twoStart).getDistance(), slop)
                phase = when (intent) {
                    TwoFingerIntent.UNDECIDED -> GesturePhase.TWO_PENDING
                    TwoFingerIntent.SCROLL -> GesturePhase.SCROLLING
                    TwoFingerIntent.ZOOM -> GesturePhase.ZOOMING
                }
                if (before == GesturePhase.SCROLLING && phase == GesturePhase.ZOOMING) {
                    viewModel.gesture { scrollEnded(); PointerMapper.Output(emptyList()) }
                }
                when (phase) {
                    GesturePhase.SCROLLING -> {
                        val delta = center - twoLast
                        viewModel.gesture { scroll(center.view(), delta.view()) }
                    }
                    GesturePhase.ZOOMING -> {
                        // From where the fingers landed on the first step, so the picture stays under them.
                        val from = if (before == GesturePhase.TWO_PENDING) twoStart else twoLast
                        val fromSpread = if (before == GesturePhase.TWO_PENDING) spanStart else spanLast
                        if (fromSpread > 0f) viewModel.zoom(spread / fromSpread, from.view(), (center - from).view())
                    }
                    else -> Unit
                }
                twoLast = center
                spanLast = spread
            }
        }
        return false
    }

    private fun anchor(pressed: List<Touch>) {
        val points = pressed.map { it.position }
        twoStart = centroid(points)
        twoLast = twoStart
        spanStart = span(points, twoStart)
        spanLast = spanStart
        twoIds = pressed.map { it.id }.toSet()
        for (finger in pressed) twoLanded.getOrPut(finger.id) { finger.position }
    }

    companion object {
        const val TWO_FINGER_TAP_MS = 300L
    }
}

/** Carries a pan on at [speed] pixels per second, slowing down, until it stops or reaches the picture's edges. */
suspend fun fling(viewModel: SessionViewModel, speed: Offset) {
    var previous = Offset.Zero
    AnimationState(Offset.VectorConverter, Offset.Zero, speed).animateDecay(exponentialDecay()) {
        val step = value - previous
        previous = value
        // The first frame has not moved yet: only a step that moves nothing is the edge.
        if (step != Offset.Zero && !viewModel.pan(step.view())) cancelAnimation()
    }
}

private fun Offset.view() = ViewPoint(x, y)

private fun centroid(points: List<Offset>): Offset =
    Offset(points.sumOf { it.x.toDouble() }.toFloat() / points.size, points.sumOf { it.y.toDouble() }.toFloat() / points.size)

private fun span(points: List<Offset>, center: Offset): Float =
    points.map { hypot(it.x - center.x, it.y - center.y) }.average().toFloat()
