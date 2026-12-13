package com.itsmatin.marionette.android.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ComputerDao {
    /** Oldest first, as the iOS library sorts, then by name. */
    @Query("SELECT * FROM computer ORDER BY createdAt, name")
    fun observeAll(): Flow<List<ComputerEntity>>

    @Query("SELECT * FROM computer WHERE id = :id")
    suspend fun get(id: String): ComputerEntity?

    @Upsert
    suspend fun upsert(computer: ComputerEntity)

    @Query("DELETE FROM computer WHERE id = :id")
    suspend fun delete(id: String)
}
