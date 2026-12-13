package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.ard.ScriptedMac
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleRungTest {
    private class RecordingPrompts(val answers: List<Credentials?>) : ConnectionPrompts {
        val requests = mutableListOf<CredentialRequest>()

        override suspend fun credentials(request: CredentialRequest): Credentials? {
            requests += request
            return answers.getOrNull(requests.size - 1)
        }

        override fun knownPassword(fromFallbackRung: Boolean): ByteArray? = null

        override suspend fun sessionChoice(request: SessionChoiceRequest): SessionChoice? = null

        override fun waitingForRemoteUser(consoleUser: String) = Unit
    }

    private val ownRung = RungRequest(isOwn = true, requiresServerAuthentication = false, requiresEncryption = false)

    private fun connect(port: Int, prompts: ConnectionPrompts): ConnectionFailure = runBlocking {
        try {
            AppleRung.connect("127.0.0.1", port, ownRung, viewOnly = false, shareClipboard = false, prompts = prompts)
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
}
