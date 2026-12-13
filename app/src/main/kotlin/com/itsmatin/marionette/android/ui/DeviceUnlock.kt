package com.itsmatin.marionette.android.ui

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

/**
 * Asks the device owner to confirm with biometrics or the screen lock, which unlocks the
 * protected Keystore key for a short time (see `KeystoreCipher`). Uses the platform
 * BiometricPrompt, which needs no FragmentActivity.
 */
object DeviceUnlock {
    private const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    /** Whether this device has a screen lock or strong biometrics to confirm with. */
    fun isAvailable(context: Context): Boolean =
        context.getSystemService(BiometricManager::class.java).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Shows the prompt; [onResult] is called on the main thread with whether it succeeded.
     * Returns a function that takes the prompt away; [onResult] is not called after it.
     */
    fun request(context: Context, title: String, onResult: (Boolean) -> Unit): () -> Unit {
        val signal = CancellationSignal()
        var cancelled = false
        val prompt = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        prompt.authenticate(
            signal,
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!cancelled) onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!cancelled) onResult(false)
                }
            },
        )
        return {
            cancelled = true
            signal.cancel()
        }
    }
}
