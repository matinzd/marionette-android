package com.itsmatin.marionette.android

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.itsmatin.marionette.android.data.AppDatabase
import com.itsmatin.marionette.android.data.ComputerRepository
import com.itsmatin.marionette.android.data.KeystoreCipher
import com.itsmatin.marionette.android.data.PreferencesRepository
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.data.ThumbnailStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The secrets file, `datastore/secrets.preferences_pb`; kept out of backups (data_extraction_rules.xml). */
private val Context.secretsDataStore by preferencesDataStore(name = "secrets")

/** App-wide settings (docs/SPEC.md 4.2); backed up as usual. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/** Wires the app's objects by hand (no DI framework, see docs/SPEC.md section 7). */
class MarionetteApp : Application() {
    val computers: ComputerRepository by lazy { ComputerRepository(AppDatabase.create(this).computers()) }
    val secrets: SecretStore by lazy { SecretStore(secretsDataStore, KeystoreCipher(this)) }
    val preferences: PreferencesRepository by lazy { PreferencesRepository(settingsDataStore) }
    val thumbnails: ThumbnailStore by lazy { ThumbnailStore(File(filesDir, "thumbnails")) }

    /** Work that outlives a screen, such as writing a thumbnail after its session is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun saveThumbnail(id: String, frame: Bitmap) {
        scope.launch(Dispatchers.IO) {
            runCatching { thumbnails.save(id, frame) }.onFailure { Log.w("MarionetteApp", "Could not save a thumbnail", it) }
        }
    }
}

val Context.app: MarionetteApp
    get() = applicationContext as MarionetteApp
