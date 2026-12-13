package com.itsmatin.marionette.android

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.itsmatin.marionette.android.data.AppDatabase
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.KeystoreCipher
import com.itsmatin.marionette.android.data.PreferencesRepository
import com.itsmatin.marionette.android.data.SecretStore

/** The secrets file, `datastore/secrets.preferences_pb`; kept out of backups (data_extraction_rules.xml). */
private val Context.secretsDataStore by preferencesDataStore(name = "secrets")

/** App-wide settings (docs/SPEC.md 4.2); backed up as usual. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Wires the app's objects by hand (no DI framework, see docs/SPEC.md section 7). */
class MarionetteApp : Application() {
    val computers: ComputerRepository by lazy { ComputerRepository(AppDatabase.create(this).computers()) }
    val secrets: SecretStore by lazy { SecretStore(secretsDataStore, KeystoreCipher(this)) }
    val preferences: PreferencesRepository by lazy { PreferencesRepository(settingsDataStore) }
}

val Context.app: MarionetteApp
    get() = applicationContext as MarionetteApp
