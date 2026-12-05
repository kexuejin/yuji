package app.yuji.atlas.core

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
 * Android：Android Keystore 生成 AES-GCM 密钥，密文存 SharedPreferences。
 * 密钥本身不出 TEE/StrongBox，备份不带走（Keystore key 不可备份），
 * 换机后 key 失效、用户重填即可——这比"备份出明文"正确。
 */
private object Keychain {
    private const val ALIAS = "yuji.secret.store.v1"
    private const val PREFS = "yuji_secrets"

    fun read(context: Context, key: String): String? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            cipher.doFinal(raw.copyOfRange(12, raw.size)).decodeToString()
        }.getOrNull()
    }

    fun write(context: Context, key: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.encodeToByteArray())
        val packed = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun delete(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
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

/** 在 Application/Activity 启动时注入；未注入时 get 返回 null、put 抛错（不静默丢密钥）。 */
object AndroidSecrets {
    private var context: Context? = null
    fun init(appContext: Context) {
        context = appContext.applicationContext
    }

    internal fun requireContext(): Context =
        context ?: error("AndroidSecrets.init(context) 未调用")
}

class AndroidSecretStore : SecretStore {
    override fun get(key: String): String? = Keychain.read(AndroidSecrets.requireContext(), key)
    override fun put(key: String, value: String) = Keychain.write(AndroidSecrets.requireContext(), key, value)
    override fun clear(key: String) = Keychain.delete(AndroidSecrets.requireContext(), key)
}

actual fun platformSecretStore(): SecretStore = AndroidSecretStore()
