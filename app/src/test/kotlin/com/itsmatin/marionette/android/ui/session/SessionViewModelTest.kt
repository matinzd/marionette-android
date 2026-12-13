package com.itsmatin.marionette.android.ui.session

import android.content.ClipboardManager
import android.content.Context
import android.security.keystore.UserNotAuthenticatedException
import androidx.test.core.app.ApplicationProvider
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.FakeCipher
import com.itsmatin.marionette.android.data.SecretCipher
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.data.testSecrets
import com.itsmatin.marionette.android.session.Backend
import com.itsmatin.marionette.android.session.ConnectionException
import com.itsmatin.marionette.android.session.ConnectionPrompts
import com.itsmatin.marionette.android.session.CredentialRequest
import com.itsmatin.marionette.android.session.RemoteConnection
import com.itsmatin.marionette.android.session.RungRequest
import com.itsmatin.marionette.android.session.UnencryptedReason
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RecoveryAction
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeRemote(override val isEncrypted: Boolean, override val isServerAuthenticated: Boolean) : RemoteConnection {
    val suspensions = mutableListOf<Boolean>()
    var endHandler: ((DisconnectReason) -> Unit)? = null

    override fun setSuspended(suspended: Boolean) {
        suspensions += suspended
    }

    override val info = ServerInfo("Studio", 10, 10, isMac = isEncrypted)
    override val frame: StateFlow<Frame?> = MutableStateFlow(null)
    override val cursor: StateFlow<CursorShape?> = MutableStateFlow(null)
    override val displays: StateFlow<DisplayLayout?> = MutableStateFlow(null)
    override val supportsClipboard = false

    override fun onEnded(handler: (DisconnectReason) -> Unit) {
        endHandler = handler
    }

    override fun onClipboard(handler: (String) -> Unit) = Unit

    override fun send(input: RemoteInput) = Unit

    override fun selectDisplay(id: Long?) = Unit

    override fun close() = Unit
}

/** The session's ladder with scripted rungs instead of the network. */
@RunWith(RobolectricTestRunner::class)
class SessionViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)
    private val clipboard = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)

    /** How each rung was asked, and the password it was given without asking. */
    private val asked = mutableListOf<Triple<Backend, RungRequest, ByteArray?>>()

    @After
    fun closeDb() = db.close()

    private fun TestScope.session(
        computer: Computer,
        secrets: SecretStore,
        apple: () -> RemoteConnection,
        vnc: () -> RemoteConnection = { FakeRemote(isEncrypted = false, isServerAuthenticated = false) },
    ) = SessionViewModel(repository, secrets, clipboard, computer.id) { _, backend, request, prompts: ConnectionPrompts ->
        asked += Triple(backend, request, prompts.knownPassword(!request.isOwn))
        if (backend == Backend.APPLE) apple() else vnc()
    }

    /** Waits for what a connection writes to the library, so nothing writes after the database closes. */
    private suspend fun settled(computer: Computer) {
        repository.computers.first { list -> list.single { it.id == computer.id }.lastConnected != null }
    }

    private fun failing(failure: ConnectionFailure): () -> RemoteConnection = { throw ConnectionException(failure) }

    /**
     * Finding #2: a first contact whose version line says plain VNC may be a Mac with its words
     * changed on the way. Its saved password waits for the person to agree.
     */
    @Test
    fun aSavedPasswordGoesToPlainVncOnlyAfterThePersonAgrees() = runTest {
        val secrets = testSecrets(folder.root)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", username = "dev"))
        secrets.savePassword(computer, "mac-password".toByteArray(), protected = false)

        val declined = session(computer, secrets, failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        assertEquals(UnencryptedReason.NOT_A_MAC, declined.uiState.first { it.unencryptedWarning != null }.unencryptedWarning)
        declined.answerUnencrypted(false)
        val failed = declined.uiState.first { it.status is SessionStatus.Failed }.status as SessionStatus.Failed
        assertTrue(failed.failure is ConnectionFailure.NotEncrypted)
        assertEquals("plain VNC never ran", listOf(Backend.APPLE), asked.map { it.first })
        assertNull(repository.get(computer.id)?.lastConnected)

        asked.clear()
        val agreed = session(computer, secrets, failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        agreed.uiState.first { it.unencryptedWarning != null }
        agreed.answerUnencrypted(true)
        agreed.uiState.first { it.status == SessionStatus.Connected }
        val (backend, request, password) = asked.last()
        assertEquals(Backend.VNC, backend)
        assertTrue(request.isOwn)
        assertArrayEquals("mac-password".toByteArray(), password)
        settled(computer)
        assertEquals(Backend.VNC, repository.get(computer.id)?.config?.backend)
    }

    /**
     * "This Mac did not accept Apple's encrypted login" is for a Mac on the fallback rung, not for
     * a server whose first words showed it is not a Mac.
     */
    @Test
    fun theMacFallbackNoticeShowsOnlyForAMac() = runTest {
        val secrets = testSecrets(folder.root)
        val server = repository.add("Linux", ComputerConfig(host = "linux.local"))
        val notMac = session(server, secrets, failing(ConnectionFailure.OtherProtocol("RFB 003.008")))
        notMac.uiState.first { it.unencryptedWarning != null }
        notMac.answerUnencrypted(true)
        assertFalse(notMac.uiState.first { it.status == SessionStatus.Connected }.unencryptedFallback)
        settled(server)

        val mac = repository.add("Studio", ComputerConfig(host = "studio.local"))
        val noSrp = session(mac, secrets, failing(ConnectionFailure.UnsupportedServer("no SRP")))
        noSrp.uiState.first { it.unencryptedWarning != null }
        noSrp.answerUnencrypted(true)
        assertTrue(noSrp.uiState.first { it.status == SessionStatus.Connected }.unencryptedFallback)
        settled(mac)
    }

    /** A sign-in the person cancelled is not a wrong password, but it still offers a way to try again. */
    @Test
    fun aCancelledSignInIsNotAWrongPassword() = runTest {
        val secrets = testSecrets(folder.root)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", backend = Backend.APPLE))
        val viewModel = SessionViewModel(repository, secrets, clipboard, computer.id) { _, _, request, prompts ->
            prompts.credentials(CredentialRequest(1, rejected = false, !request.isOwn, needsUsername = true))
                ?: throw ConnectionException(ConnectionFailure.Cancelled)
            FakeRemote(isEncrypted = true, isServerAuthenticated = true)
        }
        viewModel.uiState.first { it.credentialPrompt != null }
        viewModel.cancelCredentials()
        val failed = viewModel.uiState.first { it.status is SessionStatus.Failed }.status as SessionStatus.Failed
        assertEquals(ConnectionFailure.AuthenticationFailed(null, cancelled = true), failed.failure)
        assertEquals(listOf(RecoveryAction.EDIT_CREDENTIALS, RecoveryAction.RETRY), failed.failure.recoveryActions)
    }

    /** Finding #6: a Mac that proved itself has both marks, and plain VNC never encrypts. */
    @Test
    fun aMacThatEncryptedBeforeIsNotOfferedConnectAnyway() = runTest {
        val secrets = testSecrets(folder.root)
        val added = repository.add("Studio", ComputerConfig(host = "studio.local", username = "dev", backend = Backend.APPLE))
        repository.markConnected(added.id, "apple")
        val computer = repository.get(added.id)!!
        secrets.setMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
        secrets.setMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE)

        val viewModel = session(computer, secrets, failing(ConnectionFailure.UnsupportedServer("no SRP")))
        val failed = viewModel.uiState.first { it.status is SessionStatus.Failed }.status as SessionStatus.Failed
        assertEquals(ConnectionFailure.IdentityUnverifiable("Studio", encryptedBefore = true), failed.failure)
        assertTrue(RecoveryAction.CONNECT_WITHOUT_VERIFYING !in failed.failure.recoveryActions)
        assertEquals("plain VNC never ran", listOf(Backend.APPLE), asked.map { it.first })
    }

    /**
     * Finding #9: the protected key's unlock lasts 30 seconds, so saving a replacement typed later
     * can fail. The person is told, and the saved password that was turned down is not kept.
     */
    @Test
    fun aReplacementThatCannotBeSavedStillDropsTheRejectedPassword() = runTest {
        val cipher = object : SecretCipher {
            val inner = FakeCipher()
            var unlockExpired = false

            override fun encrypt(plain: ByteArray, protected: Boolean): ByteArray {
                if (protected && unlockExpired) throw UserNotAuthenticatedException()
                return inner.encrypt(plain, protected)
            }

            override fun decrypt(sealed: ByteArray, protected: Boolean): ByteArray = inner.decrypt(sealed, protected)
        }
        val secrets = testSecrets(folder.root, cipher)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", username = "dev", backend = Backend.APPLE))
        secrets.savePassword(computer, "old".toByteArray(), protected = true)
        cipher.unlockExpired = true

        val viewModel = SessionViewModel(repository, secrets, clipboard, computer.id) { _, _, request, prompts ->
            val saved = prompts.credentials(CredentialRequest(1, rejected = false, !request.isOwn, needsUsername = true))!!
            assertArrayEquals("old".toByteArray(), saved.password)
            // The Mac turns it down; the person types the new one.
            prompts.credentials(CredentialRequest(2, rejected = true, !request.isOwn, needsUsername = true))
            FakeRemote(isEncrypted = true, isServerAuthenticated = true)
        }
        viewModel.uiState.first { it.needsUnlock }
        viewModel.unlocked(true)
        viewModel.uiState.first { it.credentialPrompt != null }
        viewModel.submitCredentials("dev", "new", remember = true)
        val connected = viewModel.uiState.first { it.status == SessionStatus.Connected && it.passwordNotSaved }
        assertTrue(connected.passwordNotSaved)
        settled(computer)
        assertEquals(SecretStore.Status.NONE, secrets.status(computer))
    }

    /**
     * Finding #16: the grace period ends any session work in the background, not only a session
     * that is connected, and a connected one stops the Mac's pushed pictures meanwhile.
     */
    @Test
    fun theBackgroundGraceEndsAnAttemptAndPausesASession() = runTest {
        val secrets = testSecrets(folder.root)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", backend = Backend.APPLE))
        var attempts = 0
        val firstStarted = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val remote = FakeRemote(isEncrypted = true, isServerAuthenticated = true)
        val viewModel = SessionViewModel(repository, secrets, clipboard, computer.id) { _, _, _, _ ->
            if (++attempts == 1) {
                firstStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
            remote
        }
        firstStarted.await()
        viewModel.onBackground()
        advanceTimeBy(26_000)
        cancelled.await()

        viewModel.onForeground()
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        settled(computer)
        assertEquals(2, attempts)

        viewModel.onBackground()
        viewModel.onForeground()
        assertEquals(listOf(true, false), remote.suspensions)
    }

    /**
     * Finding #16: a real rung reports a cancel as a closed socket, a ConnectionException, not a
     * CancellationException. A reconnection ended by the background grace must not go on.
     */
    @Test
    fun aReconnectionEndedInTheBackgroundDoesNotStartAnother() = runTest {
        val secrets = testSecrets(folder.root)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", backend = Backend.APPLE))
        val remote = FakeRemote(isEncrypted = true, isServerAuthenticated = true)
        var attempts = 0
        val reconnecting = CompletableDeferred<Unit>()
        val viewModel = SessionViewModel(repository, secrets, clipboard, computer.id) { _, _, _, _ ->
            if (++attempts == 1) return@SessionViewModel remote
            reconnecting.complete(Unit)
            try {
                awaitCancellation()
            } catch (_: kotlinx.coroutines.CancellationException) {
                // What AppleRung does when its socket is closed under it.
                throw ConnectionException(ConnectionFailure.Unreachable("studio.local", "Socket closed"))
            }
        }
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        settled(computer)
        remote.endHandler!!.invoke(DisconnectReason.ConnectionLost("gone"))
        advanceTimeBy(10_000)
        reconnecting.await()

        viewModel.onBackground()
        advanceTimeBy(26_000)
        advanceTimeBy(60_000)
        assertEquals("no attempt after the grace period", 2, attempts)
        assertEquals(SessionStatus.Connecting, viewModel.uiState.value.status)
    }

    /** A plain VNC session, agreed to on first contact. */
    private suspend fun TestScope.plainVncSession(talkBack: Boolean = false, remote: FakeRemote = FakeRemote(false, false)): Pair<SessionViewModel, Computer> {
        val computer = repository.add("Linux", ComputerConfig(host = "linux.local"))
        val viewModel = SessionViewModel(repository, testSecrets(folder.root), clipboard, computer.id, touchExploration = { talkBack }) { _, backend, _, _ ->
            if (backend == Backend.APPLE) throw ConnectionException(ConnectionFailure.OtherProtocol("RFB 003.008")) else remote
        }
        viewModel.uiState.first { it.unencryptedWarning != null }
        viewModel.answerUnencrypted(true)
        viewModel.uiState.first { it.status == SessionStatus.Connected }
        return viewModel to computer
    }

    /** "Not Secure" shows in full for a few seconds, then only as the strip's icon, which stays. */
    @Test
    fun theNotSecureBannerGivesWayToTheIcon() = runTest {
        val (viewModel, computer) = plainVncSession()
        assertTrue(viewModel.uiState.value.isNotSecure)
        assertTrue(viewModel.uiState.value.notSecureBanner)
        advanceTimeBy(SessionViewModel.NOT_SECURE_BANNER_MS - 1)
        assertTrue(viewModel.uiState.value.notSecureBanner)
        advanceTimeBy(2)
        assertFalse(viewModel.uiState.value.notSecureBanner)
        assertTrue("the icon stays", viewModel.uiState.value.isNotSecure)
        settled(computer)
    }

    /** With TalkBack on, the banner stays long enough to be heard and found. */
    @Test
    fun theNotSecureBannerStaysLongerWithTalkBack() = runTest {
        val (viewModel, computer) = plainVncSession(talkBack = true)
        advanceTimeBy(SessionViewModel.NOT_SECURE_BANNER_MS + 1)
        assertTrue(viewModel.uiState.value.notSecureBanner)
        advanceTimeBy(SessionViewModel.NOT_SECURE_BANNER_TALKBACK_MS - SessionViewModel.NOT_SECURE_BANNER_MS)
        assertFalse(viewModel.uiState.value.notSecureBanner)
        assertTrue(viewModel.uiState.value.isNotSecure)
        settled(computer)
    }

    /** A reconnection keeps the icon but does not show the banner again. */
    @Test
    fun aReconnectionDoesNotShowTheNotSecureBannerAgain() = runTest {
        val remote = FakeRemote(isEncrypted = false, isServerAuthenticated = false)
        val (viewModel, computer) = plainVncSession(remote = remote)
        settled(computer)
        advanceTimeBy(SessionViewModel.NOT_SECURE_BANNER_MS + 1)
        remote.endHandler!!.invoke(DisconnectReason.ConnectionLost("gone"))
        assertFalse("no icon while reconnecting", viewModel.uiState.value.isNotSecure)
        val again = viewModel.uiState.first { it.status == SessionStatus.Connected }
        assertTrue(again.isNotSecure)
        assertFalse(again.notSecureBanner)
    }

    /** An encrypted session shows neither the banner nor the icon. */
    @Test
    fun anEncryptedSessionIsNotFlagged() = runTest {
        val secrets = testSecrets(folder.root)
        val computer = repository.add("Studio", ComputerConfig(host = "studio.local", backend = Backend.APPLE))
        val viewModel = session(computer, secrets, apple = { FakeRemote(isEncrypted = true, isServerAuthenticated = true) })
        val state = viewModel.uiState.first { it.status == SessionStatus.Connected }
        assertFalse(state.isNotSecure)
        assertFalse(state.notSecureBanner)
        settled(computer)
        advanceTimeBy(SessionViewModel.NOT_SECURE_BANNER_TALKBACK_MS)
        assertFalse(viewModel.uiState.value.notSecureBanner)
    }
}
