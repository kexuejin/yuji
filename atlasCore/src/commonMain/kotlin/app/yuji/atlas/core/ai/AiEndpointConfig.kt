package app.yuji.atlas.core.ai

import kotlinx.serialization.Serializable

/** 常用服务商预设：选预设自动填好默认地址与推荐模型，用户仍可自由覆写。 */
@Serializable
enum class AiProviderPreset(
    val labelZh: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
) {
    OPENAI_COMPAT("OpenAI 兼容", "https://api.openai.com/v1", "gpt-4o-mini"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
    OPENCODE("OpenCode Go", "https://opencode.ai/zen/go/v1", "deepseek-v4.1-flash"),
    DOUBAO_ARK("豆包（火山方舟）", "https://ark.cn-beijing.volces.com/api/v3", ""),
    QWEN("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    OLLAMA("本地 Ollama", "http://localhost:11434/v1", "qwen2.5:7b"),
    CUSTOM("自定义接口", "", ""),
}

/**
 * 一套可切换的端点配置。密钥不放入此结构，按 `profileKeyId()` 存在系统安全存储中。
 */
@Serializable
data class AiEndpointProfile(
    val id: String,
    val label: String,
    val preset: AiProviderPreset = AiProviderPreset.OPENAI_COMPAT,
    val baseUrl: String = preset.defaultBaseUrl,
    val model: String = preset.defaultModel,
    val temperature: Float = 0.6f,
    val maxTokens: Int = 900,
) {
    fun profileKeyId(): String = "llm.profile.$id"

    /** 是否为 OpenCode 网关（OpenCode Go 要求携带 `x-opencode-session` 路由头）。 */
    fun isOpenCodeEndpoint(): Boolean =
        preset == AiProviderPreset.OPENCODE ||
            normalizedBaseUrl().contains("opencode.ai/zen", ignoreCase = true)

    /** 除 Authorization 外，特定服务商网关所需的附加请求头。 */
    fun extraHeaders(sessionId: String = "yuji-$id"): Map<String, String> =
        if (isOpenCodeEndpoint()) {
            mapOf(
                "x-opencode-session" to sessionId.ifBlank { "yuji-$id" },
                "User-Agent" to "yuji/1.0",
            )
        } else {
            emptyMap()
        }

    /** 去掉尾斜杠；对本地 Ollama 忘写 `/v1` 做宽容补齐（借鉴 Firefly `llm.rs`）。 */
    fun normalizedBaseUrl(): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val isLocalOllama = trimmed.contains(":11434")
        return if (isLocalOllama && !trimmed.endsWith("/v1")) "$trimmed/v1" else trimmed
    }

    fun chatCompletionsUrl(): String {
        val base = normalizedBaseUrl()
        return if (base.isEmpty()) "" else "$base/chat/completions"
    }

    fun modelsUrl(): String {
        val base = normalizedBaseUrl()
        return if (base.isEmpty()) "" else "$base/models"
    }

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (id.isBlank()) errors += "配置 id 不能为空"
        val base = normalizedBaseUrl()
        if (base.isBlank()) {
            errors += "Base URL 不能为空"
        } else if (!base.startsWith("https://") && !base.startsWith("http://")) {
            errors += "Base URL 必须以 http:// 或 https:// 开头"
        }
        if (model.isBlank()) errors += "模型名称不能为空"
        if (temperature < 0f || temperature > 2f) errors += "temperature 必须在 0.0–2.0 之间"
        if (maxTokens !in 64..16384) errors += "maxTokens 必须在 64–16384 之间"
        return errors
    }

    companion object {
        fun fromPreset(id: String, preset: AiProviderPreset, label: String = preset.labelZh): AiEndpointProfile =
            AiEndpointProfile(id = id, label = label, preset = preset)
    }
}

/** 掩码回显（借鉴 Tenon）：UI 与日志永不显示明文。 */
fun maskSecretText(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return "未配置"
    if (value.length <= 8) return "****"
    return "${value.take(4)}****${value.takeLast(4)}"
}
