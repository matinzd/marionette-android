package com.itsmatin.marionette.android.ui.editor

import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ConnectionMode
import com.itsmatin.marionette.android.data.FakeCipher
import com.itsmatin.marionette.android.data.SecretCipher
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.session.Backend
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
class EditorViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)
    private val secrets by lazy {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        SecretStore(PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "secrets.preferences_pb") }, FakeCipher())
    }

    @After
    fun closeDb() = db.close()

    @Test
    fun newComputerNeedsAValidAddressAndPort() {
        val viewModel = EditorViewModel(repository, secrets, computerId = null)
        val empty = viewModel.uiState.value
        assertTrue(empty.isNew)
        assertFalse(empty.canSave)
        assertFalse("no problem shown before anything is typed", empty.showsAddressProblem)

        viewModel.edit { it.copy(address = "two words") }
        assertTrue(viewModel.uiState.value.showsAddressProblem)
        assertFalse(viewModel.uiState.value.canSave)

        viewModel.edit { it.copy(address = "studio.local", port = "70000") }
        assertFalse(viewModel.uiState.value.isPortValid)
        assertFalse(viewModel.uiState.value.canSave)

        viewModel.edit { it.copy(port = "") }
        assertTrue(viewModel.uiState.value.canSave)
        assertEquals("studio.local", viewModel.uiState.value.namePlaceholder)
    }

    @Test
    fun commitAddressSplitsUserHostAndPort() {
        val viewModel = EditorViewModel(repository, secrets, computerId = null)
        viewModel.edit { it.copy(address = "vnc://alex@studio.local:5901") }
        viewModel.commitAddress()
        val fields = viewModel.uiState.value.fields
        assertEquals("studio.local", fields.address)
        assertEquals("5901", fields.port)
        assertEquals("alex", fields.username)

        // A user name already typed is kept.
        viewModel.edit { it.copy(address = "sam@other.local", username = "alex") }
        viewModel.commitAddress()
        assertEquals("alex", viewModel.uiState.value.fields.username)
    }

    @Test
    fun savingANewComputerStoresTheResolvedSettings() = runTest {
        val viewModel = EditorViewModel(repository, secrets, computerId = null)
        viewModel.edit {
            it.copy(address = " alex@studio.local:5901 ", name = "  Studio ", mode = ConnectionMode.STANDARD, shareClipboard = false)
        }
        viewModel.save()
        viewModel.uiState.first { it.isDone }

        val saved = repository.computers.first().single()
        assertEquals("Studio", saved.name)
        assertEquals(
            ComputerConfig(host = "studio.local", port = 5901, username = "alex", mode = ConnectionMode.STANDARD, shareClipboard = false),
            saved.config,
        )
    }

    @Test
    fun editingLoadsTracksChangesAndKeepsTheRowsOtherColumns() = runTest {
        val original = repository.add("Mini", ComputerConfig(host = "mini.local", port = 5902))
        repository.update(original.copy(lastConnected = 42, lastMode = "standard"))

        val viewModel = EditorViewModel(repository, secrets, computerId = original.id)
        val loaded = viewModel.uiState.first { !it.isLoading }
        assertEquals(EditorFields(address = "mini.local", name = "Mini", port = "5902"), loaded.fields)
        assertFalse(loaded.hasChanges)

        viewModel.edit { it.copy(viewOnly = true) }
        assertTrue(viewModel.uiState.value.hasChanges)
        viewModel.save()
        viewModel.uiState.first { it.isDone }

        val saved = repository.get(original.id)
        assertEquals(
            Computer(original.id, "Mini", original.createdAt, 42, "standard", ComputerConfig(host = "mini.local", port = 5902, viewOnly = true)),
            saved,
        )
    }

    @Test
    fun aTypedPasswordIsSavedOutsideTheConfig() = runTest {
        val viewModel = EditorViewModel(repository, secrets, computerId = null)
        viewModel.edit { it.copy(address = "studio.local", password = "hunter22") }
        viewModel.save()
        viewModel.uiState.first { it.isDone }

        val saved = repository.computers.first().single()
        assertEquals(ComputerConfig(host = "studio.local"), saved.config)
        assertArrayEquals("hunter22".toByteArray(), secrets.password(saved))

        val editor = EditorViewModel(repository, secrets, computerId = saved.id)
        val loaded = editor.uiState.first { !it.isLoading }
        assertEquals(SecretStore.Status.SAVED, loaded.passwordStatus)
        assertEquals("", loaded.fields.password)
    }

    /**
     * Finding #12: what a session found out about the old address (that it is a Mac, that it was
     * reached) says nothing about the new one, so it is first contact again.
     */
    @Test
    fun changingTheAddressForgetsTheSavedPassword() = runTest {
        val added = repository.add("Mini", ComputerConfig(host = "mini.local", backend = Backend.APPLE))
        repository.markConnected(added.id, "apple")
        val original = repository.get(added.id)!!
        secrets.savePassword(original, "pw".toByteArray(), protected = false)

        val viewModel = EditorViewModel(repository, secrets, computerId = original.id)
        viewModel.uiState.first { !it.isLoading }
        viewModel.edit { it.copy(port = "5901") }
        assertTrue(viewModel.uiState.value.addressChanged)
        viewModel.save()
        viewModel.uiState.first { it.isDone }

        val moved = repository.get(original.id)!!
        assertNull(secrets.password(moved))
        assertEquals(SecretStore.Status.NONE, secrets.status(original))
        assertTrue(moved.isFirstContact)
        assertNull(moved.lastMode)
        assertNull(moved.config.backend)
    }

    /** Finding #9: the Keystore throws IllegalStateException when the screen lock went away; the editor says so. */
    @Test
    fun aKeystoreThatRefusesToMakeAKeyIsReportedNotThrown() = runTest {
        val refusing = object : SecretCipher {
            override fun encrypt(plain: ByteArray, protected: Boolean): ByteArray = throw IllegalStateException("no secure lock screen")

            override fun decrypt(sealed: ByteArray, protected: Boolean): ByteArray = throw IllegalStateException("no secure lock screen")
        }
        val store = SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "refusing.preferences_pb") }, refusing)
        val viewModel = EditorViewModel(repository, store, computerId = null)
        viewModel.edit { it.copy(address = "studio.local", password = "pw", protectPassword = true) }
        viewModel.save()
        val state = viewModel.uiState.first { it.passwordFailed || it.isDone }
        assertTrue(state.passwordFailed)
    }

    @Test
    fun aMissingComputerClosesTheEditor() = runTest {
        val viewModel = EditorViewModel(repository, secrets, computerId = "gone")
        assertTrue(viewModel.uiState.first { !it.isLoading }.isDone)
        assertNull(repository.get("gone"))
    }
}
