package com.itsmatin.marionette.android.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** AES-GCM like the Keystore cipher, with an in-memory key per protection level (Robolectric has no AndroidKeyStore). */
class FakeCipher : SecretCipher {
    private val keys = mapOf(false to newKey(), true to newKey())
    var protectedUses = 0

    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    override fun encrypt(plain: ByteArray, protected: Boolean): ByteArray {
        if (protected) protectedUses++
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keys.getValue(protected)) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray, protected: Boolean): ByteArray {
        if (protected) protectedUses++
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keys.getValue(protected), GCMParameterSpec(128, sealed, 0, 12))
        return cipher.doFinal(sealed, 12, sealed.size - 12)
    }
}

fun TestScope.testSecrets(folder: File, cipher: SecretCipher = FakeCipher()): SecretStore =
    SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder, "secrets.preferences_pb") }, cipher)

@RunWith(RobolectricTestRunner::class)
class SecretStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val computer = Computer("id-1", "Studio", 0, config = ComputerConfig(host = "Studio.local"))

    @Test
    fun savesEncryptedAndReadsBack() = runTest {
        val store = testSecrets(folder.root)
        assertEquals(SecretStore.Status.NONE, store.status(computer))
        store.savePassword(computer, "hunter22".toByteArray(), protected = false)
        assertEquals(SecretStore.Status.SAVED, store.status(computer))
        assertArrayEquals("hunter22".toByteArray(), store.password(computer))
        val onDisk = folder.root.resolve("secrets.preferences_pb").readBytes()
        assertFalse("the password never reaches the file in clear", String(onDisk, Charsets.ISO_8859_1).contains("hunter22"))
    }

    @Test
    fun protectedPasswordsUseTheProtectedKeyAndSayso() = runTest {
        val cipher = FakeCipher()
        val store = testSecrets(folder.root, cipher)
        store.savePassword(computer, "pw".toByteArray(), protected = true)
        assertEquals(SecretStore.Status.PROTECTED, store.status(computer))
        assertEquals("status is read without the key", 1, cipher.protectedUses)
        assertArrayEquals("pw".toByteArray(), store.password(computer))
        assertEquals(2, cipher.protectedUses)
    }

    @Test
    fun aPasswordIsFiledByAddressSoAChangedAddressHasNone() = runTest {
        val store = testSecrets(folder.root)
        store.savePassword(computer, "pw".toByteArray(), protected = false)
        assertEquals("remote-desktop-password|id-1|studio.local:5900|direct", SecretStore.passwordKey(computer))
        assertNull(store.password(computer.copy(config = computer.config.copy(port = 5901))))
        assertNull(store.password(computer.copy(config = computer.config.copy(host = "other.local"))))
        assertArrayEquals("pw".toByteArray(), store.password(computer.copy(config = computer.config.copy(host = "STUDIO.local"))))
    }

    @Test
    fun savingForANewAddressAndForgettingRemoveTheOldEntries() = runTest {
        val store = testSecrets(folder.root)
        val other = Computer("id-2", "Other", 0, config = ComputerConfig(host = "other.local"))
        store.savePassword(computer, "old".toByteArray(), protected = false)
        store.savePassword(other, "keep".toByteArray(), protected = false)
        val moved = computer.copy(config = computer.config.copy(port = 5901))
        store.savePassword(moved, "new".toByteArray(), protected = false)
        assertNull(store.password(computer))
        assertArrayEquals("new".toByteArray(), store.password(moved))

        store.forget("id-1")
        assertNull(store.password(moved))
        assertArrayEquals("keep".toByteArray(), store.password(other))
    }

    @Test
    fun marksAreFiledByAddressAndOutliveAPasswordChange() = runTest {
        val store = testSecrets(folder.root)
        assertFalse(store.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY))
        store.setMark(computer, SecretStore.Mark.PROVEN_IDENTITY)
        store.savePassword(computer, "pw".toByteArray(), protected = false)
        assertTrue(store.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY))
        assertFalse(store.hasMark(computer, SecretStore.Mark.ENCRYPTED_BEFORE))
        // Another address of the same computer has proved nothing.
        assertFalse(store.hasMark(computer.copy(config = computer.config.copy(port = 5901)), SecretStore.Mark.PROVEN_IDENTITY))

        store.forgetPassword(computer.id)
        assertNull(store.password(computer))
        assertTrue(store.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY))
        store.forget(computer.id)
        assertFalse(store.hasMark(computer, SecretStore.Mark.PROVEN_IDENTITY))
    }
}
