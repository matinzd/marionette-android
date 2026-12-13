package com.itsmatin.marionette.android.data

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with keys that never leave Android Keystore (StrongBox when the device has one).
 * Two keys: one for ordinary secrets, and one that needs the device owner (biometrics or screen
 * lock) within [UNLOCK_SECONDS] before each use. Sealed bytes are `IV (12) ‖ ciphertext ‖ tag`.
 */
class KeystoreCipher(private val context: Context) : SecretCipher {
    override fun encrypt(plain: ByteArray, protected: Boolean): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(protected))
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray, protected: Boolean): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(protected), GCMParameterSpec(128, sealed, 0, IV_SIZE))
        return cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE)
    }

    private fun key(protected: Boolean): SecretKey {
        val alias = if (protected) PROTECTED_ALIAS else ALIAS
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        return try {
            generate(alias, protected, strongBox)
        } catch (_: StrongBoxUnavailableException) {
            generate(alias, protected, strongBox = false)
        }
    }

    private fun generate(alias: String, protected: Boolean, strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
        if (protected) {
            spec.setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(
                    UNLOCK_SECONDS,
                    KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                )
                .setInvalidatedByBiometricEnrollment(false)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec.build())
            generateKey()
        }
    }

    companion object {
        /** How long a protected key stays usable after the device owner confirmed. */
        const val UNLOCK_SECONDS = 30
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "marionette.secrets"
        private const val PROTECTED_ALIAS = "marionette.secrets.protected"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
    }
}
