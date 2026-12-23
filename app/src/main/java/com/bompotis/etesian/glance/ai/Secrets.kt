package com.bompotis.etesian.glance.ai

import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The API keys Glance kept while the assistant was here, read for the export to Etesian Messaging ([ChatExport]):
 * AES-GCM with a key that never leaves the Android Keystore, stored as base64(iv ‖ ciphertext). Glance encrypts
 * nothing new. Nothing here logs a key; a key that no longer decrypts (the app's data restored elsewhere) reads as none.
 */
object Secrets {
    private const val ALIAS = "glance_ai_keys"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV = 12

    private fun key(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    fun decrypt(stored: String): String? = runCatching {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(128, all, 0, IV)) }
        String(c.doFinal(all, IV, all.size - IV), Charsets.UTF_8)
    }.getOrNull()
}
