package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.ard.ClientMessage
import com.itsmatin.marionette.android.ard.ClientMessageType
import com.itsmatin.marionette.android.ard.Encoding
import com.itsmatin.marionette.android.ard.PixelFormat
import com.itsmatin.marionette.android.ard.ScriptedMac
import com.itsmatin.marionette.android.ard.ServerBytes
import com.itsmatin.marionette.android.ard.SrpLogin
import com.itsmatin.marionette.android.vnc.DisconnectReason
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppleRungTest {
    private class RecordingPrompts(val answers: List<Credentials?>, val agrees: Boolean = false) : ConnectionPrompts {
        val requests = mutableListOf<CredentialRequest>()
        val warnings = mutableListOf<UnencryptedReason>()

        override suspend fun allowUnencrypted(reason: UnencryptedReason): Boolean {
            warnings += reason
            return agrees
        }

        override suspend fun credentials(request: CredentialRequest): Credentials? {
            requests += request
            return answers.getOrNull(requests.size - 1)
        }

        override fun knownPassword(fromFallbackRung: Boolean): ByteArray? = null

        override suspend fun sessionChoice(request: SessionChoiceRequest): SessionChoice? = null

        override fun waitingForRemoteUser(consoleUser: String) = Unit
    }

    private val ownRung = RungRequest(isOwn = true, requiresServerAuthentication = false, requiresEncryption = false)

    private fun connect(port: Int, prompts: ConnectionPrompts, request: RungRequest = ownRung): ConnectionFailure = runBlocking {
        try {
            AppleRung.connect("127.0.0.1", port, request, viewOnly = false, prompts = prompts)
            throw AssertionError("connected")
        } catch (error: ConnectionException) {
            error.failure
        }
    }

    @Test
    fun aServerThatIsNotAMacIsNeverAskedAbout() {
        val mac = ScriptedMac(version = "RFB 003.008\n").run { io -> io.write(version.toByteArray()) }
        val prompts = RecordingPrompts(listOf(Credentials("dev", "secret".toByteArray(), false)))
        val failure = connect(mac.port, prompts)
        mac.finish()
        assertEquals(ConnectionFailure.OtherProtocol("RFB 003.008"), failure)
        assertTrue("no question about an account", prompts.requests.isEmpty())
        assertEquals("nothing sent", 0, mac.trailing.get()!!.size)
        assertTrue(ConnectionLadder.shouldFallBack(failure, Backend.APPLE, Backend.VNC))
    }

    @Test
    fun aRejectedLoginAsksAgainOnANewConnection() {
        // The second connection is checked to be a Mac before the person is asked again.
        var served = 0
        val mac = ScriptedMac(connections = 2).run { io ->
            if (served++ == 0) {
                greet(io)
                assertFalse(serveSrp(io))
            } else {
                io.write(version.toByteArray())
            }
        }
        val prompts = RecordingPrompts(listOf(Credentials("dev", "wrong".toByteArray(), false), null))
        val failure = connect(mac.port, prompts)
        mac.finish()
        assertEquals(ConnectionFailure.Cancelled, failure)
        assertEquals(2, prompts.requests.size)
        assertFalse(prompts.requests[0].rejected)
        assertTrue(prompts.requests[1].rejected)
        assertTrue(prompts.requests.all { it.needsUsername && !it.fromFallbackRung })
        assertEquals("nothing sent on the connection the person cancelled", 0, mac.trailing.get()!!.size)
    }

    /**
     * A server of Apple's protocol that is not a Mac may choose not to encrypt, but the bit that
     * says so travels in clear. On first contact the person is asked before the session opens.
     */
    @Test
    fun aFirstSessionThatWouldNotBeEncryptedWaitsForThePerson() {
        val wayshare = ScriptedMac(
            types = listOf(36),
            accepted = ScriptedMac.APPLE_ACCEPTED - ClientMessageType.SET_ENCRYPTION,
            group = SrpLogin.group2048,
        ).run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
        }
        val prompts = RecordingPrompts(listOf(Credentials("dev", "secret".toByteArray(), false)), agrees = false)
        val failure = connect(wayshare.port, prompts, ownRung.copy(isFirstContact = true))
        wayshare.finish()
        assertEquals(ConnectionFailure.Cancelled, failure)
        assertEquals(listOf(UnencryptedReason.WILL_NOT_ENCRYPT), prompts.warnings)
        assertEquals("no prelude without consent", 0, wayshare.trailing.get()!!.size)
    }

    @Test
    fun aWholeSessionFromConnectToClose() {
        val zlibChunk = ServerBytes.deflateChunks(listOf(ByteArray(2 * 2 * 4) { if (it % 4 == 2) 0x7f else 0 }))[0]
        val layout = ServerBytes.layout(
            1440 to 900, null, 0x4,
            listOf(ServerBytes.Screen(1, 1.0, intArrayOf(0, 0, 900, 1440), intArrayOf(0, 0, 900, 1440))),
        )
        val mac = ScriptedMac().run { io ->
            greet(io)
            assertTrue(serveSrp(io))
            serveInit(io)
            val sealed = servePrelude(io, pasteboard = false)
            assertArrayEquals(ClientMessage.setPixelFormat(PixelFormat.BGRX), sealed.reader.take(20))
            assertEquals(ClientMessageType.SET_ENCODINGS, sealed.reader.u8())
            sealed.reader.skip(1)
            sealed.reader.skip(sealed.reader.u16() * 4)
            assertArrayEquals(ClientMessage.setDisplay(null), sealed.reader.take(8))
            sealed.write(ServerBytes.update(listOf(ServerBytes.rectangle(encoding = Encoding.APPLE_DISPLAY_LAYOUT, body = ServerBytes.counted16(layout)))))
            sealed.reader.take(10 + 16)
            sealed.write(ServerBytes.update(listOf(ServerBytes.rectangle(10, 20, 2, 2, Encoding.ZLIB, ServerBytes.counted32(zlibChunk)))))
        }
        val prompts = RecordingPrompts(listOf(Credentials("dev", "secret".toByteArray(), false)))
        val connection = runBlocking {
            AppleRung.connect("127.0.0.1", mac.port, ownRung, viewOnly = false, prompts = prompts)
        }
        val ended = CountDownLatch(1)
        var reason: DisconnectReason? = null
        connection.onEnded {
            reason = it
            ended.countDown()
        }
        assertTrue(connection.isEncrypted)
        assertTrue(connection.isServerAuthenticated)
        assertTrue(connection.info.isMac)
        val frame = runBlocking {
            withTimeout(10_000) { connection.frame.first { it != null && it.bitmap.getPixel(10, 20) == 0xff7f0000.toInt() } }
        }
        assertEquals(1440, frame!!.bitmap.width)
        assertEquals(1, connection.displays.value!!.screens.size)
        connection.close()
        assertTrue(ended.await(10, TimeUnit.SECONDS))
        assertEquals(DisconnectReason.UserInitiated, reason)
        mac.finish()
    }
}
