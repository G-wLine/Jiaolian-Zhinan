package com.example.jiaolian

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Test-channel only. Neither the token nor an exportable encryption key is stored in app data. */
internal object CnbUpdateTokenStore {
    private const val ALIAS = "jiaolian.cnb.test.download.v1"
    private const val FIELD = "sealed_v1"
    private const val GCM = "AES/GCM/NoPadding"
    private val tokenRegex = Regex("[A-Za-z0-9._~+/=-]{12,512}")

    fun valid(token: String) = tokenRegex.matches(token)
    fun supported() = BuildConfig.UPDATE_CHANNEL == "test" && Build.VERSION.SDK_INT >= 23

    private fun preferences(context: Context) =
        context.getSharedPreferences("private_test_download", Context.MODE_PRIVATE)

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    fun read(context: Context): String? {
        if (!supported()) return null
        val sealed = preferences(context).getString(FIELD, null) ?: return null
        return runCatching {
            val parts = sealed.split(':', limit = 2)
            require(parts.size == 2 && sealed.length <= 800)
            val nonce = Base64.decode(parts[0], Base64.NO_WRAP)
            require(nonce.size == 12)
            val key = store().getKey(ALIAS, null) as SecretKey
            val cipher = Cipher.getInstance(GCM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
            val token = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).toString(Charsets.UTF_8)
            token.takeIf(::valid)
        }.getOrNull()
    }

    @Synchronized
    fun remember(context: Context, token: String): Boolean {
        if (!supported() || !valid(token)) return false
        return runCatching {
            val key = store().getKey(ALIAS, null) as? SecretKey
                ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                    init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .build())
                }.generateKey()
            val cipher = Cipher.getInstance(GCM)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            require(cipher.iv.size == 12)
            val sealed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            preferences(context).edit().putString(FIELD, sealed).commit()
        }.getOrDefault(false)
    }

    @Synchronized
    fun clear(context: Context) {
        if (!supported()) return
        preferences(context).edit().remove(FIELD).commit()
        runCatching { store().deleteEntry(ALIAS) }
    }

    @Synchronized
    fun clearIfMatches(context: Context, token: String) {
        if (read(context) == token) clear(context)
    }
}
