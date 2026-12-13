package com.itsmatin.marionette.android.ui.library

import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    @Test
    fun startsLoadingThenShowsAnEmptyLibrary() = runTest {
        val viewModel = LibraryViewModel(repository)
        assertTrue(viewModel.uiState.value.isLoading)
        assertEquals(emptyList<Any>(), viewModel.uiState.first { !it.isLoading }.computers)
    }

    @Test
    fun showsSavedComputersAndFollowsDuplicateAndDelete() = runTest {
        repository.add("Studio", ComputerConfig(host = "studio.local"))
        val viewModel = LibraryViewModel(repository)
        assertEquals(listOf("Studio"), viewModel.uiState.first { !it.isLoading }.computers.map { it.displayName })

        viewModel.duplicate("id-1")
        val withCopy = viewModel.uiState.first { it.computers.size == 2 }
        assertEquals(listOf("Studio", "Studio Copy"), withCopy.computers.map { it.displayName })

        viewModel.delete("id-1")
        val afterDelete = viewModel.uiState.first { it.computers.size == 1 }
        assertEquals(listOf("Studio Copy"), afterDelete.computers.map { it.displayName })
    }
}
