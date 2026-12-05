package app.yuji.atlas.core

/**
 * 密钥存储接缝：AI provider 的 key 只能进系统安全存储（Keystore / Keychain），
 * 绝不进 SharedPreferences 明文、绝不进日志、绝不进 git。
 *
 * 没有配置 key 时，全部功能仍可用（L1 离线旁白 + 本地检索），AI 是增强不是依赖。
 */
interface SecretStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun clear(key: String)

    companion object {
        const val LLM_API_KEY = "llm.apiKey"
        const val LLM_PROVIDER = "llm.provider"
    }
}

/** 进程内实现：只给测试与"没有安全存储的降级"用，重启即失效，不做持久化。 */
class InMemorySecretStore : SecretStore {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String): String? = map[key]
    override fun put(key: String, value: String) {
        map[key] = value
    }

    override fun clear(key: String) {
        map.remove(key)
    }
}

/** 平台安全存储；拿不到时返回进程内实现并显式告知调用方（不静默降级）。 */
expect fun platformSecretStore(): SecretStore
