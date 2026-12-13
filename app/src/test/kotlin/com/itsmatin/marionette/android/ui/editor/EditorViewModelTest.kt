package com.itsmatin.marionette.android.ui.editor

import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ConnectionMode
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EditorViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    @Test
    fun newComputerNeedsAValidAddressAndPort() {
        val viewModel = EditorViewModel(repository, computerId = null)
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
        val viewModel = EditorViewModel(repository, computerId = null)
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
        val viewModel = EditorViewModel(repository, computerId = null)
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

        val viewModel = EditorViewModel(repository, computerId = original.id)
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
    fun aMissingComputerClosesTheEditor() = runTest {
        val viewModel = EditorViewModel(repository, computerId = "gone")
        assertTrue(viewModel.uiState.first { !it.isLoading }.isDone)
        assertNull(repository.get("gone"))
    }
}
