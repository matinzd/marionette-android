package com.itsmatin.marionette.android.ui.library

import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ThumbnailStore
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.discovery.AdvertisedService
import com.itsmatin.marionette.android.discovery.BrowseEvent
import com.itsmatin.marionette.android.discovery.DiscoveredComputer
import com.itsmatin.marionette.android.discovery.Discovery
import com.itsmatin.marionette.android.discovery.ServiceAddress
import com.itsmatin.marionette.android.discovery.ServiceBrowser
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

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

    @Test
    fun foundMachinesThatAreSavedShowAsOnlineAndTheRestAsDiscovered() {
        val saved = listOf(
            Computer("a", "Studio", 0, config = ComputerConfig(host = "192.168.1.20")),
            Computer("b", "Laptop", 1, config = ComputerConfig(host = "laptop.example.com")),
        )
        val found = listOf(
            DiscoveredComputer("Studio", "192.168.1.20", 5900),
            DiscoveredComputer("Kitchen iMac", "192.168.1.31", 5900),
        )
        val state = LibraryViewModel.state(saved, found, DiscoveryStatus.SEARCHING)
        assertEquals(setOf("a"), state.onlineIds)
        assertEquals(listOf("Kitchen iMac"), state.discovered.map { it.name })
    }

    @Test
    fun addingAFoundMachineSavesItWithItsNameAndPort() = runTest {
        val viewModel = LibraryViewModel(repository)
        var added: String? = null
        viewModel.add(DiscoveredComputer("Kitchen iMac", "192.168.1.31", 5900)) { added = it }
        viewModel.add(DiscoveredComputer("Pi", "192.168.1.40", 5901))
        val computers = viewModel.uiState.first { it.computers.size == 2 }.computers
        assertEquals("id-1", added)
        assertEquals(listOf("Kitchen iMac", "Pi"), computers.map { it.name })
        assertEquals(listOf(null, 5901), computers.map { it.config.port })
        assertEquals("192.168.1.31", computers[0].config.host)
    }

    @Test
    fun thumbnailsAreShownAndGoWithTheirComputer() = runTest {
        val store = ThumbnailStore(folder.newFolder("thumbnails"))
        repository.add("Studio", ComputerConfig(host = "studio.local"))
        store.file("id-1").writeBytes(byteArrayOf(1))
        val viewModel = LibraryViewModel(repository, thumbnails = store)
        assertEquals(store.file("id-1"), viewModel.uiState.first { !it.isLoading }.thumbnails["id-1"])

        viewModel.delete("id-1")
        store.version.first { it == 1L }
        assertFalse(store.file("id-1").exists())
    }

    @Test
    fun theDemoIsAddedAsTheAddressDemo() = runTest {
        val viewModel = LibraryViewModel(repository)
        var added: String? = null
        viewModel.addDemo { added = it }
        val demo = viewModel.uiState.first { it.computers.isNotEmpty() }.computers.single()
        assertEquals(demo.id, added)
        assertTrue(demo.isDemo)
    }

    /** A network that answers with [events], then stays quiet (or ends, with [ends]). */
    private class ScriptedBrowser(private val events: List<BrowseEvent>, private val ends: Boolean = false) : ServiceBrowser {
        var browses = 0

        override fun browse(type: String): Flow<BrowseEvent> = flow {
            browses++
            events.forEach { emit(it) }
            if (!ends) awaitCancellation()
        }

        override suspend fun resolve(service: AdvertisedService) = ServiceAddress("192.168.1.31", 5900, "Kitchen-iMac.local")
    }

    @Test
    fun discoveryShowsFoundMachinesAndStopsCleanly() = runTest {
        val browser = ScriptedBrowser(listOf(BrowseEvent.Found(AdvertisedService("Kitchen iMac", "_rfb._tcp"))))
        val viewModel = LibraryViewModel(repository, discovery = Discovery(browser))
        viewModel.startDiscovery()
        val searching = viewModel.uiState.first { it.discovered.isNotEmpty() }
        assertEquals(DiscoveryStatus.SEARCHING, searching.discovery)
        assertEquals(listOf("Kitchen iMac"), searching.discovered.map { it.name })

        viewModel.stopDiscovery()
        val stopped = viewModel.uiState.first { it.discovery == DiscoveryStatus.IDLE }
        assertTrue(stopped.discovered.isEmpty())
    }

    @Test
    fun aDeniedPermissionEndsTheSearchForGood() = runTest {
        val browser = ScriptedBrowser(listOf(BrowseEvent.PermissionDenied), ends = true)
        val viewModel = LibraryViewModel(repository, discovery = Discovery(browser), retryDelayMillis = 1)
        viewModel.startDiscovery()
        assertEquals(DiscoveryStatus.DENIED, viewModel.uiState.first { it.discovery == DiscoveryStatus.DENIED }.discovery)
        advanceUntilIdle()
        assertEquals("not tried again", 1, browser.browses)
    }

    @Test
    fun aSavedLocalNameMatchesTheMachineFoundByAddress() {
        val saved = listOf(Computer("a", "Kitchen", 0, config = ComputerConfig(host = "kitchen-imac.local")))
        val found = listOf(DiscoveredComputer("Kitchen iMac", "192.168.1.31", 5900, hostName = "Kitchen-iMac.local."))
        val state = LibraryViewModel.state(saved, found, DiscoveryStatus.SEARCHING)
        assertEquals(setOf("a"), state.onlineIds)
        assertTrue(state.discovered.isEmpty())
    }
}
