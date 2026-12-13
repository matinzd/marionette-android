package com.itsmatin.marionette.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComputerRepositoryTest {
    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    @Test
    fun addUpdateAndDelete() = runTest {
        val config = ComputerConfig(host = "studio.local", port = 5901, username = "alex", mode = ConnectionMode.STANDARD)
        val added = repository.add("Studio", config)
        assertEquals(Computer("id-1", "Studio", 1_000, config = config), repository.get("id-1"))

        repository.update(added.copy(name = "Renamed", config = config.copy(viewOnly = true)))
        assertEquals("Renamed", repository.get("id-1")?.name)
        assertEquals(true, repository.get("id-1")?.config?.viewOnly)

        repository.delete("id-1")
        assertNull(repository.get("id-1"))
    }

    @Test
    fun duplicateIsANewComputerAtTheEnd() = runTest {
        repository.add("", ComputerConfig(host = "mini.local"))
        repository.add("Other", ComputerConfig(host = "other.local"))
        val copy = repository.duplicate("id-1")!!
        assertEquals("mini.local Copy", copy.name)
        assertEquals("mini.local", copy.config.host)
        assertNull(copy.lastConnected)
        assertEquals(listOf("id-1", "id-2", "id-3"), repository.computers.first().map { it.id })
    }

    @Test
    fun configJsonIgnoresUnknownKeysAndFillsDefaults() = runTest {
        // A row written by a newer version: an unknown field and an unknown mode.
        db.computers().upsert(
            ComputerEntity("x", "", 5, null, null, """{"host":"a.local","mode":"highPerformance","retina":true}"""),
        )
        assertEquals(ComputerConfig(host = "a.local"), repository.get("x")?.config)
    }

    @Test
    fun displayNameFallsBackToTheHost() {
        assertEquals("a.local", Computer("1", "  ", 0, config = ComputerConfig(host = "a.local")).displayName)
        assertEquals("Desk", Computer("1", "Desk", 0, config = ComputerConfig(host = "a.local")).displayName)
    }
}
