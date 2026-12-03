package com.xiaoya.journal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class FeishuConfigStore(context: Context) {
    private val legacy = context.getSharedPreferences("feishu_connection", Context.MODE_PRIVATE)
    private val journal = context.getSharedPreferences("journal", Context.MODE_PRIVATE)

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun load(): FeishuConfig? {
        val saved = journal.getString(CONFIG, null) ?: legacy.getString(CONFIG, null) ?: return null
        val blob = JSONObject(saved)
        val key = keyStore().getKey(KEY, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(blob.getString("iv"), Base64.NO_WRAP)))
        val clear = cipher.doFinal(Base64.decode(blob.getString("data"), Base64.NO_WRAP))
        return try {
            val config = JSONObject(clear.toString(Charsets.UTF_8))
            FeishuConfig(config.getString("appId"), config.getString("secret"), config.getString("link"))
        } finally {
            clear.fill(0)
        }
    }

    fun save(config: FeishuConfig): Boolean = journal.edit().putString(CONFIG, encrypt(config)).commit()

    fun encrypt(config: FeishuConfig): String {
        val key = keyStore().getKey(KEY, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).run {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val clear = JSONObject().put("appId", config.appId).put("secret", config.secret)
            .put("link", config.link).toString().toByteArray(Charsets.UTF_8)
        val encrypted = try { cipher.doFinal(clear) } finally { clear.fill(0) }
        val blob = JSONObject().put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        return blob.toString()
    }

    fun clear(): Boolean = legacy.edit().remove(CONFIG).commit() && journal.edit().remove(CONFIG).commit()

    companion object {
        private const val KEY = "xiaoya_feishu_connection_v1"
        const val CONFIG = "encrypted_config"
    }
}
