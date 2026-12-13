package com.itsmatin.marionette.android.data

import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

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
        // Keystore work is a binder call to the keystore service (and StrongBox): not on the main thread.
        return withContext(Dispatchers.IO) { cipher.decrypt(blob.copyOfRange(2, blob.size), protected) }
    }

    /** Saves [password] for the computer's current address, replacing any other password it had. */
    suspend fun savePassword(computer: Computer, password: ByteArray, protected: Boolean) {
        val sealed = withContext(Dispatchers.IO) { cipher.encrypt(password, protected) }
        val blob = byteArrayOf(VERSION, (if (protected) FLAG_PROTECTED else 0).toByte()) + sealed
        dataStore.edit { prefs ->
            forget(prefs, computer.id, PASSWORD)
            prefs[stringPreferencesKey(passwordKey(computer))] = Base64.encodeToString(blob, Base64.NO_WRAP)
        }
    }

    /** Forgets the computer's saved password, under any address. Its marks stay. */
    suspend fun forgetPassword(computerId: String) {
        dataStore.edit { prefs -> forget(prefs, computerId, PASSWORD) }
    }

    /** Forgets every secret and mark of a computer, under any address. */
    suspend fun forget(computerId: String) {
        dataStore.edit { prefs -> forget(prefs, computerId, kind = null) }
    }

    /** Whether [mark] is set for the computer at its current address. */
    suspend fun hasMark(computer: Computer, mark: Mark): Boolean =
        dataStore.data.first()[stringPreferencesKey(key(mark.kind, computer))] != null

    /**
     * Sets [mark] for the computer at its current address. Marks hold no secret, so they are kept
     * in clear: the connection reads them before the device owner is asked anything.
     */
    suspend fun setMark(computer: Computer, mark: Mark) {
        dataStore.edit { prefs -> prefs[stringPreferencesKey(key(mark.kind, computer))] = "1" }
    }

    private fun forget(prefs: androidx.datastore.preferences.core.MutablePreferences, computerId: String, kind: String?) {
        prefs.asMap().keys.filter {
            val parts = it.name.split('|')
            parts.getOrNull(1) == computerId && (kind == null || parts[0] == kind)
        }.forEach { prefs.remove(it) }
    }

    private suspend fun read(computer: Computer): ByteArray? {
        val text = dataStore.data.first()[stringPreferencesKey(passwordKey(computer))] ?: return null
        val blob = runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrNull() ?: return null
        return blob.takeIf { it.size > 2 && it[0] == VERSION }
    }

    /** What a computer has shown at its address before, which later sessions must show again. */
    enum class Mark(val kind: String) {
        /** The Mac proved it holds the account's password (SRP). */
        PROVEN_IDENTITY("proven-identity"),

        /** Its sessions were encrypted. */
        ENCRYPTED_BEFORE("encrypted-before"),
    }

    companion object {
        private const val VERSION: Byte = 1
        private const val FLAG_PROTECTED = 1
        private const val PASSWORD = "remote-desktop-password"

        /** Kind, computer, address, route: `remote-desktop-password|<id>|<host>:<port>|direct`. */
        fun passwordKey(computer: Computer): String = key(PASSWORD, computer)

        private fun key(kind: String, computer: Computer): String {
            val port = computer.config.port ?: ComputerConfig.DEFAULT_PORT
            return "$kind|${computer.id}|${computer.config.host.lowercase()}:$port|direct"
        }
    }
}
