// Ported in part from Marionette for iOS (Packages/AppleScreenSharing/Tests/AppleScreenSharingTests/ScriptedMac.swift),
// Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ard

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Mac played over a loopback socket: the server half of the SRP login, ServerInit, the rekey,
 * and a sealed session. Each test scripts what it does and checks what the client sent, and
 * what it did not.
 */
internal class ScriptedMac(
    val username: String = "dev",
    val password: String = "secret",
    val version: String = "RFB 003.889\n",
    val types: List<Int> = listOf(30, 33, 36, 35),
    val forgesProof: Boolean = false,
    /** ServerInit's bitmap of the client messages the Mac takes. */
    val accepted: List<Int> = APPLE_ACCEPTED,
    val sessionSelect: SessionSelectOffer? = null,
    /** How many connections to take, each running the script. */
    val connections: Int = 1,
    /** A Mac's group; wayshare on Linux uses the 2048-bit one. */
    val group: SrpLogin.Group = SrpLogin.group4096,
) {
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort
    val failure = AtomicReference<Throwable?>(null)

    /** Every byte the client sent after the step a script stopped at, read until the client closed. */
    val trailing = AtomicReference<ByteArray?>(null)

    lateinit var wrapKey: ByteArray
    lateinit var keys: RecordKeys
    private lateinit var thread: Thread

    fun run(script: ScriptedMac.(Io) -> Unit): ScriptedMac {
        thread = Thread {
            try {
                repeat(connections) {
                    server.accept().use { socket ->
                        socket.soTimeout = 20_000
                        val io = Io(BufferedInputStream(socket.getInputStream()), socket.getOutputStream())
                        script(io)
                        trailing.set(io.input.readBytes())
                    }
                }
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                server.close()
            }
        }.apply { start() }
        return this
    }

    fun finish() {
        thread.join(TimeUnit.SECONDS.toMillis(30))
        failure.get()?.let { throw AssertionError("the scripted Mac failed", it) }
    }

    class Io(val input: InputStream, val output: OutputStream) {
        val reader = StreamReader(input)

        fun write(bytes: ByteArray) {
            output.write(bytes)
            output.flush()
        }
    }

    /** Version, security types, and the client's version answer. */
    fun greet(io: Io) {
        io.write(version.toByteArray())
        assertEquals("RFB 003.889\n", String(io.reader.take(12)))
        io.write(byteArrayOf(types.size.toByte()) + ByteArray(types.size) { types[it].toByte() })
    }

    /** The server half of type 36. Returns whether the login was accepted. */
    fun serveSrp(io: Io): Boolean {
        // The type byte and message 1 come in one write, so both are in the first read.
        assertEquals(36, io.reader.u8())
        val first = readFramed(io.reader)
        val account = String(first.take(first.u16()))
        assertEquals(account, String(first.take(first.u16())))
        val n = group.modulus
        val g = group.generator
        val salt = ByteArray(16) { (it * 7 + 1).toByte() }
        val iterations = 1000L
        val x = SrpLogin.passwordKey(password.toByteArray(), salt, iterations)
        val v = g.modPow(x, n)
        val k = BigInteger(1, Digest.sha512(group.pad(n), group.pad(g)))
        val b = BigInteger(1, ByteArray(32) { (it + 3).toByte() })
        val publicB = k.multiply(v).add(g.modPow(b, n)).mod(n)
        val options = "mda=SHA-512,replay_detection,conf+int=ChaCha20-Poly1305,kdf=SALTED-SHA512-PBKDF2".toByteArray()
        val challenge = WireWriter().u8(0).u16(group.length).bytes(group.pad(n)).u16(1).u8(g.toInt())
            .u8(salt.size).bytes(salt).u16(group.length).bytes(group.pad(publicB)).u64(iterations)
            .u16(options.size).bytes(options)
        io.write(SrpLogin.framed(challenge.toByteArray()))

        val answer = readFramed(io.reader)
        val publicA = BigInteger(1, answer.take(answer.u16()))
        val m1 = answer.take(answer.u8())
        val u = BigInteger(1, Digest.sha512(group.pad(publicA), group.pad(publicB)))
        val s = publicA.multiply(v.modPow(u, n)).mod(n).modPow(b, n)
        val key = Digest.sha512(group.pad(s))
        val hn = Digest.sha512(group.pad(n))
        val hg = Digest.sha512(group.pad(g))
        val mixed = ByteArray(hn.size) { (hn[it].toInt() xor hg[it].toInt()).toByte() }
        val expected = Digest.sha512(mixed, Digest.sha512(), salt, group.pad(publicA), group.pad(publicB), key)
        if (account != username || !m1.contentEquals(expected)) {
            io.write(bytes(0, 0, 0, 1))
            return false
        }
        val proof = Digest.sha512(group.pad(publicA), m1, key)
        if (forgesProof) proof[0] = (proof[0].toInt() xor 0xff).toByte()
        val reply = WireWriter().u8(64).bytes(proof).u8(16).bytes(ByteArray(16) { 7 }).u16(0).u32(0)
        io.write(SrpLogin.framed(reply.toByteArray()) + bytes(0, 0, 0, 0))
        wrapKey = Digest.sha256(key).copyOf(16)
        return true
    }

    /** ClientInit, then the extended ServerInit, and the session-select offer if there is one. */
    fun serveInit(io: Io, expectedClientInit: Int = 0xc1) {
        assertEquals(expectedClientInit, io.reader.u8())
        val flags = 0x12L or (if (sessionSelect != null) ServerInit.FLAG_SESSION_SELECT_FOLLOWS else 0)
        val field = WireWriter().u16(0).u32(flags).bytes(MessageBitmap.of(accepted, 16).bytes).bytes("Studio Mac".toByteArray())
        val init = WireWriter().u16(1440).u16(900)
        PixelFormat.BGRX.write(init)
        init.u32(field.size).bytes(field.toByteArray())
        io.write(init.toByteArray())
        sessionSelect?.let { io.write(it.encoded) }
    }

    /** The prelude in clear, then the rekey; from then on both directions are sealed. */
    fun servePrelude(io: Io, pasteboard: Boolean = true): Io {
        assertArrayEquals(ClientMessage.viewerInfo(), io.reader.take(66))
        assertArrayEquals(ClientMessage.setMode(ViewerMode.CONTROL), io.reader.take(4))
        if (pasteboard) assertArrayEquals(ClientMessage.autoPasteboard(true), io.reader.take(8))
        assertArrayEquals(ClientMessage.startEncryption(), io.reader.take(12))
        assertArrayEquals(ClientMessage.enableInboundDecryption(), io.reader.take(8))
        keys = RecordKeys(ByteArray(16) { (0x40 + it).toByte() }, ByteArray(16) { (0x80 + it).toByte() })
        val rekey = WireWriter().u32(1).bytes(Aes128.encryptEcb(keys.key, wrapKey)).bytes(Aes128.encryptEcb(keys.iv, wrapKey))
        io.write(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_REKEY, body = rekey.toByteArray()))))
        return Io(RecordInputStream(io.input, keys), SealingStream(io.output, RecordSealer(keys)))
    }

    private fun readFramed(reader: WireReader): ArrayReader {
        val outer = reader.sub(reader.u32().toInt())
        assertEquals(outer.remaining - 4L, outer.u32())
        return outer
    }

    companion object {
        /** The 29 types of a captured macOS 27 ServerInit. */
        val APPLE_ACCEPTED: List<Int> = MessageBitmap(hex("bff6e72fec" + "00".repeat(11))).types
    }
}

/** Seals each write as one message. */
private class SealingStream(private val output: OutputStream, private val sealer: RecordSealer) : OutputStream() {
    override fun write(b: Int) = write(byteArrayOf(b.toByte()))

    override fun write(b: ByteArray, off: Int, len: Int) = output.write(sealer.seal(b.copyOfRange(off, off + len)))

    override fun flush() = output.flush()
}

private class Client(port: Int) : AutoCloseable {
    val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 20_000 }

    fun handshake(config: AppleHandshake.Config = AppleHandshake.Config()) =
        AppleHandshake(BufferedInputStream(socket.getInputStream()), socket.getOutputStream(), config)

    override fun close() = socket.close()
}

private class RecordingSink : AppleSink {
    var size: Pair<Int, Int>? = null
    val rectangles = mutableListOf<Pair<List<Int>, IntArray>>()
    var updates = 0
    var layout: DisplayLayout? = null
    var cursor: CursorShape? = null

    override fun resize(width: Int, height: Int) {
        size = width to height
    }

    override fun pixels(x: Int, y: Int, width: Int, height: Int, argb: IntArray) {
        rectangles += listOf(x, y, width, height) to argb
    }

    override fun updateEnded() {
        updates++
    }

    override fun cursor(shape: CursorShape?) {
        cursor = shape
    }

    override fun layout(layout: DisplayLayout) {
        this.layout = layout
    }

    override fun endedByUser() = Unit
}

class AppleSessionTest {
    @Test
    fun aWholeSessionWithAScriptedMac() {
        val zlibChunk = ServerBytes.deflateChunks(listOf(ByteArray(2 * 2 * 4) { if (it % 4 == 2) 0x7f else 0 }))[0]
        val layout = ServerBytes.layout(
            1440 to 900, null, 0x4,
            listOf(ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 900, 1440), intArrayOf(0, 0, 900, 1440))),
        )
        val clientMessages = AtomicReference<List<String>>()
        val pointer = AtomicReference<EncryptedInput.Event?>()
        val mac = ScriptedMac().run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
            val sealed = servePrelude(io)
            // What Standard mode asks for, all sealed.
            val seen = mutableListOf<String>()
            assertArrayEquals(ClientMessage.setPixelFormat(PixelFormat.BGRX), sealed.reader.take(20))
            assertEquals(ClientMessageType.SET_ENCODINGS, sealed.reader.u8())
            sealed.reader.skip(1)
            sealed.reader.skip(sealed.reader.u16() * 4)
            assertArrayEquals(ClientMessage.setDisplay(null), sealed.reader.take(8))
            sealed.write(ServerBytes.status(MiscStatus.HEARTBEAT))
            sealed.write(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_LAYOUT, body = ServerBytes.counted16(layout)))))
            // The layout makes the client ask for the picture and arm updates.
            assertArrayEquals(ClientMessage.framebufferUpdateRequest(false, 0, 0, 1440, 900), sealed.reader.take(10))
            assertArrayEquals(ClientMessage.autoFramebufferUpdate(0, 1440, 900), sealed.reader.take(16))
            seen += "armed"
            sealed.write(ServerBytes.update(listOf(ServerBytes.rectangle(10, 20, 2, 2, Encoding.ZLIB, ServerBytes.counted32(zlibChunk)))))
            // A click: an encrypted input event under the record key, Apple's right button.
            assertEquals(ClientMessageType.ENCRYPTED_INPUT_EVENT, sealed.reader.u8())
            assertEquals(0, sealed.reader.u8())
            pointer.set(EncryptedInput.parse(Aes128.decryptEcb(sealed.reader.take(16), keys.key)))
            clientMessages.set(seen)
        }
        Client(mac.port).use { client ->
            val handshake = client.handshake()
            handshake.expectAppleServer()
            val loggedIn = handshake.logIn("dev", "secret".toByteArray())
            assertNull(loggedIn.sessionSelect)
            assertEquals("Studio Mac", loggedIn.serverInit.name)
            val established = handshake.open()
            assertTrue(established.isEncrypted)
            assertTrue(established.isMac)
            assertNotNull(established.inputCipher)
            val sink = RecordingSink()
            val engine = AppleEngine(established, sink, inputHoldNanos = 0)
            engine.start()
            while (sink.updates < 3) engine.next()
            assertEquals(1440 to 900, sink.size)
            assertEquals(1, sink.layout!!.screens.size)
            val (rect, argb) = sink.rectangles.single()
            assertEquals(listOf(10, 20, 2, 2), rect)
            assertEquals(List(4) { 0xff7f0000.toInt() }, argb.toList())
            engine.pointer(5, 6, 4)
        }
        mac.finish()
        assertEquals(listOf("armed"), clientMessages.get())
        assertEquals(EncryptedInput.Event.Pointer(2, 5, 6), pointer.get())
    }

    @Test
    fun aServerThatIsNotAMacIsLeftBeforeAnythingIsSent() {
        val mac = ScriptedMac(version = "RFB 003.008\n").run { io -> io.write(version.toByteArray()) }
        Client(mac.port).use { client ->
            val error = runCatching { client.handshake().expectAppleServer() }.exceptionOrNull()
            assertTrue(error is ArdException.OtherProtocol)
        }
        mac.finish()
        assertEquals(0, mac.trailing.get()!!.size)
    }

    @Test
    fun withoutSrpThePasswordIsNeverOffered() {
        val mac = ScriptedMac(types = listOf(30, 33)).run { io -> greet(io) }
        Client(mac.port).use { client ->
            assertThrows<ArdException.Unsupported> { client.handshake().logIn("dev", "secret".toByteArray()) }
        }
        mac.finish()
        assertEquals("no type byte, no login", 0, mac.trailing.get()!!.size)
    }

    @Test
    fun aWrongPasswordIsRefused() {
        val mac = ScriptedMac().run { io ->
            greet(io)
            assertFalse(serveSrp(io))
        }
        Client(mac.port).use { client ->
            assertThrows<ArdException.AuthenticationFailed> { client.handshake().logIn("dev", "wrong".toByteArray()) }
        }
        mac.finish()
        assertEquals(0, mac.trailing.get()!!.size)
    }

    @Test
    fun aMacThatCannotProveItselfGetsNothingMore() {
        val mac = ScriptedMac(forgesProof = true).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
        }
        Client(mac.port).use { client ->
            assertThrows<ArdException.ServerNotAuthenticated> { client.handshake().logIn("dev", "secret".toByteArray()) }
        }
        mac.finish()
        assertEquals("no ClientInit after a forged proof", 0, mac.trailing.get()!!.size)
    }

    @Test
    fun aMacThatWillNotEncryptIsRefusedBeforeThePrelude() {
        val mac = ScriptedMac(accepted = ScriptedMac.APPLE_ACCEPTED - ClientMessageType.SET_ENCRYPTION).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
        }
        Client(mac.port).use { client ->
            val handshake = client.handshake()
            handshake.logIn("dev", "secret".toByteArray())
            assertThrows<ArdException.NotEncrypted> { handshake.open() }
        }
        mac.finish()
        assertEquals("nothing after ClientInit", 0, mac.trailing.get()!!.size)
    }

    /**
     * Something in the middle strips types 30 and 33 from the offer and the encryption bit from
     * ServerInit: both travel in clear. The 4096-bit group is bound into the SRP proofs, so the
     * login itself shows that a Mac answered, and a Mac always encrypts.
     */
    @Test
    fun aMacWhoseOfferWasStrippedIsStillRefusedWithoutEncryption() {
        val mac = ScriptedMac(types = listOf(36), accepted = ScriptedMac.APPLE_ACCEPTED - ClientMessageType.SET_ENCRYPTION).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
        }
        Client(mac.port).use { client ->
            val handshake = client.handshake()
            val loggedIn = handshake.logIn("dev", "secret".toByteArray())
            assertTrue("the proven group says it is a Mac", loggedIn.isMac)
            assertFalse(loggedIn.offersEncryption)
            assertThrows<ArdException.NotEncrypted> { handshake.open() }
        }
        mac.finish()
        assertEquals("nothing after ClientInit", 0, mac.trailing.get()!!.size)
    }

    /** wayshare logs in with the 2048-bit group and may not encrypt: its choice, which the rung asks about. */
    @Test
    fun aServerThatIsNotAMacMayOpenWithoutEncryption() {
        val wayshare = ScriptedMac(
            types = listOf(36),
            accepted = ScriptedMac.APPLE_ACCEPTED - ClientMessageType.SET_ENCRYPTION,
            group = SrpLogin.group2048,
        ).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
            io.reader.take(66 + 4)
        }
        Client(wayshare.port).use { client ->
            val handshake = client.handshake(AppleHandshake.Config(watchesPasteboard = false))
            val loggedIn = handshake.logIn("dev", "secret".toByteArray())
            assertFalse(loggedIn.isMac)
            assertFalse(loggedIn.offersEncryption)
            val established = handshake.open()
            assertFalse(established.isEncrypted)
            assertFalse(established.isMac)
        }
        wayshare.finish()
    }

    @Test
    fun sessionSelectAsksTheConsoleUserAndGoesOnWhenAccepted() {
        val offer = SessionSelectOffer(commands = 5, consoleUser = "Alex")
        val answer = AtomicReference<ByteArray>()
        val mac = ScriptedMac(sessionSelect = offer).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
            answer.set(io.reader.take(74))
            io.write(SessionSelectOfferResult.ACCEPTED)
            servePrelude(io, pasteboard = false)
        }
        Client(mac.port).use { client ->
            val handshake = client.handshake(AppleHandshake.Config(watchesPasteboard = false))
            val loggedIn = handshake.logIn("dev", "secret".toByteArray())
            assertEquals("Alex", loggedIn.sessionSelect!!.consoleUser)
            val result = handshake.selectSession(SessionSelectCommand.ASK_CONSOLE_USER, AppleHandshake.VIEWER_NAME, "dev", "secret".toByteArray())
            assertEquals(SessionSelectResult.Accepted, result)
            assertTrue(handshake.open().isEncrypted)
        }
        mac.finish()
        assertArrayEquals(SessionSelectAnswer(SessionSelectCommand.ASK_CONSOLE_USER, "Marionette").encoded, answer.get())
    }

    @Test
    fun appleButtonsAndPixels() {
        assertEquals(1, AppleEngine.appleButtons(1))
        assertEquals(2, AppleEngine.appleButtons(4))
        assertEquals(4, AppleEngine.appleButtons(2))
        assertEquals(7, AppleEngine.appleButtons(7 or 8))
        assertEquals(listOf(0xff332211.toInt()), AppleEngine.bgrxToArgb(bytes(0x11, 0x22, 0x33, 0x99), 1).toList())
    }

    /** Finding #17: an empty framebuffer and no layout is nothing to show, not a Bitmap of 0 × 0. */
    @Test
    fun anEmptyFramebufferWithoutALayoutIsNotAssumed() {
        val established = AppleHandshake.Established(
            ServerInit(0, 0, PixelFormat.BGRX, "", 0x12, null), listOf(36), true, null,
            StreamReader(java.io.ByteArrayInputStream(ByteArray(0))), ServerMessageParser(), MessageSender(ByteArrayOutputStream()),
        )
        val sink = RecordingSink()
        val engine = AppleEngine(established, sink)
        assertFalse(engine.assumeLayoutIfNoneCame())
        assertNull(sink.size)
        engine.close()
    }

    @Test
    fun inputIsHeldAfterTheLoginAndSentInOrder() {
        val sent = ByteArrayOutputStream()
        var now = 0L
        val established = AppleHandshake.Established(
            ServerInit(100, 100, PixelFormat.BGRX, "", 0x12, null), listOf(36), false, null,
            StreamReader(java.io.ByteArrayInputStream(ByteArray(0))), ServerMessageParser(), MessageSender(sent),
        )
        val engine = AppleEngine(established, RecordingSink(), clock = { now }, inputHoldNanos = 1_000)
        engine.key(0x61, true)
        engine.key(0x61, false)
        assertEquals(0, sent.size())
        assertTrue(engine.flushHeldInput())
        now = 1_000
        assertFalse(engine.flushHeldInput())
        assertArrayEquals(ClientMessage.keyEvent(0x61, true) + ClientMessage.keyEvent(0x61, false), sent.toByteArray())
    }
}

private object SessionSelectOfferResult {
    val ACCEPTED = bytes(0x00, 0x50, 0x00, 0x01, 0x00, 0x00) + ByteArray(76)
}
