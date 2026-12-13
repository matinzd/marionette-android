// Behaviour follows Marionette for iOS (Packages/RemoteDesktopInteraction/Sources/RemoteDesktopInteraction/GestureEngine.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.input

import com.itsmatin.marionette.android.vnc.PointerButtons
import com.itsmatin.marionette.android.vnc.RemoteInput
import kotlin.math.abs
import kotlin.math.roundToInt

enum class InputMode {
    /** The finger is the pointer: a tap clicks where it lands. */
    TOUCH,

    /** The screen is a trackpad: a finger moves the pointer relatively, a tap clicks where it is. */
    TRACKPAD,
}

/**
 * Turns recognised touch gestures into RFB pointer events and viewport changes.
 *
 * - Tap: a left click (touch: where the finger is; trackpad: where the pointer is).
 * - Long press: lifted without moving, a right click; moved, a left-button drag.
 * - One finger moving: touch pans a zoomed framebuffer (or hovers the pointer when it fits);
 *   trackpad moves the pointer.
 * - Two-finger tap: a right click. Two fingers moving: wheel scrolling. Pinch: local zoom.
 *
 * Every press is followed by a release, so the server never keeps a button down after a gesture.
 */
class PointerMapper(var viewport: Viewport) {
    var mode = InputMode.TOUCH
    var naturalScrolling = true

    /** Trackpad pointer speed, 0.5 to 2. */
    var pointerSpeed = 1f

    /** Where the server's pointer is. */
    var pointer = RemotePoint(viewport.remoteWidth / 2, viewport.remoteHeight / 2)
        private set

    /** Puts the pointer in the middle of the remote screen. */
    fun centrePointer() {
        pointer = RemotePoint(viewport.remoteWidth / 2, viewport.remoteHeight / 2)
    }

    /** The buttons held down on the server. */
    var buttons = 0
        private set

    private var longPressAt: RemotePoint? = null
    private var dragging = false
    private var scrollX = 0f
    private var scrollY = 0f
    private var trackpadRemainder = ViewPoint(0f, 0f)

    /** What a gesture step produced. [clicked]: a click or drag finished, so one-shot modifiers go. */
    data class Output(val events: List<RemoteInput.Pointer>, val clicked: Boolean = false)

    fun tap(at: ViewPoint): Output = click(target(at), PointerButtons.LEFT)

    fun twoFingerTap(at: ViewPoint): Output = rightClick(target(at))

    fun rightClick(point: RemotePoint): Output = click(point, PointerButtons.RIGHT)

    /** A finger rested without moving. Nothing is pressed yet: lifting it right-clicks, moving it drags. */
    fun longPress(at: ViewPoint): Output {
        val point = target(at)
        longPressAt = point
        return Output(listOf(move(point)))
    }

    /** One finger moved by [delta] to [at]. */
    fun drag(at: ViewPoint, delta: ViewPoint): Output {
        val start = longPressAt
        if (start != null && !dragging) {
            dragging = true
            buttons = PointerButtons.LEFT
            val press = RemoteInput.Pointer(start.x, start.y, buttons)
            return Output(listOf(press) + dragTo(at, delta))
        }
        if (dragging) return Output(dragTo(at, delta))
        return when (mode) {
            InputMode.TOUCH ->
                if (viewport.isPannable) {
                    viewport = viewport.pannedBy(delta)
                    Output(emptyList())
                } else {
                    Output(listOf(move(viewport.toRemote(at))))
                }
            InputMode.TRACKPAD -> Output(listOf(move(trackpadStep(delta))))
        }
    }

    /** The finger lifted after [longPress] or [drag]. */
    fun release(): Output {
        val start = longPressAt
        longPressAt = null
        trackpadRemainder = ViewPoint(0f, 0f)
        return when {
            dragging -> {
                dragging = false
                buttons = 0
                Output(listOf(RemoteInput.Pointer(pointer.x, pointer.y, 0)), clicked = true)
            }
            start != null -> click(start, PointerButtons.RIGHT)
            else -> Output(emptyList())
        }
    }

    /**
     * Two fingers moved by [delta] view pixels: wheel clicks, one per [SCROLL_STEP] pixels. With
     * natural scrolling, fingers moving down move the content down (wheel up).
     */
    fun scroll(at: ViewPoint, delta: ViewPoint): Output {
        val sign = if (naturalScrolling) 1 else -1
        scrollX += delta.x * sign
        scrollY += delta.y * sign
        val events = mutableListOf<RemoteInput.Pointer>()
        if (mode == InputMode.TOUCH && (abs(scrollX) >= SCROLL_STEP || abs(scrollY) >= SCROLL_STEP)) {
            // Scrolling goes to what is under the pointer, so put the pointer under the fingers.
            val under = viewport.toRemote(at)
            if (under != pointer) events += move(under)
        }
        while (abs(scrollY) >= SCROLL_STEP) {
            val up = scrollY > 0
            events += wheel(if (up) PointerButtons.WHEEL_UP else PointerButtons.WHEEL_DOWN)
            scrollY -= if (up) SCROLL_STEP else -SCROLL_STEP
        }
        while (abs(scrollX) >= SCROLL_STEP) {
            val left = scrollX > 0
            events += wheel(if (left) PointerButtons.WHEEL_LEFT else PointerButtons.WHEEL_RIGHT)
            scrollX -= if (left) SCROLL_STEP else -SCROLL_STEP
        }
        return Output(events)
    }

    fun scrollEnded() {
        scrollX = 0f
        scrollY = 0f
    }

    /** A pinch step: zooms the local view only about [focus], then follows the fingers by [pan]. */
    fun zoom(factor: Float, focus: ViewPoint, pan: ViewPoint = ViewPoint(0f, 0f)) {
        viewport = viewport.zoomedBy(factor, focus).pannedBy(pan)
    }

    /** The pinch ended: a zoom close to fitted snaps to it. */
    fun zoomEnded() {
        viewport = viewport.snapped()
    }

    /** Lets go of every button, for example when the session screen loses the gesture. */
    fun cancel(): Output {
        longPressAt = null
        dragging = false
        scrollEnded()
        if (buttons == 0) return Output(emptyList())
        buttons = 0
        return Output(listOf(RemoteInput.Pointer(pointer.x, pointer.y, 0)))
    }

    /** The framebuffer pixel a touch at [at] is for: under the finger, or the trackpad pointer. */
    fun target(at: ViewPoint): RemotePoint = if (mode == InputMode.TOUCH) viewport.toRemote(at) else pointer

    private fun click(point: RemotePoint, button: Int): Output = Output(
        listOf(move(point), RemoteInput.Pointer(point.x, point.y, button), RemoteInput.Pointer(point.x, point.y, 0)),
        clicked = true,
    )

    private fun dragTo(at: ViewPoint, delta: ViewPoint): List<RemoteInput.Pointer> {
        val next = if (mode == InputMode.TOUCH) viewport.toRemote(at) else trackpadStep(delta)
        return listOf(move(next))
    }

    private fun wheel(button: Int): List<RemoteInput.Pointer> = listOf(
        RemoteInput.Pointer(pointer.x, pointer.y, buttons or button),
        RemoteInput.Pointer(pointer.x, pointer.y, buttons),
    )

    /** The trackpad pointer after a finger moved by [delta]; a zoomed view follows it. */
    private fun trackpadStep(delta: ViewPoint): RemotePoint {
        // Moves of less than a framebuffer pixel add up rather than get lost.
        val exactX = delta.x * pointerSpeed / viewport.scale + trackpadRemainder.x
        val exactY = delta.y * pointerSpeed / viewport.scale + trackpadRemainder.y
        val stepX = exactX.roundToInt()
        val stepY = exactY.roundToInt()
        trackpadRemainder = ViewPoint(exactX - stepX, exactY - stepY)
        val next = RemotePoint(
            (pointer.x + stepX).coerceIn(0, maxOf(viewport.remoteWidth - 1, 0)),
            (pointer.y + stepY).coerceIn(0, maxOf(viewport.remoteHeight - 1, 0)),
        )
        viewport = viewport.showing(next, FOLLOW_MARGIN)
        return next
    }

    private fun move(point: RemotePoint): RemoteInput.Pointer {
        pointer = point
        return RemoteInput.Pointer(point.x, point.y, buttons)
    }

    companion object {
        /** View pixels of two-finger travel per wheel click. */
        const val SCROLL_STEP = 40f

        /** How close to the view's edge the trackpad pointer may come before the view follows. */
        const val FOLLOW_MARGIN = 48f
    }
}
