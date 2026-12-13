// Ported from Marionette for iOS (Packages/AppleScreenSharing/Tests/ARDProtocolTests/HandshakeTests.swift,
// SessionSelectTests.swift and EncryptedInputTests.swift), Copyright © 2026 Turing Software, LLC, licensed
// under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bytes marked "captured" were sent by Screen Sharing on macOS 27.0. */
class HandshakeTest {
    @Test
    fun versionRoundTrip() {
        assertArrayEquals("RFB 003.889\n".toByteArray(), ProtocolVersion.APPLE.encoded)
        assertEquals(ProtocolVersion.APPLE, ProtocolVersion.parse(ArrayReader("RFB 003.889\n".toByteArray())))
        assertEquals(ProtocolVersion(3, 8), ProtocolVersion.parse(ArrayReader("RFB 003.008\n".toByteArray())))
    }

    @Test
    fun versionRejectsGarbage() {
        for (line in listOf("RFB 003.889 ", "HTTP/1.1 200", "RFB 3.889\n\n\n", "RFB 00a.889\n")) {
            assertThrows<MalformedException> { ProtocolVersion.parse(ArrayReader(line.toByteArray())) }
        }
    }

    @Test
    fun capturedSecurityOffer() {
        assertEquals(SecurityOffer.Types(listOf(30, 33, 36, 35)), SecurityOffer.parse(ArrayReader(hex("04 1e 21 24 23"))))
        assertTrue(SecurityType.isMac(listOf(30, 33, 36, 35)))
        assertFalse(SecurityType.isMac(listOf(36)))
    }

    @Test
    fun securityRefusalCarriesReason() {
        assertEquals(SecurityOffer.Refused("busy"), SecurityOffer.parse(ArrayReader(hex("00 00000004") + "busy".toByteArray())))
        assertThrows<MalformedException> { SecurityOffer.parse(ArrayReader(hex("00 7fffffff"))) }
    }

    @Test
    fun capturedExtendedServerInit() {
        val reader = ArrayReader(CAPTURED_SERVER_INIT)
        val init = ServerInit.parse(reader, extended = true)
        assertTrue(reader.isAtEnd)
        assertEquals(2048, init.framebufferWidth)
        assertEquals(1536, init.framebufferHeight)
        assertEquals(PixelFormat.BGRX, init.pixelFormat)
        assertEquals("Studio Mac", init.name)
        assertTrue(init.hasFlag(ServerInit.FLAG_MAY_CONTROL))
        assertTrue(init.hasFlag(ServerInit.FLAG_EXTENDED))
        assertFalse(init.hasFlag(ServerInit.FLAG_OBSERVE_ONLY))
        assertFalse(init.hasFlag(ServerInit.FLAG_SESSION_SELECT_FOLLOWS))
        val accepted = init.acceptedMessages!!
        assertTrue(accepted.contains(ClientMessageType.EVENT2))
        assertTrue(accepted.contains(ClientMessageType.SET_ENCRYPTION))
        assertTrue(accepted.contains(ClientMessageType.VIEWER_INFO))
        assertTrue(accepted.contains(ClientMessageType.ENCRYPTED_INPUT_EVENT))
        assertFalse(accepted.contains(0x01))
        assertEquals(29, accepted.types.size)
    }

    @Test
    fun plainServerInitKeepsWholeName() {
        val writer = WireWriter().u16(1024).u16(768)
        PixelFormat.BGRX.write(writer)
        writer.u32(9).bytes("Linux box".toByteArray())
        val init = ServerInit.parse(ArrayReader(writer.toByteArray()), extended = true)
        assertEquals("Linux box", init.name)
        assertNull(init.flags)
    }

    /** wayshare's extended form: a flags word that is only the display count, without the bit a Mac sets. */
    @Test
    fun wayshareServerInitIsTheExtendedForm() {
        val writer = WireWriter().u16(1920).u16(1080)
        PixelFormat.BGRX.write(writer)
        val field = WireWriter().u16(0).u32(1 shl 5)
            .bytes(MessageBitmap.of(listOf(0, 2, 3, 4, 5, 6, 9, 33), 16).bytes).bytes("ubuntu".toByteArray())
        writer.u32(field.size).bytes(field.toByteArray())
        val init = ServerInit.parse(ArrayReader(writer.toByteArray()), extended = true)
        assertEquals("ubuntu", init.name)
        assertFalse(init.hasFlag(ServerInit.FLAG_EXTENDED))
        assertTrue(init.acceptedMessages!!.contains(33))
        assertFalse(init.acceptedMessages!!.contains(ClientMessageType.SET_ENCRYPTION))
    }

    @Test
    fun serverInitRejectsAbsurdName() {
        val writer = WireWriter().u16(1).u16(1)
        PixelFormat.BGRX.write(writer)
        writer.u32(0x4000_0000)
        assertThrows<MalformedException> { ServerInit.parse(ArrayReader(writer.toByteArray()), extended = true) }
    }

    @Test
    fun messageBitmapIsMostSignificantBitFirst() {
        val bitmap = MessageBitmap.of(listOf(0, 9, 0x1d, 200), 16)
        assertEquals(0x80.toByte(), bitmap.bytes[0])
        assertEquals(0x40.toByte(), bitmap.bytes[1])
        assertEquals(0x04.toByte(), bitmap.bytes[3])
        assertTrue(bitmap.contains(0x1d))
        assertFalse(bitmap.contains(0x1c))
        assertFalse(bitmap.contains(200))
        assertEquals(listOf(0, 9, 0x1d), bitmap.types)
    }

    companion object {
        val CAPTURED_SERVER_INIT = hex(
            "0800 0600 2018000100ff00ff00ff100800000000 00000020 " +
                "000000000052bff6e72fec000000000000000000000053747564696f204d6163",
        )
    }
}

class ClientMessageTest {
    @Test
    fun viewerInfoMatchesAppleViewer() {
        val message = ClientMessage.viewerInfo()
        assertEquals(66, message.size)
        assertEquals(
            "2100003e" + "0001" + "00000002" + "00000006" + "00000001" + "00000000" +
                "0000001a" + "00000006" + "00000002" +
                "b0000c0390000000000040000000000000000000000000000000000000000000",
            message.hex(),
        )
    }

    @Test
    fun fixedControlMessages() {
        assertEquals("120000010001000100000001", ClientMessage.startEncryption().hex())
        assertEquals("1200000200010000", ClientMessage.enableInboundDecryption().hex())
        assertEquals("0a000001", ClientMessage.setMode(ViewerMode.CONTROL).hex())
        assertEquals("1500000100000000", ClientMessage.autoPasteboard(true).hex())
        assertEquals("1500000200000000", ClientMessage.autoPasteboard(false).hex())
        assertEquals("0d01000000000000", ClientMessage.setDisplay(null).hex())
        assertEquals("0d00000000000004", ClientMessage.setDisplay(4).hex())
        assertEquals("81", ClientMessage.clientInit(ClientInitFlags.SHARED or ClientInitFlags.EXTENDED).hex())
        assertEquals("c1", ClientMessage.clientInit(ClientInitFlags.SHARED or ClientInitFlags.SESSION_SELECT or ClientInitFlags.EXTENDED).hex())
    }

    @Test
    fun standardRfbMessages() {
        assertEquals("00000000" + "2018000100ff00ff00ff100800000000", ClientMessage.setPixelFormat(PixelFormat.BGRX).hex())
        assertEquals(
            "02000003" + "00000006" + "00000451" + "ffffff20",
            ClientMessage.setEncodings(listOf(Encoding.ZLIB, Encoding.APPLE_DISPLAY_LAYOUT, Encoding.LAST_RECT)).hex(),
        )
        assertEquals("03010001000200030004", ClientMessage.framebufferUpdateRequest(true, 1, 2, 3, 4).hex())
        assertEquals("040100000000ff0d", ClientMessage.keyEvent(0xff0d, true).hex())
        assertEquals("0502012c0005", ClientMessage.pointerEvent(0x02, 300, 5).hex())
    }

    @Test
    fun autoFramebufferUpdateIntervals() {
        assertEquals("09000001" + "00000000" + "00000000" + "08000600", ClientMessage.autoFramebufferUpdate(0, 2048, 1536).hex())
        assertEquals("09000001" + "000f4240" + "00000000" + "00010001", ClientMessage.autoFramebufferUpdate(1_000_000, 1, 1).hex())
        assertEquals("09000001" + "ffffffff" + "00000000" + "00010001", ClientMessage.autoFramebufferUpdate(null, 1, 1).hex())
    }

    @Test
    fun scrollCarriesDistanceInEveryForm() {
        val message = ClientMessage.scroll(40, -25, 640, 480)
        assertEquals(58, message.size)
        val reader = ArrayReader(message)
        assertEquals(0x17, reader.u8())
        assertEquals(0, reader.u8())
        assertEquals(54, reader.u16())
        assertEquals(1, reader.u16())
        assertEquals(11, reader.u16())
        assertEquals(listOf(4, -2, 0), List(3) { reader.i16() })
        assertEquals(listOf(4 * 65536, -25 * 65536 / 10, 0), List(3) { reader.i32() })
        assertEquals(listOf(40, -25, 0), List(3) { reader.i32() })
        assertEquals(listOf(0L, 0L, 0L), List(3) { reader.u32() })
        assertEquals(2L, reader.u32())
        assertEquals(listOf(640, 480), List(2) { reader.u16() })
        assertTrue(reader.isAtEnd)
    }
}

/** Session select, byte for byte as captured between Screen Sharing.app and macOS 27.0.1. */
class SessionSelectTest {
    private fun name(text: String): ByteArray = text.toByteArray().copyOf(64)

    private val offer = bytes(0x00, 0x4a, 0x00, 0x01, 0x00, 0x00, 0x00, 0x05, 0x00, 0x00, 0x00, 0x00) + name("Alex")
    private val askAnswer = bytes(0x00, 0x48, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00) + name("Viewer")
    private val accepted = bytes(0x00, 0x50, 0x00, 0x01, 0x00, 0x00) + ByteArray(76)
    private val declined = bytes(0x00, 0x50, 0x00, 0x01, 0x01, 0x00) + offer

    @Test
    fun theMacsOfferNamesTheConsoleUserAndWhatItTakes() {
        val reader = ArrayReader(offer)
        val parsed = SessionSelectOffer.parse(reader)
        assertTrue(reader.isAtEnd)
        assertEquals("Alex", parsed.consoleUser)
        assertTrue(parsed.offers(SessionSelectCommand.ASK_CONSOLE_USER))
        assertTrue(parsed.offers(SessionSelectCommand.LOG_IN_AS_SELF))
        assertFalse(parsed.offers(SessionSelectCommand.CONNECT_TO_CONSOLE))
        assertEquals(5L, parsed.commands)
        assertArrayEquals(offer, parsed.encoded)
    }

    @Test
    fun askingTheConsoleUserIsSeventyFourBytes() {
        assertArrayEquals(askAnswer, SessionSelectAnswer(SessionSelectCommand.ASK_CONSOLE_USER, "Viewer").encoded)
    }

    @Test
    fun connectingToTheConsoleIsShapedLikeAsking() {
        val encoded = SessionSelectAnswer(SessionSelectCommand.CONNECT_TO_CONSOLE, "Viewer").encoded
        assertArrayEquals(bytes(0x00, 0x48, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00) + name("Viewer"), encoded)
        assertTrue(SessionSelectOffer(commands = 2, consoleUser = "").offers(SessionSelectCommand.CONNECT_TO_CONSOLE))
    }

    @Test
    fun loggingInCarriesTheSealedCredentials() {
        val sealed = ByteArray(128) { it.toByte() }
        val encoded = SessionSelectAnswer(SessionSelectCommand.LOG_IN_AS_SELF, "Viewer", sealed).encoded
        assertArrayEquals(bytes(0x00, 0xc8, 0x00, 0x02, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00), encoded.copyOf(10))
        assertEquals(202, encoded.size)
        assertArrayEquals(name("Viewer"), encoded.copyOfRange(10, 74))
        assertArrayEquals(sealed, encoded.copyOfRange(74, 202))
    }

    @Test
    fun verdicts() {
        var reader = ArrayReader(accepted)
        assertEquals(SessionSelectResult.Accepted, SessionSelectResult.parse(reader))
        assertTrue(reader.isAtEnd)
        reader = ArrayReader(declined)
        val result = SessionSelectResult.parse(reader)
        assertTrue(reader.isAtEnd)
        assertEquals("Alex", (result as SessionSelectResult.Declined).offer.consoleUser)
    }

    @Test
    fun namesAreCutAtACharacterAndAlwaysEndInANul() {
        val field = encodeName("é".repeat(40)) // 80 bytes of UTF-8
        assertEquals(64, field.size)
        assertEquals(0.toByte(), field.last())
        assertEquals("é".repeat(31), decodeName(field))
        assertEquals("Mac’s iPhone", decodeName(encodeName("Mac’s iPhone")))
    }

    @Test
    fun hostileLengthsAreRefused() {
        assertThrows<MalformedException> { SessionSelectOffer.parse(ArrayReader(bytes(0xff, 0xff) + ByteArray(10))) }
        assertThrows<java.io.IOException> { SessionSelectOffer.parse(ArrayReader(bytes(0x00, 0x4a, 0x00, 0x01))) }
        assertEquals(
            SessionSelectResult.Declined(SessionSelectOffer(commands = 0, consoleUser = "")),
            SessionSelectResult.parse(ArrayReader(bytes(0x00, 0x04, 0x00, 0x01, 0x01, 0x00))),
        )
    }
}

/** Blocks inside `EncryptedInputEvent`, against two Screen Sharing.app sent to macOS 27.0.1. */
class EncryptedInputTest {
    /** A press of the left button at (1914, 140), 159,218 µs after the event before it. */
    private val recordedPointer = hex("00 00 00 00 00 00 00 02 6d f2 ff 01 07 7a 00 8c")

    /** "c" going down 1,595,257 µs after the event before it, from keyboard type 0x5b, key code 8. */
    private val recordedKey = hex("ff 01 00 00 00 63 00 18 57 79 00 00 00 5b 00 08")

    @Test
    fun aPointerBlockIsLaidOutAsScreenSharingLaysItOut() {
        assertArrayEquals(recordedPointer, EncryptedInput.pointerBlock(1, 1914, 140, 159_218))
        assertEquals(EncryptedInput.Event.Pointer(1, 1914, 140), EncryptedInput.parse(recordedPointer))
    }

    /** This client names a key by its keysym alone: the key-code bytes stay zero. */
    @Test
    fun aKeyBlockMatchesScreenSharingsUpToTheKeyCode() {
        val block = EncryptedInput.keyBlock(0x63, true, 1_595_257)
        assertEquals(16, block.size)
        assertArrayEquals(recordedKey.copyOf(10), block.copyOf(10))
        assertArrayEquals(ByteArray(6), block.copyOfRange(10, 16))
        assertEquals(EncryptedInput.Event.Key(0x63, true), EncryptedInput.parse(recordedKey))
        assertEquals(EncryptedInput.Event.Key(0x63, true), EncryptedInput.parse(block))
    }

    @Test
    fun blocksReadBackAsWhatWasPutIn() {
        val pointers = listOf(intArrayOf(0, 0, 0) to 0L, intArrayOf(1, 10, 20) to 1L, intArrayOf(5, 0xffff, 0xffff) to 0xffffffffL, intArrayOf(2, 0x1234, 0xabcd) to 16_667L)
        for ((place, elapsed) in pointers) {
            val (mask, x, y) = place.toList()
            val block = EncryptedInput.pointerBlock(mask, x, y, elapsed)
            assertEquals(EncryptedInput.Event.Pointer(mask, x, y), EncryptedInput.parse(block))
            assertArrayEquals(ByteArray(6), block.copyOf(6))
            assertEquals(elapsed, ArrayReader(block, 6).u32())
        }
        for ((keysym, isDown, elapsed) in listOf(Triple(0x61, true, 0L), Triple(0xffbe, false, 250_000L), Triple(0xffeb, true, 0xffffffffL), Triple(0x0100_20ac, false, 0xff0000ffL))) {
            val block = EncryptedInput.keyBlock(keysym, isDown, elapsed)
            assertEquals(EncryptedInput.Event.Key(keysym, isDown), EncryptedInput.parse(block))
            assertEquals(elapsed, ArrayReader(block, 6).u32())
        }
    }

    @Test
    fun theMessageIsTheTypeTheFlagsAndTheSealedBlock() {
        assertEquals(0x00, EncryptedInput.PLAIN_FLAGS)
        val sealed = ByteArray(16) { (it * 17).toByte() }
        assertArrayEquals(bytes(0x10, 0x03) + sealed, EncryptedInput.message(0x03, sealed))
    }

    @Test
    fun blocksThatAreNotEventsAreRefusedAndNoneTraps() {
        assertNull(EncryptedInput.parse(ByteArray(0)))
        assertNull(EncryptedInput.parse(recordedPointer.copyOf(15)))
        assertNull(EncryptedInput.parse(recordedKey + byteArrayOf(0)))
        assertNull(EncryptedInput.parse(ByteArray(16)))
        assertNull(EncryptedInput.parse(hex("01 01 00 00 00 63 00 00 00 00 fe 01 00 0a 00 14")))
        val random = Random(16)
        repeat(20_000) {
            val length = random.nextInt(0, 41)
            val event = EncryptedInput.parse(random.nextBytes(length))
            if (length != 16) assertNull(event)
        }
    }
}

internal fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
