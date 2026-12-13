// Ported from Marionette for iOS (Packages/AppleScreenSharing/Sources/ARDProtocol/DisplayLayout.swift,
// CursorCache.swift and Compression.swift), Copyright © 2026 Turing Software, LLC, licensed under the
// Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.roundToInt

/**
 * Which screens a Mac has, which it is sending, and at what size. Sent whenever that changes,
 * including at every login, lock and user switch. It is authoritative: a display selection or
 * resize has happened only when a layout says so.
 */
data class DisplayLayout(
    val version: Int,
    val desktopPointWidth: Int,
    val desktopPointHeight: Int,
    /** The framebuffer being sent, in pixels. Changes with the selection. */
    val framebufferWidth: Int,
    val framebufferHeight: Int,
    /** The screen being sent, or `null` for all of them combined. */
    val currentScreen: Long?,
    val flags: Long,
    val screens: List<Screen>,
) {
    data class Screen(
        val id: Long,
        /** Native density, 1 or 2. Derived from the bounds when the Mac states none. */
        val density: Double,
        val serverScale: Double,
        val pointLeft: Int,
        val pointTop: Int,
        val pointWidth: Int,
        val pointHeight: Int,
        /** Where this screen sits in what is being sent. */
        val pixelLeft: Int,
        val pixelTop: Int,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val flags: Long,
    ) {
        val isMain: Boolean get() = flags and SCREEN_MAIN != 0L
    }

    companion object {
        const val ON_VIRTUAL_DISPLAY = 0x01L
        const val CURTAIN = 0x02L
        const val ON_CONSOLE = 0x04L
        const val LOCK_SCREEN = 0x08L
        const val LOGIN_WINDOW = 0x10L

        const val SCREEN_MAIN = 0x01L
        const val SCREEN_IN_MIRROR_SET = 0x02L
        const val SCREEN_DYNAMIC_VIRTUAL = 0x04L

        private const val HEADER_LENGTH = 0x14
        private const val RECORD_LENGTH = 0x38
        private const val MAXIMUM_SCREENS = 25

        /** The most pixels a framebuffer may have: 64 M. The fields allow 65535 × 65535. */
        const val MAXIMUM_FRAMEBUFFER_PIXELS = 1L shl 26

        /**
         * The session flags. Some macOS releases wrote them little-endian; every defined flag is in
         * the low byte, so a big-endian reading with bits only above it is taken as the other order.
         */
        internal fun plausibleFlags(raw: Long): Long {
            val swapped = Integer.reverseBytes(raw.toInt()).toLong() and 0xffffffffL
            return if (raw and 0xff.inv().toLong() != 0L && swapped and 0xff.inv().toLong() == 0L) swapped else raw
        }

        /** One screen filling a framebuffer of this size: a server that sends no layout of its own. */
        fun single(width: Int, height: Int) = DisplayLayout(
            0, width, height, width, height, null, 0,
            listOf(Screen(0, 1.0, 1.0, 0, 0, width, height, 0, 0, width, height, SCREEN_MAIN)),
        )

        /** Parses what follows the `u16` length that leads the rectangle body. */
        fun parse(reader: ArrayReader): DisplayLayout {
            if (reader.remaining < HEADER_LENGTH) throw MalformedException("display layout of ${reader.remaining} bytes")
            val version = reader.u16()
            val desktopWidth = reader.u16()
            val desktopHeight = reader.u16()
            val framebufferWidth = reader.u16()
            val framebufferHeight = reader.u16()
            val current = reader.u32()
            val flags = plausibleFlags(reader.u32())
            val count = reader.u16()
            if (count !in 1..MAXIMUM_SCREENS) throw MalformedException("display layout lists $count screens")
            if (reader.remaining < count * RECORD_LENGTH) {
                throw MalformedException("display layout lists $count screens in ${reader.remaining} bytes")
            }
            if (framebufferWidth <= 0 || framebufferHeight <= 0 ||
                framebufferWidth.toLong() * framebufferHeight > MAXIMUM_FRAMEBUFFER_PIXELS
            ) {
                throw MalformedException("display layout gives a ${framebufferWidth}x$framebufferHeight framebuffer")
            }
            val screens = mutableListOf<Screen>()
            val mirrorOrigins = mutableSetOf<Pair<Int, Int>>()
            repeat(count) {
                val record = reader.sub(RECORD_LENGTH)
                val statedDensity = record.f64()
                var serverScale = record.f64()
                val id = record.u32()
                // Edges (top, left, bottom, right), signed: a screen left of the main one is negative.
                val pTop = record.i16()
                val pLeft = record.i16()
                val pBottom = record.i16()
                val pRight = record.i16()
                val xTop = record.i16()
                val xLeft = record.i16()
                val xBottom = record.i16()
                val xRight = record.i16()
                val screenFlags = record.u32()
                val pointWidth = pRight - pLeft
                val pointHeight = pBottom - pTop
                val pixelWidth = xRight - xLeft
                val pixelHeight = xBottom - xTop
                // One unusable record must not cost the whole layout: one arrives at every login.
                if (pointWidth <= 0 || pointHeight <= 0 || pixelWidth <= 0 || pixelHeight <= 0) return@repeat
                // Members of a mirror set show the same picture; keep the first.
                if (screenFlags and SCREEN_IN_MIRROR_SET != 0L && !mirrorOrigins.add(pLeft to pTop)) return@repeat
                if (!(serverScale.isFinite() && serverScale > 0 && serverScale <= 1)) serverScale = 1.0
                var density = statedDensity
                if (!(density.isFinite() && density >= 1 && density <= 4)) {
                    // The Mac writes 0 when it cannot look the mode up; the bounds still say.
                    density = (pixelWidth.toDouble() / pointWidth / serverScale).roundToInt().toDouble()
                    if (density < 1 || density > 4) return@repeat
                }
                screens += Screen(
                    id, density, serverScale, pLeft, pTop, pointWidth, pointHeight,
                    xLeft, xTop, pixelWidth, pixelHeight, screenFlags,
                )
            }
            if (screens.isEmpty()) throw MalformedException("display layout lists no usable screen")
            return DisplayLayout(
                version, desktopWidth, desktopHeight, framebufferWidth, framebufferHeight,
                if (current == 0xffffffffL) null else current, flags, screens,
            )
        }
    }
}

/**
 * The session's zlib stream. A Mac compresses every zlib rectangle into one deflate stream with
 * a sync flush after each, so one inflater lives as long as the session.
 */
class InflateStream {
    private val inflater = Inflater()

    /** Inflates the next chunk, which must give exactly [expected] bytes. */
    fun inflate(chunk: ByteArray, expected: Int): ByteArray {
        val output = ByteArray(expected)
        val written = run(inflater, chunk, output)
        if (written != expected) throw MalformedException("zlib rectangle gave $written bytes, not $expected")
        return output
    }

    fun end() = inflater.end()

    companion object {
        /** Inflates a whole stream of its own, up to [limit] bytes; more is refused. */
        fun inflateWhole(data: ByteArray, limit: Int): ByteArray {
            val inflater = Inflater()
            try {
                val output = ByteArray(limit)
                return output.copyOf(run(inflater, data, output))
            } finally {
                inflater.end()
            }
        }

        /**
         * Consumes all of [input]: a sync flush ends in an empty block that gives no output, and
         * bytes left in the inflater would be lost when the next chunk is set. More output than
         * [output] holds is an error.
         */
        private fun run(inflater: Inflater, input: ByteArray, output: ByteArray): Int {
            inflater.setInput(input)
            var written = 0
            val spare = ByteArray(1)
            try {
                while (!inflater.needsInput() && !inflater.finished() && !inflater.needsDictionary()) {
                    if (written < output.size) {
                        written += inflater.inflate(output, written, output.size - written)
                    } else if (inflater.inflate(spare) > 0) {
                        throw MalformedException("zlib data inflates past ${output.size} bytes")
                    }
                }
            } catch (error: DataFormatException) {
                throw MalformedException("corrupt zlib data: ${error.message}")
            }
            if (inflater.needsDictionary()) throw MalformedException("zlib data needs a dictionary")
            return written
        }
    }
}

/** A cursor shape: straight (not premultiplied) ARGB colours, as `Bitmap.createBitmap` takes them. */
class CursorShape(val serial: Long, val width: Int, val height: Int, val hotspotX: Int, val hotspotY: Int, val argb: IntArray)

/**
 * A Mac's cursor shapes, which arrive as a cache: each shape is sent once with pixels and then
 * re-selected by id whenever the pointer changes back to it.
 */
class CursorCache {
    private val shapes = LinkedHashMap<Long, CursorShape>(16, 0.75f, true)
    private var storedPixels = 0L
    private var decoded = 0L

    /**
     * Applies a cursor rectangle: the header's position is the hotspot and its size the shape's.
     * Returns the shape now showing, or `null` to keep the one there is.
     */
    fun apply(cacheId: Long, hotspotX: Int, hotspotY: Int, width: Int, height: Int, deflated: ByteArray): CursorShape? {
        if (deflated.isEmpty()) return shapes[cacheId]
        if (width !in 1..MAXIMUM_EDGE || height !in 1..MAXIMUM_EDGE) return null
        val count = width * height
        // Its own zlib stream: BGRX pixels, then a separate plane of alpha.
        val raw = try {
            InflateStream.inflateWhole(deflated, count * 5)
        } catch (_: MalformedException) {
            return null
        }
        if (raw.size != count * 5) return null
        val argb = IntArray(count) { index ->
            val alpha = raw[count * 4 + index].toInt() and 0xff
            val b = raw[index * 4].toInt() and 0xff
            val g = raw[index * 4 + 1].toInt() and 0xff
            val r = raw[index * 4 + 2].toInt() and 0xff
            (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        val shape = CursorShape(++decoded, width, height, hotspotX, hotspotY, argb)
        shapes.put(cacheId, shape)?.let { storedPixels -= it.argb.size }
        storedPixels += count
        val iterator = shapes.entries.iterator()
        while ((shapes.size > MAXIMUM_SHAPES || storedPixels * 4 > BYTE_BUDGET) && shapes.size > 1) {
            storedPixels -= iterator.next().value.argb.size
            iterator.remove()
        }
        return shape
    }

    companion object {
        const val MAXIMUM_EDGE = 256
        const val MAXIMUM_SHAPES = 256
        const val BYTE_BUDGET = 16L shl 20
    }
}
