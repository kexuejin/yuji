package app.yuji.atlas.core.pack

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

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

/**
 * 维度宽容序列化器：未知维度名不抛异常，解码为 [Dimension.UNKNOWN]，
 * 随后由 [PackStore] / [PackInstaller] 结合 `scope.optionalDimensions` 决定降级跳过还是拒装。
 */
object LenientDimensionSerializer : KSerializer<Dimension> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("Dimension", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Dimension {
        val raw = decoder.decodeString().trim().uppercase()
        return Dimension.entries.firstOrNull { it.name == raw } ?: Dimension.UNKNOWN
    }

    override fun serialize(encoder: Encoder, value: Dimension) {
        encoder.encodeString(value.name)
    }
}

/** 可被包覆盖的维度。 */
@Serializable(with = LenientDimensionSerializer::class)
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
    /** v1：跨人物/事件/城池专题串联（themes.json.gz）。 */
    THEMES,
    /** v1：专题行旅路线（journeys.json.gz），主键 `key`。 */
    JOURNEYS,
    /** v1：逐条史源（sources.json.gz），主键 `eventId`。 */
    SOURCES,
    /** v1：成语/典故/谚语（idioms.json.gz），主键 `id`，可挂事件/人物/城池。 */
    IDIOMS,
    /** 向前兼容占位：旧端遇未知维度时用于与 `optionalDimensions` 对照裁决。 */
    UNKNOWN,
}

/**
 * 包的作用域：声明"我负责哪一段"，越界即校验失败。
 * 空列表表示"该维度不限"，但年份区间不允许为空字符串——用 null 表示不限。
 * [optionalDimensions] 声明可被旧端安全忽略的可选维度名列表。
 */
@Serializable
data class PackScope(
    val dynasties: List<String> = emptyList(),
    val from: Int? = null,
    val to: Int? = null,
    val dimensions: List<Dimension> = emptyList(),
    val optionalDimensions: List<String> = emptyList(),
) {
    fun covers(dynasty: String, year: Int, dimension: Dimension): Boolean {
        if (dynasties.isNotEmpty() && dynasties.none { DynastyKeys.matches(it, dynasty) }) return false
        if (from != null && year < from) return false
        if (to != null && year > to) return false
        if (dimensions.isNotEmpty() && dimension !in dimensions) return false
        return true
    }

    /** 该 scope 是否声明了完整年份区间（REPLACE 的硬要求）。 */
    fun hasYearRange(): Boolean = from != null && to != null
}

@Serializable
data class PackDependency(
    val id: String,
    val minVersion: Int = 1,
)

@Serializable
data class PackFile(
    val path: String,
    val sha256: String,
    val bytes: Long,
    val dimension: String? = null,
    val uncompressedBytes: Long? = null,
)

/**
 * 包清单（Pack Protocol v1）。构建期由产包管线生成，运行期由 PackStore / PackInstaller 解析。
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
    val requiresBaseSchema: Int = PackSchema.BASE_VERSION,
    val files: List<PackFile> = emptyList(),
    /** 可选声明式导游提示（零可执行代码）：装包后自动注入 AI 导游的叙事视角与开场引导。 */
    val guideHints: List<String> = emptyList(),
    // --- Pack Protocol v1 元数据字段（均带默认值，方便代码测试与渐进填报） ---
    val protocolVersion: Int = PackSchema.PROTOCOL_VERSION,
    val versionName: String = "",
    val title: String = "",
    val summary: String = "",
    val description: String = "",
    val author: String = "",
    val updatedAt: String = "",
    val homepage: String = "",
    val source: String = "own",
    val dependencies: List<PackDependency> = emptyList(),
)
