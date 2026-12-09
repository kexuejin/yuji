package app.yuji.atlas.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * AI 导游模式：
 * - [STRICT_FACT] 严谨查库（原 R10 纪律）：仅依据工具返回事实，无引用即判失败；
 * - [GUIDED_STORY] 导游串讲（v0.3.0）：先调工具锚定本地时空，再展开故事并输出可点击追问。
 */
@Serializable
enum class AiMode {
    STRICT_FACT,
    GUIDED_STORY,
}

/** 延伸追问的意图分类，供 UI 展示标签与统计。 */
@Serializable
enum class FollowUpIntent {
    PERSON_LINK,
    CAUSALITY,
    POETRY_IDIOM,
    MEDIA_REC,
    WORLD_SYNC,
}

/**
 * 一条可点击的延伸追问芯片。
 *
 * [anchorId] 若非空，必须已经过本地实体索引白名单校验；非法锚点会被编排器剥离，
 * 避免用户点击芯片后跳空。
 */
@Serializable
data class FollowUpPrompt(
    val label: String,
    val intent: FollowUpIntent,
    val anchorKind: CitationKind? = null,
    val anchorId: String? = null,
    val anchorYear: Int? = null,
)

/** 当前地图/详情页注入的时空上下文，供导游策略拼装系统提示与本地兜底追问。 */
data class GuideContext(
    val year: Int? = null,
    val dynastyKey: String? = null,
    val entityKind: CitationKind? = null,
    val entityId: String? = null,
    val entityLabel: String? = null,
    val locale: String = "zh-Hans",
    val guideHints: List<String> = emptyList(),
)

/**
 * 提供商错误分类（借鉴 Firefly `llm.rs`）：把上下文溢出单独分流，
 * 供 `AiSession` 触发自动裁剪重试，而不与 401/429/网络错误混为一谈。
 */
enum class LlmErrorKind {
    NONE,
    CONTEXT_LENGTH_EXCEEDED,
    AUTH,
    RATE_LIMIT,
    NETWORK,
    OTHER,
}

/**
 * 一条可展示的回答。
 *
 * 事实性回答（[AiMode.STRICT_FACT]）必须带引用——没有引用就只能说"没有载籍"，
 * 这条规矩放在 [AnswerBuilder.grounded] 构造处，而不是 UI 层。
 * 叙事性回答（[AiMode.GUIDED_STORY]）允许在本地未收录时以 [isGroundedFallback]=true
 * 显式标注并继续讲解，但仍将本地载籍（[citations]）与叙事正文在数据层严格分离。
 */
data class Answer(
    val text: String,
    val citations: List<Citation>,
    val toolTrace: List<String> = emptyList(),
    val mode: AiMode = AiMode.STRICT_FACT,
    val followUps: List<FollowUpPrompt> = emptyList(),
    val isGroundedFallback: Boolean = false,
)

object AnswerBuilder {
    fun grounded(text: String, citations: List<Citation>, toolTrace: List<String> = emptyList()): Result<Answer> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("回答不能为空"))
        if (citations.isEmpty()) return Result.failure(IllegalArgumentException("事实性回答必须带引用"))
        val deduped = citations.distinctBy { it.kind to it.id }
        return Result.success(Answer(text, deduped, toolTrace, mode = AiMode.STRICT_FACT))
    }

    fun guided(
        text: String,
        citations: List<Citation>,
        followUps: List<FollowUpPrompt>,
        toolTrace: List<String> = emptyList(),
        isGroundedFallback: Boolean = false,
    ): Result<Answer> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("回答不能为空"))
        val deduped = citations.distinctBy { it.kind to it.id }
        return Result.success(
            Answer(
                text = text,
                citations = deduped,
                toolTrace = toolTrace,
                mode = AiMode.GUIDED_STORY,
                followUps = followUps,
                isGroundedFallback = isGroundedFallback || deduped.isEmpty(),
            ),
        )
    }
}

/**
 * 一次 AI 问答的统一返回契约，由 [AiOrchestrator]、[AiSession] 与 [YujiHearthSession] 共用。
 */
sealed interface AiOutcome {
    data class Ok(val answer: Answer) : AiOutcome
    data class Failed(
        val reason: String,
        val errorKind: LlmErrorKind = LlmErrorKind.OTHER,
    ) : AiOutcome
}

private const val FOLLOWUP_FENCE = "```followups"

/**
 * 流式预览剥离末尾追问块：避免 ` ```followups ` 与原始 JSON 在打字机阶段一闪而过。
 */
fun stripFollowUpFenceForPreview(raw: String): String {
    val fullIdx = raw.indexOf(FOLLOWUP_FENCE)
    val beforeFull = if (fullIdx >= 0) raw.substring(0, fullIdx) else raw
    val tickIdx = beforeFull.lastIndexOf("```")
    if (tickIdx >= 0) {
        val tail = beforeFull.substring(tickIdx)
        if (FOLLOWUP_FENCE.startsWith(tail)) {
            return beforeFull.substring(0, tickIdx).trimEnd()
        }
    }
    return beforeFull.trimEnd()
}

/**
 * 导游运行期实时进度事件：供 UI 展示工具翻检提示与 SSE 打字机预览。
 */
sealed interface GuideProgress {
    data class CallingTool(val toolId: String) : GuideProgress
    data class StreamingText(val preview: String) : GuideProgress
}

/**
 * LLM 接入缝：只约束"问什么、拿到什么"，不绑 provider。
 * BYO key / OpenAI 兼容 / Anthropic / 本地模型 / 未来服务端代理都实现这一个接口；
 * 没有实现时全部功能仍可用（L1 离线旁白 + 本地检索），AI 是增强不是依赖。
 */
interface LlmProvider {
    val id: String
    suspend fun complete(request: LlmRequest): LlmTurn

    /** 可选流式补全：默认回退到非流式 [complete]，支持流式的实现可逐段回调 [onTextDelta]。 */
    suspend fun completeStream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
    ): LlmTurn = complete(request)
}

data class LlmRequest(
    val system: String,
    val user: String,
    val tools: List<ToolSpec>,
    val history: List<LlmMessage> = emptyList(),
    val maxTokens: Int? = null,
    val temperature: Float? = null,
)

data class LlmMessage(
    val role: Role,
    val content: String,
    val toolCallId: String? = null,
    val toolCalls: List<LlmToolCall> = emptyList(),
) {
    enum class Role { USER, ASSISTANT, TOOL }
}

data class LlmTurn(
    val text: String?,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val error: String? = null,
    val errorKind: LlmErrorKind = if (error == null) LlmErrorKind.NONE else LlmErrorKind.OTHER,
    val reasoning: String? = null,
)

data class LlmToolCall(
    val toolId: String,
    val arguments: JsonObject,
    val callId: String = "",
)

/** 没有配置任何模型时的兜底：明确说"未接入"，而不是静默返回空。 */
object NoLlm : LlmProvider {
    override val id = "none"
    override suspend fun complete(request: LlmRequest): LlmTurn =
        LlmTurn(text = null, error = "未配置 AI provider", errorKind = LlmErrorKind.AUTH)
}
