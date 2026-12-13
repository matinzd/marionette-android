package com.itsmatin.marionette.android.discovery

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A browser the test drives: events go in through [events]; resolves answer from [addresses]. */
private class FakeBrowser : ServiceBrowser {
    val events = Channel<BrowseEvent>(Channel.UNLIMITED)
    val addresses = mutableMapOf<String, ServiceAddress?>()
    val resolves = mutableListOf<String>()

    override fun browse(type: String): Flow<BrowseEvent> = events.consumeAsFlow()

    override suspend fun resolve(service: AdvertisedService): ServiceAddress? {
        resolves += service.name
        return addresses[service.name]
    }
}

private fun service(name: String) = AdvertisedService(name, "_rfb._tcp")

class DiscoveryTest {
    @Test
    fun foundServicesAreResolvedSortedAndDroppedWhenLost() = runTest {
        val browser = FakeBrowser()
        browser.addresses["Studio"] = ServiceAddress("192.168.1.20", 5900)
        browser.addresses["attic"] = ServiceAddress("192.168.1.30", 5901)
        val results = mutableListOf<DiscoveryEvent>()
        val job = launch { Discovery(browser).browse().toList(results) }

        browser.events.send(BrowseEvent.Found(service("Studio")))
        browser.events.send(BrowseEvent.Found(service("attic")))
        advanceUntilIdle()
        assertEquals(
            DiscoveryEvent.Results(
                listOf(DiscoveredComputer("attic", "192.168.1.30", 5901), DiscoveredComputer("Studio", "192.168.1.20", 5900)),
            ),
            results.last(),
        )

        browser.events.send(BrowseEvent.Lost(service("attic")))
        advanceUntilIdle()
        assertEquals(DiscoveryEvent.Results(listOf(DiscoveredComputer("Studio", "192.168.1.20", 5900))), results.last())
        job.cancel()
    }

    @Test
    fun aMachineThatDoesNotAnswerIsAskedAgainWhileAdvertised() = runTest {
        val browser = FakeBrowser()
        browser.addresses["Sleepy"] = null
        val results = mutableListOf<DiscoveryEvent>()
        val job = launch { Discovery(browser, retryDelayMillis = { 1_000 }).browse().toList(results) }

        browser.events.send(BrowseEvent.Found(service("Sleepy")))
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()
        assertEquals(listOf("Sleepy"), browser.resolves)

        browser.addresses["Sleepy"] = ServiceAddress("10.0.0.5", 5900)
        advanceUntilIdle()
        assertEquals(listOf("Sleepy", "Sleepy"), browser.resolves)
        assertEquals(DiscoveryEvent.Results(listOf(DiscoveredComputer("Sleepy", "10.0.0.5", 5900))), results.last())
        job.cancel()
    }

    @Test
    fun aDeniedPermissionEndsTheSearch() = runTest {
        val browser = FakeBrowser()
        browser.events.send(BrowseEvent.PermissionDenied)
        assertEquals(listOf<DiscoveryEvent>(DiscoveryEvent.PermissionDenied), Discovery(browser).browse().toList())
    }

    @Test
    fun aFailedBrowseClearsWhatWasFound() = runTest {
        val browser = FakeBrowser()
        browser.addresses["Studio"] = ServiceAddress("192.168.1.20", 5900)
        browser.events.send(BrowseEvent.Found(service("Studio")))
        val flow = Discovery(browser).browse()
        val results = mutableListOf<DiscoveryEvent>()
        val job = launch { flow.toList(results) }
        advanceUntilIdle()
        browser.events.send(BrowseEvent.Failed(0))
        job.join()
        assertEquals(DiscoveryEvent.Results(emptyList()), results.last())
    }

    @Test
    fun oneEntryPerAddress() {
        val same = ServiceAddress("192.168.1.20", 5900)
        val computers = Discovery.computers(mapOf(service("B") to same, service("A") to same))
        assertEquals(listOf(DiscoveredComputer("A", "192.168.1.20", 5900)), computers)
    }

    @Test
    fun onlyRfbIsBrowsed() = runTest {
        var browsed: String? = null
        val browser = object : ServiceBrowser {
            override fun browse(type: String): Flow<BrowseEvent> {
                browsed = type
                return kotlinx.coroutines.flow.flowOf(BrowseEvent.Failed(0))
            }

            override suspend fun resolve(service: AdvertisedService): ServiceAddress? = null
        }
        Discovery(browser).browse().first()
        assertEquals("_rfb._tcp", browsed)
    }

    @Test
    fun hostNamesAreKeptAsSavedComputersHoldThem() {
        assertEquals("Studio.local", NsdServiceBrowser.localName("Studio"))
        assertEquals("Studio.local", NsdServiceBrowser.localName("Studio.local."))
        assertEquals(null, NsdServiceBrowser.localName(" "))
    }
}
