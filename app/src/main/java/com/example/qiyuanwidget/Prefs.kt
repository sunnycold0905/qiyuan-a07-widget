package com.example.qiyuanwidget

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 本地存储。普通字段存 MODE_PRIVATE SharedPreferences；
 * token / refreshToken / 控车码用 AndroidKeyStore 里的 AES-256-GCM 密钥加密后再存，
 * 密钥不出安全硬件/系统密钥库，卸载 App 后密文无法解密。
 * （不用 EncryptedSharedPreferences 是为了零第三方依赖，效果等价。）
 */
object Prefs {
    private const val FILE = "qiyuan_widget"
    private const val KEY_ALIAS = "qiyuan_widget_aes"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getPhone(ctx: Context) = sp(ctx).getString("phone", "") ?: ""
    fun setPhone(ctx: Context, v: String) = sp(ctx).edit().putString("phone", v).apply()

    fun getCarId(ctx: Context) = sp(ctx).getString("carId", "") ?: ""
    fun setCarId(ctx: Context, v: String) = sp(ctx).edit().putString("carId", v).apply()

    fun getExpiresAt(ctx: Context) = sp(ctx).getLong("expiresAt", 0L)
    fun setExpiresAt(ctx: Context, v: Long) = sp(ctx).edit().putLong("expiresAt", v).apply()

    fun getStatusText(ctx: Context) = sp(ctx).getString("statusText", "未刷新") ?: "未刷新"
    fun setStatusText(ctx: Context, v: String) = sp(ctx).edit().putString("statusText", v).apply()

    fun getToken(ctx: Context) = decrypt(sp(ctx).getString("token", null))
    fun setToken(ctx: Context, v: String?) =
        sp(ctx).edit().putString("token", v?.let { encrypt(it) }).apply()

    fun getRefreshToken(ctx: Context) = decrypt(sp(ctx).getString("rtoken", null))
    fun setRefreshToken(ctx: Context, v: String?) =
        sp(ctx).edit().putString("rtoken", v?.let { encrypt(it) }).apply()

    fun getPin(ctx: Context) = decrypt(sp(ctx).getString("pin", null)) ?: ""
    fun setPin(ctx: Context, v: String) =
        sp(ctx).edit().putString("pin", if (v.isEmpty()) null else encrypt(v)).apply()

    fun clearLogin(ctx: Context) {
        sp(ctx).edit().remove("token").remove("rtoken").remove("carId")
            .remove("expiresAt").apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        return try {
            val (ivB64, ctB64) = stored.split(":", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            null // 密钥失效（如恢复出厂）时按未登录处理
        }
    }
}
