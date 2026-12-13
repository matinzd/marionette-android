package com.itsmatin.marionette.android.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One row of the `computer` table (docs/SPEC.md, section 4.2). */
@Entity(tableName = "computer")
data class ComputerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val lastConnected: Long?,
    val lastMode: String?,
    val configJson: String,
)
