package dev.wboat.betterinputbox.ai

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class SavedModel(val address: String, val model: String, val enabled: Boolean)

internal object ModelStore {
    private const val ALIAS = "dev.wboat.betterinputbox.model"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    private fun prefs(context: Context) = context.getSharedPreferences("model", Context.MODE_PRIVATE)

    @Synchronized
    fun saved(context: Context): SavedModel? {
        val prefs = prefs(context)
        if (!prefs.contains("secret")) return null
        return SavedModel(
            prefs.getString("address", null) ?: return null,
            prefs.getString("model", null) ?: return null,
            prefs.getBoolean("enabled", false),
        )
    }

    @Synchronized
    fun active(context: Context): Pair<Service, String> {
        val config = saved(context)?.takeIf { it.enabled }
            ?: throw ModelError("请先在设置中启用模型服务。")
        return resolve(context, config.address, "") to config.model
    }

    @Synchronized
    fun resolve(context: Context, address: String, enteredKey: String): Service {
        val prefs = prefs(context)
        val savedAddress = prefs.getString("address", null)
        return Service.resolve(address, enteredKey, savedAddress) {
            try {
                val bytes = Base64.getDecoder().decode(prefs.getString("secret", null)!!)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                val secret = keyStore().getKey(ALIAS, null) as SecretKey
                cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes, 0, IV_BYTES))
                cipher.updateAAD(requireNotNull(savedAddress).toByteArray())
                cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
            } catch (_: Exception) {
                throw ModelError("本机密钥无法解密，请重新填写 API 密钥。")
            }
        }
    }

    @Synchronized
    fun enable(context: Context, address: String, enteredKey: String, model: String) {
        val id = modelId(model)
        val service = resolve(context, address, enteredKey)
        requireNoCredential(id, service.key)
        val encrypted = try {
            val secret = keyStore().getKey(ALIAS, null) as? SecretKey ?: newKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            check(cipher.iv.size == IV_BYTES)
            cipher.updateAAD(service.address.toByteArray())
            Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(service.key.toByteArray()))
        } catch (_: Exception) {
            throw ModelError("无法使用系统密钥库，请检查设备安全设置。")
        }
        val prefs = prefs(context)
        persist(
            prefs,
            prefs.edit().putString("address", service.address).putString("model", id)
                .putString("secret", encrypted).putBoolean("enabled", true),
        )
    }

    @Synchronized
    fun disable(context: Context) {
        val prefs = prefs(context)
        persist(prefs, prefs.edit().putBoolean("enabled", false))
    }

    @Synchronized
    fun delete(context: Context) {
        val prefs = prefs(context)
        persist(prefs, prefs.edit().clear())
        try {
            keyStore().deleteEntry(ALIAS)
        } catch (_: Exception) {
            throw ModelError("配置已清除，系统未能移除加密密钥。")
        }
    }

    private fun persist(prefs: SharedPreferences, editor: SharedPreferences.Editor) {
        if (!editor.commit()) {
            // A failed disk write may still update the in-memory preferences.
            prefs.edit().putBoolean("enabled", false).apply()
            throw ModelError("无法写入模型设置，请检查存储空间后重试。")
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
