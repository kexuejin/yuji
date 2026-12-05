package app.yuji.atlas.core.ai

/**
 * 一条可展示的回答。事实性回答必须带引用——没有引用就只能说"没有载籍"，
 * 不能让模型把"看起来合理"填进去。这条规矩放在构造处，而不是 UI 层。
 */
data class Answer(
    val text: String,
    val citations: List<Citation>,
    val toolTrace: List<String> = emptyList(),
)

object AnswerBuilder {
    fun grounded(text: String, citations: List<Citation>, toolTrace: List<String> = emptyList()): Result<Answer> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("回答不能为空"))
        if (citations.isEmpty()) return Result.failure(IllegalArgumentException("事实性回答必须带引用"))
        val deduped = citations.distinctBy { it.kind to it.id }
        return Result.success(Answer(text, deduped, toolTrace))
    }
}

/**
 * LLM 接入缝：只约束"问什么、拿到什么"，不绑 provider。
 * BYO key / 本地模型 / 未来服务端代理都实现这一个接口；没有实现时全部功能
 * 仍可用（L1 离线旁白 + 本地检索），AI 是增强不是依赖。
 */
interface LlmProvider {
    val id: String
    suspend fun complete(request: LlmRequest): LlmTurn
}

data class LlmRequest(
    val system: String,
    val user: String,
    val tools: List<ToolSpec>,
    val history: List<LlmMessage> = emptyList(),
)

data class LlmMessage(val role: Role, val content: String) {
    enum class Role { USER, ASSISTANT, TOOL }
}

data class LlmTurn(
    val text: String?,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val error: String? = null,
)

data class LlmToolCall(val toolId: String, val arguments: kotlinx.serialization.json.JsonObject)

/** 没有配置任何模型时的兜底：明确说"未接入"，而不是静默返回空。 */
object NoLlm : LlmProvider {
    override val id = "none"
    override suspend fun complete(request: LlmRequest): LlmTurn =
        LlmTurn(text = null, error = "未配置 AI provider")
}
