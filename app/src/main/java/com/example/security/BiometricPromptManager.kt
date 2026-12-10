package com.example.security

import android.util.Base64
import android.widget.Toast
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.example.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BiometricPromptManager(
    private val activity: FragmentActivity
) {

    fun showBiometricPrompt(
        settingsRepository: SettingsRepository,
        title: String = "Unlock VaultPass",
        subtitle: String = "Log in using your biometric credential",
        negativeButtonText: String = "Use Master Password",
        onSuccess: suspend (dek: ByteArray) -> Unit,
        onError: ((String) -> Unit)? = null,
        /**
         * Biometric unlock can never work again (a fingerprint or face change invalidated the key,
         * the key is gone, or the wrapped vault key is missing): turn it off (F14). Required, so no
         * caller can leave the lock screen prompting on every lock.
         */
        onInvalidated: suspend () -> Unit
    ) {
        activity.lifecycleScope.launch {
            fun report(message: String) {
                if (onError != null) {
                    onError(message)
                } else {
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                }
            }

            val combined = settingsRepository.getDekBioWrappedSync()?.let {
                try { Base64.decode(it, Base64.NO_WRAP) } catch (e: IllegalArgumentException) { null }
            }
            val result = if (combined != null && combined.size > 12) {
                BiometricCryptoHelper.getDecryptCipherForBiometric(combined.copyOfRange(0, 12))
            } else {
                BiometricCryptoHelper.DecryptCipher.Invalidated // the flag is on but there is no usable wrap
            }

            val cryptoObject = when (result) {
                is BiometricCryptoHelper.DecryptCipher.Ready -> BiometricPrompt.CryptoObject(result.cipher)
                BiometricCryptoHelper.DecryptCipher.Invalidated -> {
                    // It can never work again: turn biometrics off, so the lock screen stops prompting
                    // and Settings can turn it on again with a new key.
                    onInvalidated()
                    report(
                        "Biometric unlock stopped working on this device (for example, fingerprints or face unlock " +
                            "changed). Unlock with your master password, then turn biometric unlock on again in Settings."
                    )
                    return@launch
                }
                BiometricCryptoHelper.DecryptCipher.Unavailable -> {
                    report("Biometric unlock isn't available right now. Please use Master Password.")
                    return@launch
                }
            }

            val executor = ContextCompat.getMainExecutor(activity)
            val biometricPrompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        activity.lifecycleScope.launch(Dispatchers.Default) {
                            try {
                                val cipher = result.cryptoObject?.cipher
                                if (cipher != null) {
                                    val encryptedData = combined!!.copyOfRange(12, combined.size)
                                    val dek = cipher.doFinal(encryptedData)
                                    onSuccess(dek)
                                }
                            } catch (e: Exception) {
                                if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                                withContext(Dispatchers.Main) {
                                    val errorMsg = "Authentication error: ${e.message}"
                                    if (onError != null) {
                                        onError(errorMsg)
                                    } else {
                                        Toast.makeText(activity, errorMsg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                            onError?.invoke(errString.toString())
                        }
                    }
                }
            )

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButtonText(negativeButtonText)
                .build()

            biometricPrompt.authenticate(promptInfo, cryptoObject)
        }
    }
}
