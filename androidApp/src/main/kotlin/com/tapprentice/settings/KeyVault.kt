package com.tapprentice.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts with a key that never leaves the phone's secure hardware, so a copied file is useless. */
class KeyVault(private val alias: String) {

    fun lock(text: String): ByteArray {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, secret() ?: create()) }
        return cipher.iv + cipher.doFinal(text.encodeToByteArray())
    }

    /** Throws when the file was changed or the phone no longer has the key, as after a restore. */
    fun unlock(locked: ByteArray): String {
        val secret = checkNotNull(secret()) { "The key is gone from this phone." }
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, locked, 0, IV_BYTES)) }
        return cipher.doFinal(locked, IV_BYTES, locked.size - IV_BYTES).decodeToString()
    }

    private fun secret(): SecretKey? = KeyStore.getInstance(STORE).apply { load(null) }.getKey(alias, null) as SecretKey?

    private fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        )
        generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val MODE = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
