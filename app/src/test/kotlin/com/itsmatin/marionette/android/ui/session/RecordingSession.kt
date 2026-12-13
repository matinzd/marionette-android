package com.itsmatin.marionette.android.ui.session

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.testSecrets
import com.itsmatin.marionette.android.session.Backend
import com.itsmatin.marionette.android.session.RemoteConnection
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import java.io.File

/** An encrypted session that keeps every input it is sent. */
class RecordingRemote(
    width: Int = 1280,
    height: Int = 800,
    sendFrame: Boolean = true,
    override val drawsPointer: Boolean = false,
) : RemoteConnection {
    val sent = mutableListOf<RemoteInput>()
    val pointer: List<RemoteInput.Pointer> get() = sent.filterIsInstance<RemoteInput.Pointer>()

    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val frameFlow = MutableStateFlow(if (sendFrame) Frame(bitmap, 1) else null)

    /** A new frame with [version]. */
    fun sendFrame(version: Long) {
        frameFlow.value = Frame(bitmap, version)
    }

    /** Sends the first frame, for a remote made with `sendFrame = false`. */
    fun sendFrame() {
        frameFlow.value = Frame(bitmap, 1)
    }

    override val isEncrypted = true
    override val isServerAuthenticated = true
    override val info = ServerInfo("Studio", width, height, isMac = true)
    override val frame: StateFlow<Frame?> = frameFlow
    val cursorFlow = MutableStateFlow<CursorShape?>(null)
    override val cursor: StateFlow<CursorShape?> = cursorFlow
    val hiddenFlow = MutableStateFlow(false)
    override val pointerHidden: StateFlow<Boolean> = hiddenFlow
    val displaysFlow = MutableStateFlow<DisplayLayout?>(null)
    override val displays: StateFlow<DisplayLayout?> = displaysFlow
    val selected = mutableListOf<Long?>()
    override val supportsClipboard = false
    override var heardAt: Long? = null
    override var roundTripMillis: Int? = null

    override fun onEnded(handler: (DisconnectReason) -> Unit) = Unit

    override fun onClipboard(handler: (String) -> Unit) = Unit

    override fun send(input: RemoteInput) {
        sent += input
    }

    override fun selectDisplay(id: Long?) {
        selected += id
    }

    override fun close() = Unit
}

/**
 * A connected session with [remote], laid out in a [width]×[height] view. Waits for what the
 * connection writes to the library, so nothing writes after the test's database closes.
 */
suspend fun TestScope.connectedSession(
    repository: ComputerRepository,
    folder: File,
    remote: RecordingRemote,
    width: Float = 1280f,
    height: Float = 800f,
    viewOnly: Boolean = false,
    preferences: AppPreferences = AppPreferences(),
): SessionViewModel {
    val computer = repository.add("Studio", ComputerConfig(host = "studio.local", backend = Backend.APPLE, viewOnly = viewOnly))
    val viewModel = SessionViewModel(
        repository,
        testSecrets(folder),
        ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java),
        computer.id,
        loadPreferences = { preferences },
    ) { _, _, _, _ -> remote }
    viewModel.uiState.first { it.status == SessionStatus.Connected }
    repository.computers.first { list -> list.single { it.id == computer.id }.lastConnected != null }
    viewModel.layout(width, height)
    return viewModel
}
