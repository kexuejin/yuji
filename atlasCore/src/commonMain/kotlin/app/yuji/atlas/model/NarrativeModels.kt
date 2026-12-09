package app.yuji.atlas.model

import kotlinx.serialization.Serializable

/** 朝代兴衰阶段：兴起 / 鼎盛 / 转折 / 衰落。 */
@Serializable
enum class ArcStageKind(val labelZh: String) {
    RISE("兴起"),
    PEAK("鼎盛"),
    TURNING("转折"),
    DECLINE("衰落"),
}

@Serializable
data class ArcStage(
    val stage: ArcStageKind,
    val fromYear: Int,
    val toYear: Int,
    val titleZh: String,
    val titleEn: String = "",
    val policyZh: String = "",
    val causeZh: String = "",
    // 英文侧（与 titleEn 同源补齐）：缺失时界面回退中文，和 en 正文的回退规则一致。
    val policyEn: String = "",
    val causeEn: String = "",
    val eventIds: List<String> = emptyList(),
)

/** 扩展包 `arcs.json.gz` 的单条兴衰阶段记录（带主键 id 与 dynastyKey，便于按包合并与门禁校验）。 */
@Serializable
data class PackArcEntry(
    val id: String,
    val dynastyKey: String,
    val stage: ArcStageKind,
    val fromYear: Int,
    val toYear: Int,
    val titleZh: String,
    val titleEn: String = "",
    val policyZh: String = "",
    val causeZh: String = "",
    val policyEn: String = "",
    val causeEn: String = "",
    val eventIds: List<String> = emptyList(),
) {
    fun toArcStage(): ArcStage = ArcStage(
        stage = stage,
        fromYear = fromYear,
        toYear = toYear,
        titleZh = titleZh,
        titleEn = titleEn,
        policyZh = policyZh,
        causeZh = causeZh,
        policyEn = policyEn,
        causeEn = causeEn,
        eventIds = eventIds,
    )
}

/** 关系或史料的证据体裁：正史信史 / 公开结构化知识库 / 诗词文学演义。 */
@Serializable
enum class EvidenceKind(val labelZh: String) {
    HISTORY("史传"),
    STRUCTURED_KB("知识库"),
    LITERATURE("诗文典故"),
}

/** 人物关系类型：亲属 / 君臣 / 师友 / 同盟 / 对手。 */
@Serializable
enum class RelationType(val labelZh: String) {
    KIN("亲属"),
    MONARCH("君臣"),
    MENTOR("师友"),
    ALLY("同盟"),
    RIVAL("对手"),
}

@Serializable
data class PersonRelation(
    val id: String,
    val fromKey: String,
    val fromZh: String,
    val toKey: String,
    val toZh: String,
    val type: RelationType,
    val labelZh: String,
    val labelEn: String = "",
    val noteZh: String = "",
    val anchorEventId: String? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val directed: Boolean = false,
    val evidenceKind: EvidenceKind = EvidenceKind.HISTORY,
    val externalId: String? = null,
    val sourceIds: List<String> = emptyList(),
)

/**
 * 扩展包 `THEMES` 维度：跨人物/事件/城池专题串联入口（themes.json.gz），
 * 可直接在多视角关系图谱工作台作为专题视图一键展开。
 */
@Serializable
data class PackTheme(
    val id: String,
    val titleZh: String,
    val titleEn: String = "",
    val subtitleZh: String = "",
    val dynastyKey: String = "",
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val personKeys: List<String> = emptyList(),
    val eventIds: List<String> = emptyList(),
    val cityModerns: List<String> = emptyList(),
)

/** 跨媒介延伸资源类型：书籍 / 纪录片 / 历史剧 / 动画 / 诗词 / 成语。 */
@Serializable
enum class MediaKind(val labelZh: String) {
    BOOK("书籍"),
    DOCUMENTARY("纪录片"),
    DRAMA("历史剧"),
    ANIME("动画"),
    POETRY("诗词"),
    IDIOM("成语"),
}

@Serializable
data class MediaResource(
    val id: String,
    val kind: MediaKind,
    val titleZh: String,
    val titleEn: String = "",
    val creator: String = "",
    val reasonZh: String = "",
    val reasonEn: String = "",
    val dynastyKeys: List<String> = emptyList(),
    val personKeys: List<String> = emptyList(),
    val eventIds: List<String> = emptyList(),
    val url: String? = null,
)

/** 同期世界史区域标签。 */
@Serializable
enum class WorldRegion(val labelZh: String) {
    EUROPE("欧洲"),
    MIDDLE_EAST("西亚与中东"),
    SOUTH_ASIA("南亚"),
    AMERICAS("美洲"),
    GLOBAL("世界格局"),
}

/** 轻量级同期世界史锚点（负数为公元前；endYear 可空，防 coerceInputValues 误转 0）。 */
@Serializable
data class WorldSyncEvent(
    val id: String,
    val fromYear: Int,
    val endYear: Int? = null,
    val region: WorldRegion,
    val titleZh: String,
    val titleEn: String = "",
    val summaryZh: String = "",
    val summaryEn: String = "",
    val contrastZh: String = "",
    val contrastEn: String = "",
)
