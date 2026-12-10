package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object BiometricCryptoHelper {
    private const val KEY_NAME = "biometric_auth_key"
    private const val KEY_NAME_AES = "biometric_auth_aes_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    /** Access to the AES key that wraps the vault key for biometric unlock. */
    interface KeyStoreOps {
        /** Creates the key, invalidated when biometric enrolment changes. */
        fun createKey()

        /**
         * A cipher initialised with the key, or null when there is none. Throws
         * KeyPermanentlyInvalidatedException when fingerprints or faces changed since the key was made.
         */
        fun cipher(mode: Int, iv: ByteArray?): Cipher?

        fun deleteKey()
    }

    private object AndroidKeyStoreOps : KeyStoreOps {
        private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        override fun createKey() {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val builder = KeyGenParameterSpec.Builder(
                KEY_NAME_AES,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            keyGenerator.init(builder.build())
            keyGenerator.generateKey()
        }

        override fun cipher(mode: Int, iv: ByteArray?): Cipher? {
            val secretKey = keyStore().getKey(KEY_NAME_AES, null) as? SecretKey ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            if (iv == null) cipher.init(mode, secretKey) else cipher.init(mode, secretKey, GCMParameterSpec(128, iv))
            return cipher
        }

        override fun deleteKey() {
            keyStore().run { if (containsAlias(KEY_NAME_AES)) deleteEntry(KEY_NAME_AES) }
        }
    }

    /** Replaced in tests: AndroidKeyStore isn't available under Robolectric. */
    @Volatile
    internal var keyStoreOps: KeyStoreOps = AndroidKeyStoreOps

    /** What [getDecryptCipherForBiometric] found. */
    sealed interface DecryptCipher {
        class Ready(val cipher: Cipher) : DecryptCipher

        /**
         * The key can never work again (F14): fingerprints or faces changed, or the key is gone
         * (e.g. the device's screen lock was removed, which deletes it).
         */
        object Invalidated : DecryptCipher

        /** A temporary failure; trying again later may work. */
        object Unavailable : DecryptCipher
    }

    fun generateBiometricKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
        keyStore.load(null)

        // Generate a new key pair
        val keyPairGenerator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )

        val builder = KeyGenParameterSpec.Builder(
            KEY_NAME,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(true) // Invalidates if a new fingerprint is added

        keyPairGenerator.initialize(builder.build())
        keyPairGenerator.generateKeyPair()
    }

    /** Creates a fresh biometric key, always: an existing one may be invalidated by a new fingerprint (F14). */
    fun generateBiometricAesKey() {
        keyStoreOps.deleteKey()
        keyStoreOps.createKey()
    }

    fun getEncryptCipherForBiometric(): Cipher? {
        return try {
            keyStoreOps.cipher(Cipher.ENCRYPT_MODE, null)
        } catch (e: Exception) {
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
            null
        }
    }

    /** Called only when a biometric wrap is stored, so a missing key means it is gone for good. */
    fun getDecryptCipherForBiometric(iv: ByteArray): DecryptCipher {
        return try {
            keyStoreOps.cipher(Cipher.DECRYPT_MODE, iv)?.let { DecryptCipher.Ready(it) } ?: DecryptCipher.Invalidated
        } catch (e: Exception) {
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
            val permanent = generateSequence<Throwable>(e) { it.cause }.any {
                it is KeyPermanentlyInvalidatedException || it is java.security.UnrecoverableKeyException
            }
            if (permanent) DecryptCipher.Invalidated else DecryptCipher.Unavailable
        }
    }

    /** Deletes the biometric key; never throws. */
    fun deleteBiometricAesKey() {
        try {
            keyStoreOps.deleteKey()
        } catch (e: Exception) {
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
        }
    }

    fun getSignatureForBiometric(): Signature? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
            keyStore.load(null)

            val privateKey = keyStore.getKey(KEY_NAME, null) as? PrivateKey
                ?: return null

            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initSign(privateKey)
            signature
        } catch (e: Exception) {
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
            null
        }
    }

    fun verifySignature(challenge: ByteArray, signatureBytes: ByteArray): Boolean {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
            keyStore.load(null)

            val cert = keyStore.getCertificate(KEY_NAME) ?: return false
            val publicKey = cert.publicKey

            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initVerify(publicKey)
            signature.update(challenge)
            signature.verify(signatureBytes)
        } catch (e: Exception) {
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
            false
        }
    }
}
