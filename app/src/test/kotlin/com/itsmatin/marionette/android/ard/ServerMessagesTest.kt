// Ported from Marionette for iOS (Packages/AppleScreenSharing/Tests/ARDProtocolTests/ServerParserTests.swift
// and TestSupport.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.util.zip.Deflater
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

internal object ServerBytes {
    fun update(rectangles: List<ByteArray>): ByteArray =
        WireWriter().u8(0).u8(0).u16(rectangles.size).also { w -> rectangles.forEach { w.bytes(it) } }.toByteArray()

    fun rectangle(x: Int = 0, y: Int = 0, width: Int = 0, height: Int = 0, encoding: Int, body: ByteArray = ByteArray(0)): ByteArray =
        WireWriter().u16(x).u16(y).u16(width).u16(height).i32(encoding).bytes(body).toByteArray()

    fun counted32(payload: ByteArray): ByteArray = WireWriter().u32(payload.size).bytes(payload).toByteArray()

    fun counted16(payload: ByteArray): ByteArray = WireWriter().u16(payload.size).bytes(payload).toByteArray()

    fun status(code: Int): ByteArray = bytes(0x14, 0x00, 0x00, 0x04, 0x00, 0x01, code shr 8, code and 0xff)

    /** `0x15`, whose fields are little-endian: feature 1, message 2, reply to 3, payload "ax". */
    val accessibility = hex("15 01000000 02000000 03000000 0200 6178")
    val userRequest = hex("23 00 0016 0001 00000007 00000001 00000002 0102030405060708")

    /** `0x23` whose length is under the fixed part, which is read anyway. */
    val shortUserRequest = hex("23 00 0004 0001 00000009 00000000 00000000")
    val systemInfoPayload = deflate("<plist><dict><key>model</key><string>Mac</string></dict></plist>".toByteArray())
    val systemInfo: ByteArray = WireWriter().u8(0x51).u8(0).u32(18 + systemInfoPayload.size)
        .u16(1).u32(9).u32(1).u32(64).u32(systemInfoPayload.size).bytes(systemInfoPayload).toByteArray()

    class Screen(
        val id: Long,
        val density: Double,
        val points: IntArray,
        val pixels: IntArray,
        val flags: Long = 1,
        val scale: Double = 1.0,
    )

    fun layout(framebuffer: Pair<Int, Int>, current: Long?, flags: Long, screens: List<Screen>, declaredCount: Int? = null): ByteArray {
        val writer = WireWriter().u16(5)
            .u16(screens.sumOf { it.points[3] - it.points[1] })
            .u16(screens.maxOfOrNull { it.points[2] - it.points[0] } ?: 0)
            .u16(framebuffer.first).u16(framebuffer.second)
            .u32(current ?: 0xffffffffL).u32(flags).u16(declaredCount ?: screens.size)
        for (screen in screens) {
            writer.f64(screen.density).f64(screen.scale).u32(screen.id)
            screen.points.forEach { writer.i16(it) }
            screen.pixels.forEach { writer.i16(it) }
            writer.u32(screen.flags)
            PixelFormat.BGRX.write(writer)
        }
        return writer.toByteArray()
    }

    /** One zlib stream, finished. */
    fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(data)
        deflater.finish()
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    /** One zlib stream with a sync flush after each chunk, as an RFB server sends it. */
    fun deflateChunks(chunks: List<ByteArray>): List<ByteArray> {
        val deflater = Deflater()
        return chunks.map { chunk ->
            deflater.setInput(chunk)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(chunk.size + 1024)
            do {
                val n = deflater.deflate(buffer, 0, buffer.size, Deflater.SYNC_FLUSH)
                out.write(buffer, 0, n)
            } while (n == buffer.size)
            out.toByteArray()
        }.also { deflater.end() }
    }
}

class ServerMessageParserTest {
    private val layoutPayload = ServerBytes.layout(
        4480 to 1800, null, 0x4,
        listOf(
            ServerBytes.Screen(4, 2.0, intArrayOf(0, 0, 900, 1600), intArrayOf(0, 0, 1800, 3200)),
            ServerBytes.Screen(1, 1.0, intArrayOf(0, 1600, 800, 2880), intArrayOf(0, 3200, 800, 4480), flags = 0),
        ),
    )

    /** A stream touching every message and rectangle kind the parser knows. */
    private val sampleStream: ByteArray = run {
        val s = java.io.ByteArrayOutputStream()
        s.write(ServerBytes.status(MiscStatus.HEARTBEAT))
        s.write(bytes(0x02))
        s.write(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_LAYOUT, body = ServerBytes.counted16(layoutPayload)))))
        s.write(
            ServerBytes.update(
                listOf(
                    ServerBytes.rectangle(2, 1, 16, 16, Encoding.APPLE_CURSOR_IMAGE, hex("00000007") + ServerBytes.counted32(bytes(1, 2, 3))),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_CURSOR_IMAGE, body = hex("00000007 00000000")),
                    ServerBytes.rectangle(x = 10, y = 20, encoding = Encoding.APPLE_CURSOR_POSITION),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_KEYBOARD_SOURCE, body = ServerBytes.counted16(hex("0001 00000001 0017") + "com.apple.keylayout.ABC".toByteArray())),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_VENDOR_KEYSYMS, body = ServerBytes.counted16(hex("0001 0004 1008fd00 1008fd01 1008fd02 1008fd03"))),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_INFO, body = hex("0800 0600 00000000 0001") + ByteArray(0x1c)),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_MEDIA_STREAM, body = ServerBytes.counted16(bytes(9, 8, 7))),
                ),
            ),
        )
        s.write(
            ServerBytes.update(
                listOf(
                    ServerBytes.rectangle(0, 0, 2, 2, Encoding.RAW, ByteArray(16) { 0x55 }),
                    ServerBytes.rectangle(4, 4, 64, 64, Encoding.ZLIB, ServerBytes.counted32(ByteArray(300) { 0xab.toByte() })),
                    ServerBytes.rectangle(4, 4, 64, 64, Encoding.ZRLE, ServerBytes.counted32(ByteArray(5))),
                    ServerBytes.rectangle(8, 8, 8, 8, Encoding.APPLE_ADAPTIVE, ServerBytes.counted32(bytes(4, 4))),
                    ServerBytes.rectangle(width = 800, height = 600, encoding = Encoding.DESKTOP_SIZE),
                ),
            ),
        )
        s.write(hex("03 000000 00000005") + "hello".toByteArray())
        s.write(hex("1f 00 01 00 0000002a 00000010 00000003 aabbcc"))
        s.write(hex("1e 000000 00000005 00000004") + "/tmp".toByteArray())
        s.write(hex("20 000000 00000006 00000010 00000002 abcd"))
        s.write(hex("22 00 00000008 0001 0003 00000009"))
        s.write(ServerBytes.update(emptyList()))
        // RFB's open-ended update: a count of 0xffff closed by a LastRect.
        s.write(hex("00 00 ffff") + ServerBytes.rectangle(1, 1, 1, 1, Encoding.RAW, ByteArray(4)) + ServerBytes.rectangle(encoding = Encoding.LAST_RECT))
        s.write(ServerBytes.status(MiscStatus.PASTEBOARD_CHANGED))
        s.write(ServerBytes.accessibility)
        s.write(ServerBytes.userRequest)
        s.write(ServerBytes.shortUserRequest)
        s.write(ServerBytes.systemInfo)
        s.toByteArray()
    }

    private fun summary(event: ServerEvent): String = when (event) {
        is ServerEvent.UpdateBegan -> "begin(${event.rectangleCount})"
        ServerEvent.UpdateEnded -> "end"
        ServerEvent.Bell -> "bell"
        is ServerEvent.CutText -> "cut(${event.text})"
        is ServerEvent.Status -> "status(${event.code})"
        is ServerEvent.Pasteboard -> "pasteboard(${event.token},${event.isPromisesOnly},${event.compressedLength})"
        is ServerEvent.Notice -> "notice(${event.description})"
        is ServerEvent.Rect -> {
            val r = event.rectangle
            when (val body = r.body) {
                is RectangleBody.Raw -> "raw(${body.pixels.size})"
                is RectangleBody.Zlib -> "zlib(${body.deflated.size})"
                is RectangleBody.Rekey -> "rekey"
                is RectangleBody.CursorImage -> "cursor(${body.cacheId},${body.deflated.size})@${r.x},${r.y}"
                RectangleBody.CursorPosition -> "cursorPos(${r.x},${r.y})"
                is RectangleBody.Layout -> "layout(${body.layout.screens.size})"
                RectangleBody.DesktopSize -> "desktopSize(${r.width}x${r.height})"
                RectangleBody.LastRectangle -> "last"
                RectangleBody.Ignored -> "ignored"
                is RectangleBody.Unusable -> "unusable"
            }
        }
    }

    /** Every event in [stream], read [chunk] bytes at a time as a socket hands them out. */
    private fun events(stream: ByteArray, chunk: Int = stream.size): List<String> {
        val parser = ServerMessageParser()
        val reader = StreamReader(TrickleStream(stream, chunk))
        val out = mutableListOf<String>()
        try {
            while (true) out += summary(parser.next(reader))
        } catch (_: EOFException) {
        }
        return out
    }

    @Test
    fun parsesEveryKind() {
        assertEquals(
            listOf(
                "status(4)", "bell",
                "begin(1)", "layout(2)", "end",
                "begin(7)", "cursor(7,3)@2,1", "cursor(7,0)@0,0", "cursorPos(10,20)", "ignored", "ignored", "ignored", "ignored", "end",
                "begin(5)", "raw(16)", "zlib(300)", "ignored", "ignored", "desktopSize(800x600)", "end",
                "cut(hello)", "pasteboard(42,true,3)", "notice(drop destination)", "notice(drag)", "notice(file transfer)",
                "begin(0)", "end",
                "begin(65535)", "raw(4)", "last", "end",
                "status(2)",
                "notice(accessibility message of 2 bytes)", "notice(user request)", "notice(user request)", "notice(system info)",
            ),
            events(sampleStream),
        )
    }

    @Test
    fun sameEventsAtEveryChunking() {
        val reference = events(sampleStream)
        assertEquals(reference, events(sampleStream, 1))
        val random = Random(7)
        repeat(50) { assertEquals(reference, events(sampleStream, random.nextInt(1, 98))) }
    }

    @Test
    fun rekeyRectangleLeavesWhatFollowsUnread() {
        val body = ByteArray(36) { it.toByte() }
        val input = ByteArrayInputStream(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_REKEY, body = body))) + bytes(0xee, 0xee, 0xee))
        val parser = ServerMessageParser()
        val reader = StreamReader(input)
        assertEquals(ServerEvent.UpdateBegan(1), parser.next(reader))
        val rekey = (parser.next(reader) as ServerEvent.Rect).rectangle.body as RectangleBody.Rekey
        assertArrayEquals(body, rekey.body)
        // What follows is ciphertext and must still be in the stream, untouched.
        assertEquals(3, input.available())
        assertEquals(ServerEvent.UpdateEnded, parser.next(reader))
        assertTrue(!parser.isInsideUpdate)
    }

    @Test
    fun unknownMessageTypeAndUnrequestedEncodingAreFatal() {
        assertThrows<MalformedException> { events(bytes(0x7f, 0, 0, 0)) }
        assertThrows<MalformedException> { events(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = 5)))) }
    }

    @Test
    fun oversizedPayloadsAreRefusedBeforeReadingThem() {
        for (encoding in listOf(Encoding.ZLIB, Encoding.ZRLE, Encoding.APPLE_ADAPTIVE)) {
            assertThrows<MalformedException> { events(ServerBytes.update(listOf(ServerBytes.rectangle(1, 1, 1, 1, encoding, hex("7fffffff"))))) }
        }
        assertThrows<MalformedException> { events(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_CURSOR_IMAGE, body = hex("00000001 40000000"))))) }
        assertThrows<MalformedException> { events(hex("1f 00 00 00 00000000 00000010 7fffffff")) }
        assertThrows<MalformedException> { events(hex("1f 00 00 00 00000000 7fffffff 00000000")) }
        assertThrows<MalformedException> { events(hex("03 000000 7fffffff")) }
    }

    @Test
    fun shortStatusIsSteppedOver() {
        assertEquals(listOf("notice(status of 2 bytes stepped over)", "status(4)"), events(hex("14 00 0002 0001") + ServerBytes.status(MiscStatus.HEARTBEAT)))
    }

    @Test
    fun unusableLayoutIsSteppedOver() {
        val one = ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 10, 10), intArrayOf(0, 0, 10, 10))
        val empty = ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 0, 0), intArrayOf(0, 0, 0, 0))
        val bad = listOf(
            ServerBytes.layout(10 to 10, null, 0, emptyList()),
            ServerBytes.layout(0 to 0, null, 0, listOf(one)),
            ServerBytes.layout(10 to 10, null, 0, listOf(empty)),
            ServerBytes.layout(10 to 10, null, 0, listOf(one), declaredCount = 26),
        )
        for (payload in bad) {
            val stream = ServerBytes.update(
                listOf(
                    ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_LAYOUT, body = ServerBytes.counted16(payload)),
                    ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_LAYOUT, body = ServerBytes.counted16(layoutPayload)),
                ),
            )
            assertEquals(listOf("begin(2)", "unusable", "layout(2)", "end"), events(stream))
        }
    }

    @Test
    fun survivesRandomMutationWithoutCrashing() {
        val random = Random(2026)
        repeat(3000) {
            val mutated = damage(sampleStream, random)
            try {
                events(mutated, random.nextInt(1, 65))
            } catch (_: java.io.IOException) {
            }
        }
    }
}

class DisplayLayoutTest {
    private fun parse(data: ByteArray) = DisplayLayout.parse(ArrayReader(data))

    @Test
    fun parsesMixedDensityCombinedLayout() {
        val layout = parse(
            ServerBytes.layout(
                4480 to 1800, null, 0x4,
                listOf(
                    ServerBytes.Screen(4, 2.0, intArrayOf(0, 0, 900, 1600), intArrayOf(0, 0, 1800, 3200)),
                    ServerBytes.Screen(1, 1.0, intArrayOf(0, 1600, 800, 2880), intArrayOf(0, 3200, 800, 4480), flags = 0),
                ),
            ),
        )
        assertEquals(5, layout.version)
        assertNull(layout.currentScreen)
        assertEquals(DisplayLayout.ON_CONSOLE, layout.flags)
        assertEquals(listOf(4480, 1800), listOf(layout.framebufferWidth, layout.framebufferHeight))
        assertEquals(listOf(4L, 1L), layout.screens.map { it.id })
        val retina = layout.screens[0]
        assertEquals(2.0, retina.density, 0.0)
        assertEquals(listOf(1600, 900, 3200, 1800), listOf(retina.pointWidth, retina.pointHeight, retina.pixelWidth, retina.pixelHeight))
        assertTrue(retina.isMain)
        val standard = layout.screens[1]
        assertEquals(listOf(3200, 0, 1280, 800), listOf(standard.pixelLeft, standard.pixelTop, standard.pixelWidth, standard.pixelHeight))
        assertEquals(1600, standard.pointLeft)
    }

    @Test
    fun derivesDensityWhenMacStatesNone() {
        val layout = parse(
            ServerBytes.layout(1440 to 900, 3, 0x4, listOf(ServerBytes.Screen(3, 0.0, intArrayOf(0, 0, 900, 1440), intArrayOf(0, 0, 900, 1440), scale = 0.5))),
        )
        assertEquals(3L, layout.currentScreen)
        assertEquals(2.0, layout.screens[0].density, 0.0)
        assertEquals(0.5, layout.screens[0].serverScale, 0.0)
    }

    @Test
    fun keepsFirstOfAMirrorSetAndDropsUnusableRecords() {
        val layout = parse(
            ServerBytes.layout(
                1920 to 1080, null, 0x4,
                listOf(
                    ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 1080, 1920), intArrayOf(0, 0, 1080, 1920), flags = 0x3),
                    ServerBytes.Screen(2, 1.0, intArrayOf(0, 0, 1080, 1920), intArrayOf(0, 0, 1080, 1920), flags = 0x2),
                    ServerBytes.Screen(3, 1.0, intArrayOf(0, 0, 0, 0), intArrayOf(0, 0, 0, 0)),
                    ServerBytes.Screen(4, 9.0, intArrayOf(0, 1920, 100, 2020), intArrayOf(0, 1920, 100, 2020)),
                ),
            ),
        )
        assertEquals(listOf(1L, 4L), layout.screens.map { it.id })
        assertEquals(1.0, layout.screens[1].density, 0.0)
    }

    @Test
    fun flagsInEitherByteOrder() {
        fun flags(raw: Long) = parse(ServerBytes.layout(10 to 10, null, raw, listOf(ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 10, 10), intArrayOf(0, 0, 10, 10))))).flags
        assertEquals(0x5L, flags(0x5))
        assertEquals(0x5L, flags(0x0500_0000))
        assertEquals(DisplayLayout.LOGIN_WINDOW, flags(0x1000_0000))
        assertEquals(0x115L, flags(0x0000_0115))
        assertEquals(0x0100_0001L, flags(0x0100_0001))
    }

    @Test
    fun negativeEdgesAreSigned() {
        val screen = parse(
            ServerBytes.layout(1000 to 1000, null, 0x4, listOf(ServerBytes.Screen(1, 1.0, intArrayOf(-500, -1000, 500, 0), intArrayOf(0, 0, 1000, 1000)))),
        ).screens[0]
        assertEquals(listOf(-1000, -500, 1000, 1000), listOf(screen.pointLeft, screen.pointTop, screen.pointWidth, screen.pointHeight))
    }

    @Test
    fun rejectsBadCountsAndSizes() {
        val one = ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 10, 10), intArrayOf(0, 0, 10, 10))
        assertThrows<MalformedException> { parse(ByteArray(10)) }
        assertThrows<MalformedException> { parse(ServerBytes.layout(10 to 10, null, 0, emptyList())) }
        assertThrows<MalformedException> { parse(ServerBytes.layout(10 to 10, null, 0, listOf(one), declaredCount = 26)) }
        assertThrows<MalformedException> { parse(ServerBytes.layout(10 to 10, null, 0, listOf(one), declaredCount = 2)) }
        assertThrows<MalformedException> { parse(ServerBytes.layout(0 to 10, null, 0, listOf(one))) }
    }
}

class CompressionTest {
    @Test
    fun persistentStreamDecodesChunksThatShareHistory() {
        val first = ByteArray(20_000) { (it / 7).toByte() }
        val chunks = ServerBytes.deflateChunks(listOf(first, first, "tail".toByteArray()))
        assertTrue(chunks[1].size < chunks[0].size / 2)
        val inflater = InflateStream()
        assertArrayEquals(first, inflater.inflate(chunks[0], first.size))
        assertArrayEquals(first, inflater.inflate(chunks[1], first.size))
        assertArrayEquals("tail".toByteArray(), inflater.inflate(chunks[2], 4))
    }

    @Test
    fun wrongExpectedSizeIsReported() {
        val chunk = ServerBytes.deflateChunks(listOf(ByteArray(1000)))[0]
        assertThrows<MalformedException> { InflateStream().inflate(chunk, 2000) }
        assertThrows<MalformedException> { InflateStream().inflate(chunk, 500) }
    }

    @Test
    fun limitStopsADecompressionBomb() {
        val bomb = ServerBytes.deflate(ByteArray(50 shl 20))
        assertTrue(bomb.size < 100_000)
        assertThrows<MalformedException> { InflateStream.inflateWhole(bomb, 1 shl 20) }
    }

    @Test
    fun corruptInputThrows() {
        assertThrows<MalformedException> { InflateStream().inflate(bytes(0xff, 0xff, 0xff, 0xff, 0xff), 100) }
    }
}

class CursorCacheTest {
    /** A 2×1 shape: an opaque red pixel and a half-transparent blue one. */
    private val shape = ServerBytes.deflate(bytes(0, 0, 0xff, 0, 0xff, 0, 0, 0, 0xff, 0x80))

    @Test
    fun storesThenSelectsByIdWithStraightAlpha() {
        val cache = CursorCache()
        val stored = cache.apply(7, 1, 0, 2, 1, shape)
        assertNotNull(stored)
        assertEquals(listOf(0xffff0000.toInt(), 0x800000ff.toInt()), stored!!.argb.toList())
        assertEquals(1, stored.hotspotX)
        assertSame(stored, cache.apply(7, 0, 0, 0, 0, ByteArray(0)))
        assertNull(cache.apply(8, 0, 0, 0, 0, ByteArray(0)))
    }

    @Test
    fun badShapesKeepThePointerAsItIs() {
        val cache = CursorCache()
        assertNull(cache.apply(1, 0, 0, 3, 1, shape))
        assertNull(cache.apply(1, 0, 0, 2, 1, bytes(1, 2, 3)))
        assertNull(cache.apply(1, 0, 0, 300, 1, shape))
    }
}
