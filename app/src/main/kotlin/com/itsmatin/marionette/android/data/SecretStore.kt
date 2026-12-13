package com.itsmatin.marionette.android.data

import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/** Encrypts small secrets. [KeystoreCipher] in the app; a plain JCA cipher in tests. */
interface SecretCipher {
    /** [protected]: the key needs the device owner (biometrics or screen lock) shortly before use. */
    fun encrypt(plain: ByteArray, protected: Boolean): ByteArray

    fun decrypt(sealed: ByteArray, protected: Boolean): ByteArray
}

/**
 * Passwords, encrypted with a Keystore key and kept in a DataStore file that is not backed up
 * (`data_extraction_rules.xml`). As in the iOS app, a secret is filed under its kind, the computer
 * and the address it was saved for, so a password never goes to an address it was not saved for.
 *
 * A stored value is `version ‖ flags ‖ sealed bytes`, Base64. Flag bit 0: the secret is protected,
 * so whether unlocking is needed is known without decrypting. Secrets are never logged.
 */
class SecretStore(private val dataStore: DataStore<Preferences>, private val cipher: SecretCipher) {
    /** A saved password's state, read without decrypting it. */
    enum class Status { NONE, SAVED, PROTECTED }

    suspend fun status(computer: Computer): Status {
        val blob = read(computer) ?: return Status.NONE
        return if (blob[1].toInt() and FLAG_PROTECTED != 0) Status.PROTECTED else Status.SAVED
    }

    /**
     * The saved password, or `null`. For a protected one the device owner must have unlocked the
     * key just before; otherwise the Keystore refuses and this throws.
     */
    suspend fun password(computer: Computer): ByteArray? {
        val blob = read(computer) ?: return null
        val protected = blob[1].toInt() and FLAG_PROTECTED != 0
        return cipher.decrypt(blob.copyOfRange(2, blob.size), protected)
    }

    /** Saves [password] for the computer's current address, replacing any other it had. */
    suspend fun savePassword(computer: Computer, password: ByteArray, protected: Boolean) {
        val sealed = cipher.encrypt(password, protected)
        val blob = byteArrayOf(VERSION, (if (protected) FLAG_PROTECTED else 0).toByte()) + sealed
        dataStore.edit { prefs ->
            forget(prefs, computer.id)
            prefs[stringPreferencesKey(passwordKey(computer))] = Base64.encodeToString(blob, Base64.NO_WRAP)
        }
    }

    /** Forgets every secret of a computer, under any address. */
    suspend fun forget(computerId: String) {
        dataStore.edit { prefs -> forget(prefs, computerId) }
    }

    private fun forget(prefs: androidx.datastore.preferences.core.MutablePreferences, computerId: String) {
        prefs.asMap().keys.filter { it.name.split('|').getOrNull(1) == computerId }.forEach { prefs.remove(it) }
    }

    private suspend fun read(computer: Computer): ByteArray? {
        val text = dataStore.data.first()[stringPreferencesKey(passwordKey(computer))] ?: return null
        val blob = runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrNull() ?: return null
        return blob.takeIf { it.size > 2 && it[0] == VERSION }
    }

    companion object {
        private const val VERSION: Byte = 1
        private const val FLAG_PROTECTED = 1

        /** Kind, computer, address, route: `remote-desktop-password|<id>|<host>:<port>|direct`. */
        fun passwordKey(computer: Computer): String {
            val port = computer.config.port ?: ComputerConfig.DEFAULT_PORT
            return "remote-desktop-password|${computer.id}|${computer.config.host.lowercase()}:$port|direct"
        }
    }
}
