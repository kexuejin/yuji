package app.yuji.atlas.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * AI 能力的地基：模型只能通过**只读工具**读取本地数据，回答必须带引用。
 *
 * 这样设计的原因：地图产品里"答得对"比"答得像"重要。模型不做检索、不做计算，
 * 只做"自然语言 → 工具调用序列 + 措辞"；每条结论都能回指到本地实体 id，
 * 用户点一下就能在地图上定位。接任意 LLM（BYO key / 端侧 / 未来服务端）
 * 都只需要实现 [LlmProvider]，工具层与 UI 不用改。
 */
@Serializable
enum class CitationKind { EVENT, PERSON, CITY, POLITY, PLACE, PASS, SNAPSHOT }

/** 可点击的出处。id 必须是本地可解析的实体 id（与 lore/快照索引一致）。 */
data class Citation(
    val kind: CitationKind,
    val id: String,
    val label: String,
    val year: Int? = null,
)

/** 工具参数 schema（JSON Schema 子集），给模型看，也给注册表做校验。 */
data class ToolSpec(
    val id: String,
    val description: String,
    val parameters: JsonObject,
)

data class ToolResult(
    val ok: Boolean,
    val data: JsonElement? = null,
    val citations: List<Citation> = emptyList(),
    val error: String? = null,
) {
    companion object {
        fun failure(message: String) = ToolResult(ok = false, error = message)
    }
}

/** 一个只读查询能力。实现方不得修改状态、不得联网。 */
interface AtlasTool {
    val spec: ToolSpec

    suspend fun run(args: JsonObject): ToolResult
}

/** 工具注册表：给模型列工具、按 id 执行；重复 id 直接失败（避免"看起来注册了"）。 */
class ToolRegistry(tools: List<AtlasTool>) {
    private val byId: Map<String, AtlasTool> = tools.associateBy { it.spec.id }

    init {
        require(byId.size == tools.size) {
            "工具 id 重复：${tools.groupBy { it.spec.id }.filter { it.value.size > 1 }.keys}"
        }
        tools.forEach { tool ->
            require(tool.spec.id.isNotBlank()) { "工具 id 不能为空" }
            require(tool.spec.description.isNotBlank()) { "工具 ${tool.spec.id} 缺少描述（模型无法正确选择）" }
        }
    }

    fun specs(): List<ToolSpec> = byId.values.map { it.spec }

    fun tool(id: String): AtlasTool? = byId[id]

    suspend fun execute(id: String, args: JsonObject): ToolResult =
        byId[id]?.run(args) ?: ToolResult.failure("未知工具：$id")
}
