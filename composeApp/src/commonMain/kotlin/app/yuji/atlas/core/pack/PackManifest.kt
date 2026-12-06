package app.yuji.atlas.core.pack

import kotlinx.serialization.Serializable

/** 包的种类。决定合并语义与校验规则，不允许"万能包"。 */
@Serializable
enum class PackKind {
    /** 事件/城池/人物/政权等叙事内容。 */
    CONTENT,

    /** 某朝某年的几何精化（区域面细分）。必须整层替换。 */
    GEOMETRY,

    /** 语言包：字段级译文，键为实体 id。 */
    TRANSLATION,

    /** 校正包：改错字、错年，优先级最高。 */
    ERRATA,
}

/** 合并方式，从宽松到严格。 */
@Serializable
enum class MergeMode {
    /** 只补空缺，绝不覆盖（默认）。 */
    OVERLAY,

    /** 同 id 字段级替换，原值保留为 alternates。 */
    OVERRIDE,

    /** 整层替换：必须覆盖 scope 内全部年份，缺一年即拒绝。 */
    REPLACE,
}

/** 可被包覆盖的维度。 */
@Serializable
enum class Dimension {
    EVENTS,
    CITIES,
    PERSONS,
    POLITIES,
    GEOMETRY,
    TEXT,
    /** v0.3.0（M8）：人物关系网边。 */
    RELATIONS,
    /** v0.3.0（M8）：书影音、诗词、成语等延伸资源。 */
    RESOURCES,
    /** v0.3.0（M9）：同期世界史对照节点。 */
    WORLD_SYNC,
    /** v0.4.0：朝代/专题兴衰脉络阶段（arcs.json.gz）。 */
    ARCS,
}

/**
 * 包的作用域：声明"我负责哪一段"，越界即校验失败。
 * 空列表表示"该维度不限"，但年份区间不允许为空字符串——用 null 表示不限。
 */
@Serializable
data class PackScope(
    val dynasties: List<String> = emptyList(),
    val from: Int? = null,
    val to: Int? = null,
    val dimensions: List<Dimension> = emptyList(),
) {
    fun covers(dynasty: String, year: Int, dimension: Dimension): Boolean {
        if (dynasties.isNotEmpty() && dynasty !in dynasties) return false
        if (from != null && year < from) return false
        if (to != null && year > to) return false
        if (dimensions.isNotEmpty() && dimension !in dimensions) return false
        return true
    }

    /** 该 scope 是否声明了完整年份区间（REPLACE 的硬要求）。 */
    fun hasYearRange(): Boolean = from != null && to != null
}

@Serializable
data class PackFile(
    val path: String,
    val sha256: String,
    val bytes: Long,
)

/**
 * 包清单。构建期由 pack_composer 生成，运行期由 PackStore 解析。
 *
 * [priority] 越大越优先：base=0，errata=10，朝代详包=20，自有几何=30。
 * [reviewedBy] 对 OVERRIDE 必填——未经人审的覆盖不允许生效。
 */
@Serializable
data class PackManifest(
    val id: String,
    val version: Int,
    val kind: PackKind,
    val scope: PackScope,
    val license: String,
    val priority: Int = 20,
    val merge: MergeMode = MergeMode.OVERLAY,
    val reviewedBy: String? = null,
    // 默认跟随 [PackSchema.BASE_VERSION]，避免新建清单默认声明过期 schema（v0.4.0 起为 4）。
    val requiresBaseSchema: Int = PackSchema.BASE_VERSION,
    val files: List<PackFile> = emptyList(),
    /** 可选声明式导游提示（零可执行代码）：装包后自动注入 AI 导游的叙事视角与开场引导。 */
    val guideHints: List<String> = emptyList(),
)
