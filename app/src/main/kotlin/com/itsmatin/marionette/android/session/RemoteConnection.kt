package com.itsmatin.marionette.android.session

import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A connected session, whichever protocol carries it. */
interface RemoteConnection : LadderSession {
    val info: ServerInfo

    val frame: StateFlow<Frame?>

    /** The pointer's shape to draw, or `null` when the server draws it into the picture or hides it. */
    val cursor: StateFlow<CursorShape?>

    /** The Mac hid its pointer (while typing, or in a video): nothing is drawn for it. */
    val pointerHidden: StateFlow<Boolean> get() = NEVER_HIDDEN

    /** The server paints its own pointer into the picture, so the app draws none over it. */
    val drawsPointer: Boolean get() = false

    /** Screen updates so far in this session, for the updates a second shown in More. */
    val screenUpdates: Long get() = frame.value?.version ?: 0

    /**
     * When the server last sent anything, on the `System.nanoTime()` clock; `null` when nothing
     * is watched (the demo). A long silence means a weak link: each protocol makes sure a healthy
     * server is never silent that long, even on a still screen.
     */
    val heardAt: Long? get() = null

    /** The last measured round trip, in milliseconds; `null` until one is measured. */
    val roundTripMillis: Int? get() = null

    /** The protocol gives a way to measure a round trip. */
    val measuresRoundTrip: Boolean get() = false

    /** The server's screens; `null` when it does not say. */
    val displays: StateFlow<DisplayLayout?>

    /** Plain text goes to and from the server's clipboard. */
    val supportsClipboard: Boolean

    /** Called once, from any thread, when the session ends. */
    fun onEnded(handler: (DisconnectReason) -> Unit)

    /** Called from any thread with text the server put on its clipboard. */
    fun onClipboard(handler: (String) -> Unit)

    fun send(input: RemoteInput)

    /** Shows one display, or all of them with `null`. */
    fun selectDisplay(id: Long?)

    /** Stops pushed updates while the app is in the background, or starts them again. */
    fun setSuspended(suspended: Boolean) = Unit
}

private val NEVER_HIDDEN: StateFlow<Boolean> = MutableStateFlow(false)

/** What the sign-in dialog asks for. */
data class CredentialRequest(
    val attempt: Int,
    /** The last name and password were not accepted. */
    val rejected: Boolean,
    /**
     * The rung does not speak the computer's own protocol (plain VNC for a Mac): its saved
     * password is not offered, and nothing typed is saved.
     */
    val fromFallbackRung: Boolean,
    /** An account login (a Mac's): the user name is asked for too. */
    val needsUsername: Boolean,
)

class Credentials(val username: String, val password: ByteArray, val remember: Boolean)

/** How to share a Mac that someone else is using. */
enum class SessionChoice { ASK_TO_SHARE, LOG_IN_AS_SELF }

data class SessionChoiceRequest(
    val consoleUser: String,
    val choices: List<SessionChoice>,
    /** The person at the Mac turned the last request down. */
    val declined: Boolean,
)

/** Why a first session with a computer would not be encrypted. */
enum class UnencryptedReason {
    /** Its first words say it is a plain VNC server, not a Mac. */
    NOT_A_MAC,

    /** It answered as a Mac, but offered no login that encrypts, so only plain VNC is left. */
    NO_ENCRYPTED_LOGIN,

    /** It speaks Apple's protocol but is not a Mac (wayshare) and will not encrypt. */
    WILL_NOT_ENCRYPT,
}

/** The questions a connection asks while it is made. Each returns `null` when the person cancels. */
interface ConnectionPrompts {
    /**
     * A name and password: on a rung of the computer's own protocol, at the first attempt, the
     * ones saved or typed earlier in this session, without asking; otherwise asked for.
     */
    suspend fun credentials(request: CredentialRequest): Credentials?

    /** A password known without asking, to try first on a server that may need none. */
    fun knownPassword(fromFallbackRung: Boolean): ByteArray?

    suspend fun sessionChoice(request: SessionChoiceRequest): SessionChoice?

    /** The Mac is asking the person at its display. */
    fun waitingForRemoteUser(consoleUser: String)

    /**
     * A first session with a computer would not be encrypted, and nothing has proved that this is
     * the computer's own choice: something on the network could have removed the encryption.
     * Returns whether the person agrees to go ahead.
     */
    suspend fun allowUnencrypted(reason: UnencryptedReason): Boolean
}
