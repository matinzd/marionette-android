package com.itsmatin.marionette.android.vnc

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionFailureTest {
    private fun handshake(kind: HandshakeFailure.Kind, reason: String = "") =
        ConnectionFailure.forHandshake(HandshakeFailure(kind, reason), "studio.local")

    @Test
    fun socketErrors() {
        assertEquals(ConnectionFailure.TimedOut, ConnectionFailure.forSocket(SocketTimeoutException(), "h"))
        assertEquals(ConnectionFailure.Unreachable("h", null), ConnectionFailure.forSocket(UnknownHostException("h"), "h"))
        assertEquals(ConnectionFailure.Unreachable("h", "refused"), ConnectionFailure.forSocket(ConnectException("refused"), "h"))
        assertEquals(ConnectionFailure.Unreachable("h", "x"), ConnectionFailure.forSocket(IOException("x"), "h"))
    }

    @Test
    fun handshakeFailures() {
        assertEquals(ConnectionFailure.AuthenticationFailed(null), handshake(HandshakeFailure.Kind.REJECTED))
        assertEquals(ConnectionFailure.AuthenticationFailed("Bad"), handshake(HandshakeFailure.Kind.REJECTED, "Bad"))
        assertEquals(ConnectionFailure.AuthenticationFailed(null), handshake(HandshakeFailure.Kind.TOO_MANY_ATTEMPTS))
        assertEquals(ConnectionFailure.UnsupportedServer(null), handshake(HandshakeFailure.Kind.UNSUPPORTED_AUTHENTICATION))
        assertEquals(ConnectionFailure.AuthenticationFailed(null), handshake(HandshakeFailure.Kind.PASSWORD_NEEDED))
        assertEquals(ConnectionFailure.Unreachable("studio.local", "read (104)"), handshake(HandshakeFailure.Kind.OTHER, "read (104)"))
    }

    @Test
    fun refusalsAreSortedByWhatTheServerSaid() {
        assertEquals(ConnectionFailure.AuthenticationFailed("Too many security failures"), handshake(HandshakeFailure.Kind.REFUSED, "Too many security failures"))
        assertEquals(ConnectionFailure.UnsupportedServer("No supported security type"), ConnectionFailure.forRefusal("No supported security type"))
        assertEquals(ConnectionFailure.Busy("Server is busy"), ConnectionFailure.forRefusal("Server is busy"))
        assertEquals(ConnectionFailure.PermissionDenied("Go away"), ConnectionFailure.forRefusal("Go away"))
        assertEquals(ConnectionFailure.PermissionDenied(null), ConnectionFailure.forRefusal(""))
    }

    @Test
    fun recoveryActions() {
        assertEquals(listOf(RecoveryAction.EDIT_CREDENTIALS, RecoveryAction.RETRY), ConnectionFailure.AuthenticationFailed(null).recoveryActions)
        assertEquals(listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION), ConnectionFailure.TimedOut.recoveryActions)
        assertEquals(listOf(RecoveryAction.EDIT_CONNECTION), ConnectionFailure.UnsupportedServer(null).recoveryActions)
        assertTrue(ConnectionFailure.Cancelled.recoveryActions.isEmpty())
        assertEquals(
            listOf(RecoveryAction.RETRY, RecoveryAction.EDIT_CONNECTION, RecoveryAction.SHOW_SCREEN_SHARING_HELP),
            ConnectionFailure.Unreachable("studio.local", null).recoveryActions,
        )
        assertEquals(HelpTopic.LOCAL_NETWORK, RecoveryAction.SHOW_LOCAL_NETWORK_HELP.helpTopic)
    }

    @Test
    fun sessionEnds() {
        assertEquals(DisconnectReason.RemoteClosed(null), DisconnectReason.forEnd(SessionEnd(serverClosed = true, error = "")))
        val lost = DisconnectReason.forEnd(SessionEnd(false, "read (110: Connection timed out)"))
        assertEquals(DisconnectReason.ConnectionLost("read (110: Connection timed out)"), lost)
        assertTrue(lost.isRecoverable)
        val protocol = DisconnectReason.forEnd(SessionEnd(false, "Unknown message type 99 from VNC server"))
        assertEquals(DisconnectReason.ProtocolViolation("Unknown message type 99 from VNC server"), protocol)
        assertFalse(protocol.isRecoverable)
        assertFalse(DisconnectReason.UserInitiated.isRecoverable)
    }

    @Test
    fun reconnectionDelaysDoubleUpToTheCap() {
        val policy = ReconnectionPolicy()
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), (1..5).map { policy.delayBefore(it, random = 0.0) })
        assertEquals(500L, policy.delayBefore(1, random = 1.0))
    }
}
