package app.codeg.android.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [SecretStore] backed by a hardware-backed (when available) AES-256-GCM key in
 * the AndroidKeyStore. We deliberately avoid the (now effectively deprecated)
 * `androidx.security:security-crypto` library: the key material never leaves the
 * keystore, and only the ciphertext blobs (`iv || ciphertext`, base64) are kept
 * in a private `SharedPreferences` file.
 */
@Singleton
class KeystoreSecretStore @Inject constructor(
    @ApplicationContext context: Context,
) : SecretStore {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun put(key: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = iv + ciphertext
        // 批v200 (R7 🟡): commit() not apply() — a token is the profile's only
        // credential; an async apply that silently fails (process death, disk
        // pressure) leaves the editor reporting success while the token never
        // landed, and the next client() build reports a MISSING token.
        val ok = prefs.edit().putString(key, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()
        if (!ok) android.util.Log.w(TAG, "secret put failed to persist: $key")
    }

    override fun get(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        val result = runCatching {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            val iv = blob.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = blob.copyOfRange(GCM_IV_LENGTH, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }
        // 批v200 (R7 🟡): null used to mean both "no token saved" and "saved but
        // undecryptable" (vendor key invalidation, corrupted blob) — the two
        // need opposite remedies (re-enter the token vs re-add the device).
        if (result.isFailure) android.util.Log.w(TAG, "secret decrypt failed for $key: ${result.exceptionOrNull()?.message}")
        return result.getOrNull()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        /** 批v200 (R7 🟡): put/get now log failures — named tag for the filter. */
        const val TAG = "KeystoreSecretStore"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "codeg_secret_key"
        const val PREFS_NAME = "codeg_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128
    }
}
