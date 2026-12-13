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
class ComputerDaoTest {
    private val db = inMemoryDatabase()
    private val dao = db.computers()

    @After
    fun closeDb() = db.close()

    private fun row(id: String, name: String, createdAt: Long) =
        ComputerEntity(id, name, createdAt, lastConnected = null, lastMode = null, configJson = "{}")

    @Test
    fun listsOldestFirstThenByName() = runTest {
        dao.upsert(row("c", "Alpha", createdAt = 20))
        dao.upsert(row("a", "Beta", createdAt = 10))
        dao.upsert(row("b", "Alpha", createdAt = 10))
        assertEquals(listOf("b", "a", "c"), dao.observeAll().first().map { it.id })
    }

    @Test
    fun upsertReplacesTheRowWithTheSameId() = runTest {
        dao.upsert(row("a", "Old", createdAt = 10))
        dao.upsert(row("a", "New", createdAt = 10).copy(lastConnected = 99, lastMode = "standard"))
        val all = dao.observeAll().first()
        assertEquals(1, all.size)
        assertEquals(row("a", "New", 10).copy(lastConnected = 99, lastMode = "standard"), all.single())
    }

    @Test
    fun deleteRemovesOnlyThatRow() = runTest {
        dao.upsert(row("a", "A", createdAt = 10))
        dao.upsert(row("b", "B", createdAt = 20))
        dao.delete("a")
        assertNull(dao.get("a"))
        assertEquals(listOf("b"), dao.observeAll().first().map { it.id })
    }
}
