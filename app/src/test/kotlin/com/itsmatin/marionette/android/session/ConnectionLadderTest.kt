// Ported from Marionette for iOS (Packages/MarionetteKit/Tests/MarionetteKitTests/LibraryTests.swift and
// SessionResilienceTests.swift), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.RecoveryAction
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeSession(override val isEncrypted: Boolean, override val isServerAuthenticated: Boolean) : LadderSession {
    var closed = false

    override fun close() {
        closed = true
    }
}

/** Rungs that answer as scripted, and remember how they were asked. */
private class Rungs(
    private val apple: () -> FakeSession,
    private val vnc: () -> FakeSession = { FakeSession(false, false) },
    private val agrees: Boolean = true,
) {
    val asked = mutableListOf<Pair<Backend, RungRequest>>()

    /** What the person was asked before a first session in clear. */
    val warnings = mutableListOf<UnencryptedReason>()

    suspend fun connect(
        own: Backend = Backend.APPLE,
        isFirstContact: Boolean = false,
        requiresServerAuthentication: Boolean = false,
        requiresEncryption: Boolean = false,
    ) = ConnectionLadder.connect(
        own, "Studio", isFirstContact, requiresServerAuthentication, requiresEncryption,
        allowUnencrypted = { warnings += it; agrees },
    ) { backend, request ->
        asked += backend to request
        if (backend == Backend.APPLE) apple() else vnc()
    }

    suspend fun failure(
        own: Backend = Backend.APPLE,
        isFirstContact: Boolean = false,
        requiresServerAuthentication: Boolean = false,
        requiresEncryption: Boolean = false,
    ): ConnectionFailure {
        try {
            connect(own, isFirstContact, requiresServerAuthentication, requiresEncryption)
        } catch (error: ConnectionException) {
            return error.failure
        }
        fail("expected a failure")
        error("unreachable")
    }
}

private fun failing(failure: ConnectionFailure): () -> FakeSession = { throw ConnectionException(failure) }

private val mac = { FakeSession(isEncrypted = true, isServerAuthenticated = true) }

class ConnectionLadderTest {
    @Test
    fun onlyProtocolFailuresFallThrough() {
        val apple = Backend.APPLE
        val vnc = Backend.VNC
        assertTrue(ConnectionLadder.shouldFallBack(ConnectionFailure.Busy(""), apple, vnc))
        assertTrue(ConnectionLadder.shouldFallBack(ConnectionFailure.UnsupportedServer(null), apple, vnc))
        assertTrue(ConnectionLadder.shouldFallBack(ConnectionFailure.OtherProtocol(null), apple, vnc))
        assertTrue(ConnectionLadder.shouldFallBack(ConnectionFailure.ProtocolViolation(null), apple, vnc))
        assertFalse(ConnectionLadder.shouldFallBack(ConnectionFailure.OtherProtocol(null), apple, apple))
        val stops = listOf(
            ConnectionFailure.Cancelled, ConnectionFailure.AuthenticationFailed(null), ConnectionFailure.Unreachable("h", ""),
            ConnectionFailure.TimedOut, ConnectionFailure.PermissionDenied(null), ConnectionFailure.ServerNotAuthenticated,
            ConnectionFailure.IdentityUnverifiable("Studio"), ConnectionFailure.NotEncrypted(null),
        )
        for (failure in stops) assertFalse("$failure", ConnectionLadder.shouldFallBack(failure, apple, vnc))
    }

    @Test
    fun theComputersOwnBackEndExplainsARefusalBetterThanThePlainerRung() {
        val refused = ConnectionLadder.Fallback(Backend.APPLE, ConnectionFailure.UnsupportedServer("the server does not encrypt the session"))
        val vague = ConnectionFailure.ProtocolViolation("this server requires the macOS Screen Sharing client")
        assertEquals(refused.failure, ConnectionLadder.explanation(vague, Backend.VNC, Backend.APPLE, listOf(refused)))
        // A plainer rung that got further (a wrong password) says something the first one could not.
        val wrong = ConnectionFailure.AuthenticationFailed(null)
        assertEquals(wrong, ConnectionLadder.explanation(wrong, Backend.VNC, Backend.APPLE, listOf(refused)))
        // Without an earlier refusal from the computer's own back end, the last failure stands.
        val busy = ConnectionLadder.Fallback(Backend.APPLE, ConnectionFailure.Busy("in use"))
        assertEquals(vague, ConnectionLadder.explanation(vague, Backend.VNC, Backend.APPLE, listOf(busy)))
    }

    @Test
    fun aWrongPasswordIsNotRetriedOnTheNextRung() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.AuthenticationFailed(null)))
        assertEquals(ConnectionFailure.AuthenticationFailed(null), rungs.failure())
        assertEquals(listOf(Backend.APPLE), rungs.asked.map { it.first })
    }

    @Test
    fun aMacThatConnectsUsesItsOwnRungAndKeepsItsBackend() = runTest {
        val rungs = Rungs(mac)
        val outcome = rungs.connect(isFirstContact = true)
        assertEquals(Backend.APPLE, outcome.backend)
        assertTrue(outcome.usesOwnProtocol)
        assertTrue(rungs.asked.single().second.isOwn)
        assertNull(ConnectionLadder.detectedBackend(outcome, Backend.APPLE, isFirstContact = true))
    }

    /** The VNC rung of a Mac asks instead of sending the Mac's password. */
    @Test
    fun theVncRungOfAMacIsNotItsOwn() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.UnsupportedServer("no SRP")))
        val outcome = rungs.connect(isFirstContact = true)
        assertEquals(Backend.VNC, outcome.backend)
        assertFalse(outcome.usesOwnProtocol)
        assertFalse(rungs.asked[1].second.isOwn)
        assertEquals(listOf(ConnectionLadder.Fallback(Backend.APPLE, ConnectionFailure.UnsupportedServer("no SRP"))), outcome.fallbacks)
        assertNull(ConnectionLadder.detectedBackend(outcome, Backend.APPLE, isFirstContact = true))
    }

    /** A computer that says on first contact that it is not a Mac is a VNC server: its own password, and remembered. */
    @Test
    fun aComputerThatIsNotAMacGoesStraightToVncWithItsOwnPassword() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        val outcome = rungs.connect(isFirstContact = true)
        assertTrue(outcome.usesOwnProtocol)
        assertTrue(rungs.asked[1].second.isOwn)
        assertEquals(Backend.VNC, ConnectionLadder.detectedBackend(outcome, Backend.APPLE, isFirstContact = true))
    }

    /**
     * On first contact nothing is known about the computer, and its first words travel in clear:
     * a Mac's can be replaced with a VNC server's. Plain VNC, with the saved password, waits for
     * the person to agree.
     */
    @Test
    fun aFirstSessionInClearWaitsForThePersonToAgree() = runTest {
        val declined = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")), agrees = false)
        assertEquals(ConnectionFailure.Cancelled, declined.failure(isFirstContact = true))
        assertEquals(listOf(UnencryptedReason.NOT_A_MAC), declined.warnings)
        assertEquals("the VNC rung never ran", listOf(Backend.APPLE), declined.asked.map { it.first })

        val agreed = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        assertEquals(Backend.VNC, agreed.connect(isFirstContact = true).backend)
        assertEquals(listOf(UnencryptedReason.NOT_A_MAC), agreed.warnings)
        assertTrue(agreed.asked[1].second.isFirstContact)

        val noSrp = Rungs(failing(ConnectionFailure.UnsupportedServer("no SRP")), agrees = false)
        assertEquals(ConnectionFailure.Cancelled, noSrp.failure(isFirstContact = true))
        assertEquals(listOf(UnencryptedReason.NO_ENCRYPTED_LOGIN), noSrp.warnings)

        // Once connected, the person has agreed before, or the marks rule the ladder.
        val known = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")), agrees = false)
        assertEquals(Backend.VNC, known.connect(isFirstContact = false).backend)
        assertTrue(known.warnings.isEmpty())
        val mac = Rungs(mac, agrees = false)
        mac.connect(isFirstContact = true)
        assertTrue("an encrypted rung needs no warning", mac.warnings.isEmpty())
    }

    /** A computer known as a Mac that answers as something else is not given the Mac's password, and stays a Mac. */
    @Test
    fun aKnownMacThatStopsAnsweringAsOneIsNotGivenItsPassword() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        val outcome = rungs.connect(isFirstContact = false)
        assertFalse(outcome.usesOwnProtocol)
        assertNull(ConnectionLadder.detectedBackend(outcome, Backend.APPLE, isFirstContact = false))
    }

    /** A computer last found to be a VNC server is asked once more whether it is a Mac. */
    @Test
    fun aKnownVncServerIsCheckedForAMacFirst() = runTest {
        val vncServer = Rungs(failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        val outcome = vncServer.connect(own = Backend.VNC)
        assertFalse(vncServer.asked[0].second.isOwn)
        assertTrue(outcome.usesOwnProtocol)
        assertNull(ConnectionLadder.detectedBackend(outcome, Backend.VNC, isFirstContact = false))

        val nowAMac = Rungs(mac)
        val macOutcome = nowAMac.connect(own = Backend.VNC)
        assertFalse("its VNC password is not sent to the Apple rung", nowAMac.asked[0].second.isOwn)
        assertEquals(Backend.APPLE, ConnectionLadder.detectedBackend(macOutcome, Backend.VNC, isFirstContact = false))
    }

    /** A computer that proved itself without encrypting (wayshare without encryption): Connect Anyway can work. */
    @Test
    fun aMacThatProvedItsIdentityIsNotTakenForAnythingWeaker() = runTest {
        for (impostor in listOf(ConnectionFailure.UnsupportedServer("no SRP"), ConnectionFailure.OtherProtocol("RFB 003.008"))) {
            val rungs = Rungs(failing(impostor))
            val failure = rungs.failure(requiresServerAuthentication = true)
            assertEquals(ConnectionFailure.IdentityUnverifiable("Studio"), failure)
            assertTrue(RecoveryAction.CONNECT_WITHOUT_VERIFYING in failure.recoveryActions)
            assertEquals("no fallback to a protocol that proves nothing", listOf(Backend.APPLE), rungs.asked.map { it.first })
            assertTrue(rungs.asked.single().second.requiresServerAuthentication)
        }
        // Connect Anyway: the same ladder without the requirement.
        assertEquals(Backend.VNC, Rungs(failing(ConnectionFailure.UnsupportedServer(null))).connect().backend)
    }

    /**
     * Finding #6: every Mac session is encrypted, so a Mac that proved itself has both marks.
     * Connect Anyway would only meet "not encrypted" on plain VNC, so it is not offered.
     */
    @Test
    fun aMacThatAlsoEncryptedBeforeOffersNoWayAroundTheCheck() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.UnsupportedServer("no SRP")))
        val failure = rungs.failure(requiresServerAuthentication = true, requiresEncryption = true)
        assertTrue(failure is ConnectionFailure.IdentityUnverifiable)
        assertFalse(RecoveryAction.CONNECT_WITHOUT_VERIFYING in failure.recoveryActions)
        assertTrue(RecoveryAction.EDIT_CONNECTION in failure.recoveryActions)
        assertEquals(listOf(Backend.APPLE), rungs.asked.map { it.first })
    }

    @Test
    fun aServerThatCannotProveItselfStopsTheLadder() = runTest {
        val rungs = Rungs(failing(ConnectionFailure.ServerNotAuthenticated))
        assertEquals(ConnectionFailure.ServerNotAuthenticated, rungs.failure(isFirstContact = true))
        assertEquals(1, rungs.asked.size)
    }

    /** Once a saved computer's sessions were encrypted at its address, nothing can talk it down to clear. */
    @Test
    fun aComputerThatEncryptedBeforeIsNeverTalkedDownToASessionInClear() = runTest {
        val inClear = FakeSession(isEncrypted = false, isServerAuthenticated = false)
        val rungs = Rungs({ inClear })
        val failure = rungs.failure(requiresEncryption = true)
        assertTrue(failure is ConnectionFailure.NotEncrypted)
        assertFalse("no way to go ahead in clear", RecoveryAction.CONNECT_WITHOUT_VERIFYING in failure.recoveryActions)
        assertTrue(inClear.closed)
        assertEquals("no fallback to plain VNC, which never encrypts", 1, rungs.asked.size)

        val stripped = Rungs(failing(ConnectionFailure.NotEncrypted("the Mac says it will not encrypt")))
        assertTrue(stripped.failure() is ConnectionFailure.NotEncrypted)
        assertEquals(1, stripped.asked.size)
    }
}
