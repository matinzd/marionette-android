package com.itsmatin.marionette.android.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider

fun inMemoryDatabase(): AppDatabase =
    Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

/** A repository with a fixed clock that moves on by one each call, and ids `id-1`, `id-2`, ... */
fun testRepository(db: AppDatabase): ComputerRepository {
    var now = 1_000L
    var nextId = 0
    return ComputerRepository(db.computers(), clock = { now++ }, newId = { "id-${++nextId}" })
}
