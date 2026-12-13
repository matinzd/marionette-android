package com.itsmatin.marionette.android

import android.app.Application
import android.content.Context
import com.itsmatin.marionette.android.data.AppDatabase
import com.itsmatin.marionette.android.data.ComputerRepository

/** Wires the app's objects by hand (no DI framework, see docs/SPEC.md section 7). */
class MarionetteApp : Application() {
    val computers: ComputerRepository by lazy { ComputerRepository(AppDatabase.create(this).computers()) }
}

val Context.app: MarionetteApp
    get() = applicationContext as MarionetteApp
