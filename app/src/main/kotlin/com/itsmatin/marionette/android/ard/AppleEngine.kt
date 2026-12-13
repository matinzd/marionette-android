// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/AppleScreenSharing/ARDEngine.swift and
// ARDSessionCore.swift, Standard mode only), Copyright © 2026 Turing Software, LLC, licensed under the Apache
// License, Version 2.0.
package com.itsmatin.marionette.android.ard

/** Where an [AppleEngine] puts the picture. Called on the thread that runs [AppleEngine.next]. */
interface AppleSink {
    /** A new framebuffer of this size, black until pixels arrive. */
    fun resize(width: Int, height: Int)

    /** Opaque ARGB pixels for a rectangle that lies inside the framebuffer. */
    fun pixels(x: Int, y: Int, width: Int, height: Int, argb: IntArray)

    /** The end of a framebuffer update: a good moment to show what changed. */
    fun updateEnded()

    /** The pointer's shape, or `null` while the Mac hides it. */
    fun cursor(shape: CursorShape?)

    /** The Mac hid its pointer, or showed it again; told apart from a shape that has not come yet. */
    fun pointerHidden(hidden: Boolean) = Unit

    fun layout(layout: DisplayLayout)

    /** The Mac's user ended the session; the connection closes next. */
    fun endedByUser()
}

/**
 * A Standard-mode session with a Mac over an established connection: pictures as zlib
 * rectangles, the display layout, cursor shapes, and input. Pure Kotlin, so the whole session
 * can be driven by a scripted Mac in tests.
 *
 * [next] runs on one reader thread. Input methods may be called from any thread; they send on
 * the caller's thread, so keep them off the main thread.
 */
class AppleEngine(
    private val session: AppleHandshake.Established,
    private val sink: AppleSink,
    private val clock: () -> Long = System::nanoTime,
    inputHoldNanos: Long = INPUT_SETTLING_NANOS,
) {
    private val sender = session.sender
    private val inflater = InflateStream()
    private val cursors = CursorCache()
    private var layout: DisplayLayout? = null
    private var width = 0
    private var height = 0
    private var cursor: CursorShape? = null
    private var pointerHidden = false

    /** Input is held until the Mac takes it, then sent in order (see [INPUT_SETTLING_NANOS]). */
    val inputOpensAt: Long = clock() + inputHoldNanos
    private val heldInput = ArrayList<ByteArray>()
    private var lastInputAt: Long? = null
    private var lastButtons = 0

    /**
     * Asks for the picture: the pixel format, the encodings, and every display, as Screen
     * Sharing.app does. Call it on the thread that runs [next], before the first [next]: it sets
     * the pixel format the parser reads with.
     */
    fun start() {
        sender.send(ClientMessage.setPixelFormat(PixelFormat.BGRX))
        session.parser.pixelFormat = PixelFormat.BGRX
        sender.send(ClientMessage.setEncodings(Encoding.standardFull))
        sender.send(ClientMessage.setDisplay(null))
    }

    /** Reads and handles one message or rectangle. Blocks; throws when the connection ends or breaks. */
    fun next() {
        val event = session.parser.next(session.reader)
        synchronized(this) { handle(event) }
    }

    /**
     * A server that sent no layout in time is taken to have one screen of its framebuffer's size.
     * Returns false when there is nothing to show: no layout, and an empty framebuffer.
     */
    @Synchronized
    fun assumeLayoutIfNoneCame(): Boolean {
        if (layout != null) return true
        val width = session.serverInit.framebufferWidth
        val height = session.serverInit.framebufferHeight
        if (width <= 0 || height <= 0) return false
        apply(DisplayLayout.single(width, height))
        return true
    }

    /** Frees the zlib stream's native memory. Call it on the reader thread once [next] is done. */
    fun close() = inflater.end()

    /** Shows one display, or all of them side by side with `null`. The next layout says it happened. */
    fun selectDisplay(id: Long?) = sender.send(ClientMessage.setDisplay(id))

    /** Stops the Mac's pushed updates while the app is in the background, or starts them again. */
    @Synchronized
    fun setSuspended(suspended: Boolean) {
        val current = layout ?: return
        if (!suspended) {
            sender.send(ClientMessage.framebufferUpdateRequest(false, 0, 0, current.framebufferWidth, current.framebufferHeight))
        }
        sender.send(ClientMessage.autoFramebufferUpdate(if (suspended) null else 0, current.framebufferWidth, current.framebufferHeight))
    }

    // region Input

    @Synchronized
    fun key(keysym: Int, isDown: Boolean) {
        val cipher = session.inputCipher
        deliver(
            if (cipher == null) {
                ClientMessage.keyEvent(keysym, isDown)
            } else {
                cipher.message(EncryptedInput.PLAIN_FLAGS, EncryptedInput.keyBlock(keysym, isDown, elapsedMicroseconds()))
            },
        )
    }

    /**
     * The pointer at a framebuffer pixel with RFB's button mask (left 1, middle 2, right 4, wheel
     * 8 to 64). Wheel buttons become scroll messages: a Mac on this revision does not read them.
     */
    @Synchronized
    fun pointer(x: Int, y: Int, rfbButtons: Int) {
        val current = layout ?: return
        val scale = current.screens.firstOrNull { it.contains(x, y) }?.serverScale ?: 1.0
        val wireX = (x.coerceIn(0, maxOf(0, width - 1)) / scale).toInt()
        val wireY = (y.coerceIn(0, maxOf(0, height - 1)) / scale).toInt()
        val pressed = rfbButtons and lastButtons.inv()
        lastButtons = rfbButtons
        val notchesY = (if (pressed and WHEEL_UP != 0) 1 else 0) - (if (pressed and WHEEL_DOWN != 0) 1 else 0)
        val notchesX = (if (pressed and WHEEL_LEFT != 0) 1 else 0) - (if (pressed and WHEEL_RIGHT != 0) 1 else 0)
        if (notchesX != 0 || notchesY != 0) {
            deliver(ClientMessage.scroll(notchesX * POINTS_PER_NOTCH, notchesY * POINTS_PER_NOTCH, wireX, wireY, continuous = false))
        }
        val mask = appleButtons(rfbButtons)
        val cipher = session.inputCipher
        deliver(
            if (cipher == null) {
                ClientMessage.pointerEvent(mask, wireX, wireY)
            } else {
                cipher.message(EncryptedInput.PLAIN_FLAGS, EncryptedInput.pointerBlock(mask, wireX, wireY, elapsedMicroseconds()))
            },
        )
    }

    /** Sends input held since the login once the Mac takes it. Returns whether any is still held. */
    @Synchronized
    fun flushHeldInput(): Boolean {
        if (clock() < inputOpensAt) return heldInput.isNotEmpty()
        heldInput.forEach(sender::send)
        heldInput.clear()
        return false
    }

    private fun deliver(message: ByteArray) {
        if (clock() < inputOpensAt) {
            heldInput += message
            return
        }
        if (heldInput.isNotEmpty()) flushHeldInput()
        sender.send(message)
    }

    private fun elapsedMicroseconds(): Long {
        val now = clock()
        val last = lastInputAt
        lastInputAt = now
        return if (last == null) 0 else ((now - last) / 1000).coerceIn(0, 0xffffffffL)
    }

    // endregion

    private fun handle(event: ServerEvent) {
        when (event) {
            is ServerEvent.Rect -> handle(event.rectangle)
            ServerEvent.UpdateEnded -> sink.updateEnded()
            is ServerEvent.Status -> when (event.code) {
                MiscStatus.POINTER_HIDDEN -> {
                    pointerHidden = true
                    sink.pointerHidden(true)
                    sink.cursor(null)
                }
                MiscStatus.POINTER_SHOWN -> {
                    pointerHidden = false
                    sink.pointerHidden(false)
                    sink.cursor(cursor)
                }
                MiscStatus.SESSION_ENDED_BY_USER -> sink.endedByUser()
            }
            else -> Unit
        }
    }

    private fun handle(rectangle: Rectangle) {
        when (val body = rectangle.body) {
            is RectangleBody.Raw -> pixels(rectangle) { bgrxToArgb(body.pixels, rectangle.width * rectangle.height) }
            is RectangleBody.Zlib -> pixels(rectangle) { count ->
                bgrxToArgb(inflater.inflate(body.deflated, count * 4), count)
            }
            is RectangleBody.Layout -> apply(body.layout)
            RectangleBody.DesktopSize -> if (layout == null && rectangle.width > 0 && rectangle.height > 0) {
                apply(DisplayLayout.single(rectangle.width, rectangle.height))
            }
            is RectangleBody.CursorImage -> {
                val shape = cursors.apply(body.cacheId, rectangle.x, rectangle.y, rectangle.width, rectangle.height, body.deflated)
                if (shape != null) {
                    cursor = shape
                    if (!pointerHidden) sink.cursor(shape)
                }
            }
            is RectangleBody.Rekey -> throw ArdException.ProtocolViolation("the server re-keyed mid-session")
            else -> Unit
        }
    }

    private inline fun pixels(rectangle: Rectangle, decode: (Int) -> IntArray) {
        if (layout == null) throw ArdException.ProtocolViolation("pixels arrived before a display layout")
        if (rectangle.width == 0 || rectangle.height == 0) return
        if (rectangle.x + rectangle.width > width || rectangle.y + rectangle.height > height) {
            throw ArdException.ProtocolViolation("a rectangle reaches outside the ${width}x$height framebuffer")
        }
        sink.pixels(rectangle.x, rectangle.y, rectangle.width, rectangle.height, decode(rectangle.width * rectangle.height))
    }

    private fun apply(newLayout: DisplayLayout) {
        val combinedTooLarge = newLayout.framebufferWidth.toLong() * newLayout.framebufferHeight * 4 > MAXIMUM_FRAMEBUFFER_BYTES
        if (combinedTooLarge && newLayout.currentScreen == null) {
            // Too many pixels for one picture on this device: show the main display alone. The
            // layout that follows says it happened.
            val main = newLayout.screens.firstOrNull { it.isMain } ?: newLayout.screens.first()
            sender.send(ClientMessage.setDisplay(main.id))
            return
        }
        if (combinedTooLarge) throw ArdException.Unsupported("the Mac's display is too large for this device")
        layout = newLayout
        if (newLayout.framebufferWidth != width || newLayout.framebufferHeight != height) {
            width = newLayout.framebufferWidth
            height = newLayout.framebufferHeight
            sink.resize(width, height)
        }
        sink.layout(newLayout)
        // A layout drops the Mac's update arming. Ask for all of the framebuffer once and arm it;
        // from then on the Mac pushes what changes.
        sender.send(ClientMessage.framebufferUpdateRequest(false, 0, 0, width, height))
        sender.send(ClientMessage.autoFramebufferUpdate(0, width, height))
    }

    companion object {
        /**
         * A Mac discards keyboard and pointer events for about two seconds after a login. Input
         * before this much time is held and sent in order once it has passed.
         */
        const val INPUT_SETTLING_NANOS = 2_600_000_000L

        /** How long to wait for a layout before going by the framebuffer's size. */
        const val LAYOUT_GRACE_MILLIS = 1_500L

        /** The largest framebuffer drawn in one picture: Android draws bitmaps of up to 100 MB. */
        const val MAXIMUM_FRAMEBUFFER_BYTES = 96L shl 20

        /** A wheel notch scrolls this many points, as a Mac's line does. */
        const val POINTS_PER_NOTCH = 10

        private const val WHEEL_UP = 8
        private const val WHEEL_DOWN = 16
        private const val WHEEL_LEFT = 32
        private const val WHEEL_RIGHT = 64

        /** RFB numbers the buttons left 1, middle 2, right 4; a Mac on this revision left 1, right 2, middle 4. */
        fun appleButtons(rfb: Int): Int =
            (rfb and 1) or (if (rfb and 4 != 0) 2 else 0) or (if (rfb and 2 != 0) 4 else 0)

        /** BGRX bytes, read as little-endian ints, are `0xXXRRGGBB`: made opaque, Android colours. */
        fun bgrxToArgb(bytes: ByteArray, count: Int): IntArray {
            if (bytes.size < count * 4) throw ArdException.ProtocolViolation("${bytes.size} bytes for $count pixels")
            val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            return IntArray(count) { buffer.get(it) or OPAQUE }
        }

        private const val OPAQUE = 0xff000000.toInt()
    }
}

private fun DisplayLayout.Screen.contains(x: Int, y: Int) =
    x >= pixelLeft && x < pixelLeft + pixelWidth && y >= pixelTop && y < pixelTop + pixelHeight
