package app.yuji.atlas.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 导游策略插件接缝：把提示词模板、工具未命中行为与追问规则从 [AiOrchestrator] 主循环解耦。
 */
interface GuideStrategy {
    val mode: AiMode
    val defaultMaxTokens: Int?
    val failOnToolError: Boolean
    fun buildSystemPrompt(context: GuideContext): String
}

/** 原 R10 严谨查库策略：只认本地工具事实，缺引用即拒答。 */
object StrictFactStrategy : GuideStrategy {
    override val mode = AiMode.STRICT_FACT
    override val defaultMaxTokens: Int? = null
    override val failOnToolError: Boolean = true

    override fun buildSystemPrompt(context: GuideContext): String =
        "你是禹迹的历史查询助手。只依据工具返回的事实回答；" +
            "每条事实都要能被引用回本地实体。找不到就直说没有载籍，不要推测。"
}

/**
 * v0.3.0 故事串讲策略：先调本地工具锚定年份/地点/人物，再用模型知识把前因后果讲活，
 * 并在末尾附一段结构化追问 JSON，驱动用户持续探索。
 */
object GuidedStoryStrategy : GuideStrategy {
    override val mode = AiMode.GUIDED_STORY
    // 放宽输出预算，避免推理模型（如 DeepSeek V4.1 Flash）因 reasoning_tokens 截断末尾 followups JSON
    override val defaultMaxTokens: Int = 1800
    override val failOnToolError: Boolean = false

    override fun buildSystemPrompt(context: GuideContext): String {
        val isEnglish = context.locale.startsWith("en", ignoreCase = true)
        val anchorSummary = buildList {
            context.year?.let { add(if (isEnglish) "year=$it" else "当前年份=$it") }
            context.dynastyKey?.takeIf { it.isNotBlank() }?.let { add("dynasty=$it") }
            context.entityLabel?.takeIf { it.isNotBlank() }?.let { add("entity=$it") }
            context.entityId?.takeIf { it.isNotBlank() }?.let { add("entityId=$it") }
        }.joinToString(", ")

        val hintsBlock = if (context.guideHints.isNotEmpty()) {
            val prefix = if (isEnglish) "Pack hints: " else "数据包提示："
            "\n$prefix${context.guideHints.joinToString("；")}"
        } else {
            ""
        }

        return if (isEnglish) {
            buildString {
                append("You are Yuji's interactive historical guide. ")
                append("First call local read-only tools to anchor the year, polity, place, or person in the atlas. ")
                append("If a minor figure is not in the local atlas, briefly note it and continue with verified historical context, linking to contemporary world history where helpful. ")
                append("Keep the story vivid and concise (2-3 short paragraphs). ")
                append("End with a fenced JSON block ```followups ... ``` containing {\"followUps\":[{\"label\":\"...\",\"intent\":\"PERSON_LINK|CAUSALITY|POETRY_IDIOM|MEDIA_REC|WORLD_SYNC\",\"anchorKind\":\"EVENT|PERSON|PLACE|SNAPSHOT\",\"anchorId\":\"...\",\"anchorYear\":-119}]} (2-3 items; omit anchor fields if unsure).")
                if (anchorSummary.isNotBlank()) append("\nContext: $anchorSummary")
                append(hintsBlock)
            }
        } else {
            buildString {
                append("你是「禹迹」的交互式历史导游。")
                append("请先调用本地只读工具锚定当前年份、地点、事件或人物；若冷门人物本地未收录，可简短说明后结合公认史实继续把前因后果讲活，不要编造本地实体 ID。")
                append("回答控制在 2–3 个紧凑自然段，语言鲜活有故事感。")
                append("在正文末尾附一段 fenced JSON（```followups ... ```），格式为 {\"followUps\":[{\"label\":\"追问问题\",\"intent\":\"PERSON_LINK|CAUSALITY|POETRY_IDIOM|MEDIA_REC|WORLD_SYNC\",\"anchorKind\":\"EVENT|PERSON|PLACE|SNAPSHOT\",\"anchorId\":\"本地实体id\",\"anchorYear\":-119}]}，给 2–3 条自然延伸追问（不确定锚点时省略 anchor 字段）。")
                if (anchorSummary.isNotBlank()) append("\n当前时空上下文：$anchorSummary")
                append(hintsBlock)
            }
        }
    }
}

/** 实体白名单验证器：确保追问芯片里的 `anchorId` 真正在本地存在，绝不跳空。 */
fun interface AnchorValidator {
    fun isValid(kind: CitationKind, id: String): Boolean
}

data class ParsedGuidedResponse(
    val body: String,
    val followUps: List<FollowUpPrompt>,
    val parsedFromModel: Boolean,
)

/**
 * 追问解析器（借鉴 Tenon `extractJsonObject` 三级容错）：
 * 即使模型输出的 JSON 损坏或缺失，也绝不判整条回答失败，剥离残缺块后优雅降级到本地规则追问。
 */
object FollowUpParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val fencedRegex = Regex("```(?:followups|json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    fun parse(
        rawText: String,
        citations: List<Citation>,
        context: GuideContext,
        validator: AnchorValidator? = null,
    ): ParsedGuidedResponse {
        val trimmed = rawText.trim()
        val match = fencedRegex.findAll(trimmed).lastOrNull()
        val cleanBody: String
        val candidateJson: String?

        if (match != null) {
            cleanBody = trimmed.removeRange(match.range).trim()
            candidateJson = match.groupValues[1].trim()
        } else {
            // 兜底：若模型输出了未闭合的 ```followups 块，直接截掉残缺尾巴
            val brokenFence = trimmed.lastIndexOf("```")
            if (brokenFence >= 0) {
                cleanBody = trimmed.substring(0, brokenFence).trim()
                candidateJson = null
            } else {
                cleanBody = trimmed
                candidateJson = null
            }
        }

        val parsed = candidateJson?.let { decodeFollowUps(it, validator) }.orEmpty()
        if (parsed.isNotEmpty()) {
            return ParsedGuidedResponse(
                body = cleanBody.ifBlank { trimmed },
                followUps = parsed.take(3),
                parsedFromModel = true,
            )
        }
        return ParsedGuidedResponse(
            body = cleanBody.ifBlank { trimmed },
            followUps = LocalFollowUpGenerator.generate(citations, context),
            parsedFromModel = false,
        )
    }

    private fun decodeFollowUps(rawJson: String, validator: AnchorValidator?): List<FollowUpPrompt> {
        val obj = extractJsonObject(rawJson) ?: return emptyList()
        val array = (obj["followUps"] as? JsonArray) ?: return emptyList()
        return array.mapNotNull { elem ->
            val item = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val label = item["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (label.isEmpty()) return@mapNotNull null
            val intentRaw = item["intent"]?.jsonPrimitive?.contentOrNull?.uppercase()
            val intent = runCatching { FollowUpIntent.valueOf(intentRaw ?: "") }.getOrDefault(FollowUpIntent.CAUSALITY)
            val rawKind = item["anchorKind"]?.jsonPrimitive?.contentOrNull?.uppercase()
            val kind = rawKind?.let { runCatching { CitationKind.valueOf(it) }.getOrNull() }
            val rawId = item["anchorId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val year = item["anchorYear"]?.jsonPrimitive?.intOrNull

            val validAnchor = kind != null && rawId != null && (validator == null || validator.isValid(kind, rawId))
            FollowUpPrompt(
                label = label,
                intent = intent,
                anchorKind = if (validAnchor) kind else null,
                anchorId = if (validAnchor) rawId else null,
                anchorYear = year,
            )
        }
    }

    /** 三级容错 JSON 对象提取（直解 → 去首尾杂讯截取 `{...}`）。 */
    internal fun extractJsonObject(raw: String): JsonObject? {
        val text = raw.trim()
        runCatching { return json.parseToJsonElement(text).jsonObject }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) {
            runCatching { return json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }
        }
        return null
    }
}

/** 当模型未返回合法追问 JSON 时，基于本地引用与上下文生成的兜底追问。 */
object LocalFollowUpGenerator {
    fun generate(citations: List<Citation>, context: GuideContext): List<FollowUpPrompt> {
        val isEn = context.locale.startsWith("en", ignoreCase = true)
        val out = mutableListOf<FollowUpPrompt>()
        val firstPerson = citations.firstOrNull { it.kind == CitationKind.PERSON }
        val firstYear = context.year ?: citations.firstNotNullOfOrNull { it.year }

        if (firstPerson != null) {
            out += FollowUpPrompt(
                label = if (isEn) "Who were ${firstPerson.label}'s key allies or rivals?" else "讲讲${firstPerson.label}身边的关键人物关系",
                intent = FollowUpIntent.PERSON_LINK,
                anchorKind = firstPerson.kind,
                anchorId = firstPerson.id,
                anchorYear = firstPerson.year,
            )
        }
        if (firstYear != null) {
            out += FollowUpPrompt(
                label = if (isEn) "What was happening elsewhere in the world around $firstYear?" else "公元 $firstYear 年前后，世界其他地方在发生什么？",
                intent = FollowUpIntent.WORLD_SYNC,
                anchorYear = firstYear,
            )
        }
        if (out.size < 2) {
            out += FollowUpPrompt(
                label = if (isEn) "Recommend a documentary or book on this period" else "推荐一部关于这段历史的纪录片或好书",
                intent = FollowUpIntent.MEDIA_REC,
                anchorYear = firstYear,
            )
        }
        return out.take(2)
    }
}
