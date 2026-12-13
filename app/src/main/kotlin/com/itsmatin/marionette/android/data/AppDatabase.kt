package com.itsmatin.marionette.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ComputerEntity::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun computers(): ComputerDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "marionette.db").build()
    }
}
