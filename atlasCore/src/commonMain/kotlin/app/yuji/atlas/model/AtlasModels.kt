package app.yuji.atlas.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** 州道政区图层名常量（供 data 与 map 共享，避免 data 反向依赖 map）。 */
const val REGION_LAYER = "region"

/** 一个疆域快照（来自上游 export_geojson，已去 CHGIS 层）。 */
@Serializable
data class Snapshot(
    val name: String,
    val caption: String = "",
    val note: String = "",
    @SerialName("from") val fromYear: Int? = null,
    @SerialName("to") val toYear: Int? = null,
    val bbox: List<Double> = emptyList(),
    val features: List<GeoFeature> = emptyList(),
)

@Serializable
data class GeoFeature(
    val type: String = "Feature",
    val properties: GeoProperties = GeoProperties(),
    val geometry: Geometry? = null,
)

@Serializable
data class GeoProperties(
    val layer: String? = null,
    val title: String? = null,
    @SerialName("title_en") val titleEn: String? = null,
    val category: String? = null,
    val anchor: List<Double>? = null,
    // 批次2 增强图层按年过滤字段。必须 Int?：缺省 null=永存，coerceInputValues 只作用于非 null 类型，
    // 用 Int 会把 null 强制成 0（公元前 1 年）造成空区间（与 StrategicPass.vanish 同款坑）。
    val appear: Int? = null,
    val vanish: Int? = null,
    @SerialName("from") val fromYear: Int? = null,
    @SerialName("to") val toYear: Int? = null,
    val year: Int? = null,
    val name: String? = null,
    val kind: String? = null,
    // 上游 polity 图层自带的分色与角色：tint 是十六进制（如 "#7a4988"），role=main 是当期主角政权。
    // 此前没有解析这两个字段，导致所有疆域都画成同一个青绿色、每个朝代看起来一模一样。
    val tint: String? = null,
    val role: String? = null,
    // 水系等级（河流 1–5、湖泊 1–3）：上游用它决定线宽/填充深浅，主干与支流要拉开层次。
    val rank: Int? = null,
)

@Serializable
data class Geometry(
    val type: String,
    val coordinates: JsonElement = JsonArray(emptyList()), // 原始嵌套数组，装配 GeoJSONSource 用
) {
    @Transient
    @kotlin.concurrent.Volatile
    private var cachedFlatRings: List<DoubleArray>? = null

    @Transient
    @kotlin.concurrent.Volatile
    private var cachedRingSignature: String? = null

    /**
     * 预解码的扁平环坐标（`[lon0, lat0, lon1, lat1, ...]`），避免主线程反复遍历 JsonArray/JsonPrimitive。
     */
    fun flatRings(): List<DoubleArray> = cachedFlatRings ?: run {
        val decoded = GeoJsonDecoder.allFlatRings(coordinates)
        cachedFlatRings = decoded
        decoded
    }

    /** 在后台线程反序列化后预热环坐标缓存。 */
    fun predecode() {
        flatRings()
    }

    /** 量化到 0.01° 的几何签名（与 AtlasMapView.ringSignature 语义完全一致），带缓存避免重复拼接。 */
    fun ringSignature(): String = cachedRingSignature ?: run {
        val rings = flatRings()
        val totalDoubles = rings.sumOf { it.size }
        val sb = StringBuilder(totalDoubles * 6)
        for (rIdx in rings.indices) {
            if (rIdx > 0) sb.append('|')
            val ring = rings[rIdx]
            var i = 0
            while (i + 1 < ring.size) {
                if (i > 0) sb.append(';')
                sb.append((ring[i] * 100.0).toInt())
                sb.append(',')
                sb.append((ring[i + 1] * 100.0).toInt())
                i += 2
            }
        }
        sb.toString().also { cachedRingSignature = it }
    }
}

/** 批次2：一个增强图层（河流/湖泊/廊道/城邑/里程碑/邻国）。yearFields 由打包端声明。 */
@Serializable
data class AtlasLayer(
    val name: String,
    val kind: String = "",
    @SerialName("yearFields") val yearFields: List<String> = emptyList(),
    val bbox: List<Double> = emptyList(),
    val features: List<GeoFeature> = emptyList(),
)

/** 完整数据包（atlas.json.gz 解压后的根）。 */
@Serializable
data class AtlasBundle(
    val license: String = "",
    val generated: String = "",
    val vendorCommit: String = "",
    val snapshots: List<Snapshot> = emptyList(),
    val lore: Lore = Lore(),
)

@Serializable
data class Lore(
    // 元素为混合类型数组：[year:Int, era:String, level:Int, emperorZh:String, emperorEn:String]
    @SerialName("CHINESE_ERA_SPANS") val eraSpans: List<JsonArray> = emptyList(),
    @SerialName("PERSON_PROFILES") val persons: List<PersonProfile> = emptyList(),
    @SerialName("HISTORICAL_JOURNEYS") val journeys: List<Journey> = emptyList(),
    @SerialName("CITY_LORE") val cities: List<CityLore> = emptyList(),
    @SerialName("PLACE_LANDMARK_EVENTS") val events: List<LandmarkEvent> = emptyList(),
    @SerialName("STRATEGIC_PASSES") val passes: List<StrategicPass> = emptyList(),
    @SerialName("GUQIN_TRACKS") val guqin: List<GuqinTrack> = emptyList(),
    @SerialName("PLACE_GAZETTEER") val gazetteer: List<PlaceGazetteer> = emptyList(),
    @SerialName("POLITY_PROFILES") val polities: List<PolityProfile> = emptyList(),
    // 归属元数据：随 lore 一起进包（atlas.json.gz 是门禁基线不进 App），设置页据此显示真实来源
    @SerialName("LICENSE_NOTE") val licenseNote: String = "",
    @SerialName("VENDOR_COMMIT") val vendorCommit: String = "",
)

@Serializable
data class PersonProfile(
    val key: String,
    val zh: String,
    val en: String = "",
    @SerialName("courtesyZh") val courtesyZh: String = "",
    @SerialName("dynastyKey") val dynastyKey: String = "",
    val span: List<Int> = emptyList(),
    val aliases: List<String> = emptyList(),
    /** 跨包同人对齐外部标识（如 `["wikidata:Q7214"]`），用于合并去重；旧数据缺省为空。 */
    @SerialName("sameAs") val sameAs: List<String> = emptyList(),
    @SerialName("evCount") val evCount: Int = 0,
    /** 事件行迹（点事溯局）与人物共用 PERSON_PROFILES；isStory=true 时 stops/camps 才是主体。 */
    @SerialName("isStory") val isStory: Boolean = false,
    @SerialName("descZh") val descZh: String = "",
    val camps: List<StoryCamp> = emptyList(),
    val stops: List<StoryStop> = emptyList(),
)

/** 双阵营沙盘的一方：颜色来自上游，缺省在 UI 层回退主题色。 */
@Serializable
data class StoryCamp(
    val key: String,
    val zh: String,
    val en: String = "",
    val color: String = "",
    @SerialName("calmColor") val calmColor: String = "",
)

/** 事件行迹的一个站点；fromCoord/via/prongs 是逐站推进时的真实行军几何。 */
@Serializable
data class StoryStop(
    val year: Int,
    @SerialName("dynastyKey") val dynastyKey: String = "",
    @SerialName("subEraZh") val subEraZh: String = "",
    @SerialName("actZh") val actZh: String = "",
    val camp: String = "",
    @SerialName("ancientZh") val ancientZh: String = "",
    @SerialName("modernZh") val modernZh: String = "",
    val coord: List<Double> = emptyList(),
    @SerialName("fromCoord") val fromCoord: List<Double> = emptyList(),
    @SerialName("fromStopIdx") val fromStopIdx: Int = -1,
    @SerialName("fromLabelZh") val fromLabelZh: String = "",
    val via: List<List<Double>> = emptyList(),
    val prongs: List<StoryProng> = emptyList(),
    val actors: List<StoryActor> = emptyList(),
    @SerialName("titleZh") val titleZh: String = "",
    @SerialName("descZh") val descZh: String = "",
    @SerialName("quoteZh") val quoteZh: String = "",
    @SerialName("isMapChange") val isMapChange: Boolean = false,
)

@Serializable
data class StoryProng(
    @SerialName("fromCoord") val fromCoord: List<Double> = emptyList(),
    @SerialName("fromStopIdx") val fromStopIdx: Int = -1,
    val via: List<List<Double>> = emptyList(),
    val camp: String = "",
    @SerialName("fromLabelZh") val fromLabelZh: String = "",
)

@Serializable
data class StoryActor(
    val zh: String,
    val en: String = "",
    val key: String = "",
    val camp: String = "",
)

@Serializable
data class Journey(
    val key: String,
    @SerialName("dynastyKey") val dynastyKey: String = "",
    val color: String = "#a83b24",
    @SerialName("shortZh") val shortZh: String = "",
    @SerialName("titleZh") val titleZh: String = "",
    @SerialName("spanZh") val spanZh: String = "",
    // 英文侧：base 6 条行旅本来就带 shortEn/titleEn/spanEn，此前 model 没接，
    // 英文界面只能显示中文标题（与 CityLore 的 tagEn/descEn 是同一类「上游有、模型丢」的缺口）。
    @SerialName("shortEn") val shortEn: String = "",
    @SerialName("titleEn") val titleEn: String = "",
    @SerialName("spanEn") val spanEn: String = "",
    val stops: List<JourneyStop> = emptyList(),
)

@Serializable
data class JourneyStop(
    val year: Int,
    @SerialName("eraZh") val eraZh: String = "",
    val coord: List<Double> = emptyList(),
    @SerialName("ancientZh") val ancientZh: String = "",
    @SerialName("modernZh") val modernZh: String = "",
    @SerialName("titleZh") val titleZh: String = "",
    // UX H1：上游每站 18 字段，旧 model 只取 7 个，诗词原文与详情被 ignoreUnknownKeys 丢弃
    @SerialName("descZh") val descZh: String = "",
    @SerialName("quoteZh") val quoteZh: String = "",
    @SerialName("via") val via: List<List<Double>> = emptyList(),
    @SerialName("ancientEn") val ancientEn: String = "",
    @SerialName("modernEn") val modernEn: String = "",
    @SerialName("titleEn") val titleEn: String = "",
    @SerialName("descEn") val descEn: String = "",
    @SerialName("quoteEn") val quoteEn: String = "",
    // 双人并看：上游每站带 persons 标签（如 744 洛阳 ["libai","dufu"]），此前被静默丢弃
    val persons: List<String> = emptyList(),
)

@Serializable
data class CityLore(
    val modern: String,
    val coord: List<Double> = emptyList(),
    @SerialName("tagZh") val tagZh: String = "",
    @SerialName("descZh") val descZh: String = "",
    // 批次 H22e：上游 87 条城池**全部**带 tagEn/descEn，模型此前没接，英文界面只能显示中文简介。
    @SerialName("tagEn") val tagEn: String? = null,
    @SerialName("descEn") val descEn: String? = null,
)

@Serializable
data class LandmarkEvent(
    val id: String,
    @SerialName("dynastyKey") val dynastyKey: String = "",
    val year: Int,
    // 批次 H18：数据里 757 条有 101 条带月份，此前模型没接，ignoreUnknownKeys 直接丢掉。
    // 有了它「天宝十四载（755）十一月」才能落到卡片上，与网页版同精度。
    // 用 Float 而不是 Int：上游有 3 条写成 8.5 / 1.5 / 6.5，表示该月中段
    // （如「借汉水秋汛」的八月中），用 Int 会让整个 lore 反序列化失败——真机是整屏空白。
    val month: Float? = null,
    val coord: List<Double> = emptyList(),
    val site: String = "",
    val zh: String = "",
    // 故事版叙述（现代白话，面向普通读者）：与 zh 同一史实、不同文风。
    // 老版本 App 不认识该字段会自动忽略，仍回退到 zh。
    @SerialName("storyZh") val storyZh: String? = null,
    // 故事版的英文译文（data 补的 storyEn）：英文界面优先它，缺失回退 storyZh。
    @SerialName("storyEn") val storyEn: String? = null,
    // 批次 H22e：757 条大事全部带 en/siteEn，同样被 ignoreUnknownKeys 丢掉了。
    @SerialName("en") val en: String? = null,
    @SerialName("siteEn") val siteEn: String? = null,
    // 双人并看：755 条事件里 115 条带 persons（90 位人物），是无正式行迹人物的轨道来源
    val persons: List<String> = emptyList(),
)

@Serializable
data class StrategicPass(
    val key: String,
    @SerialName("ancientZh") val ancientZh: String = "",
    @SerialName("modernZh") val modernZh: String = "",
    val coord: List<Double> = emptyList(),
    // review P1-1：上游 19/20 关隘 vanish 为 null；用 Int? 避免 coerceInputValues 把 null 强制成 0 造成空区间
    val appear: Int? = null,
    val vanish: Int? = null,
    @SerialName("focusYear") val focusYear: Int = 0,
    @SerialName("rangeZh") val rangeZh: String = "",
    @SerialName("chokepointZh") val chokepointZh: String = "",
)

@Serializable
data class GuqinTrack(
    val zh: String,
    val en: String = "",
    val mp3: String = "",
    /** Wikimedia Commons 的 Ogg 原件（public domain）：音频以转码 m4a 随包内置，这里保留原件 URL 作来源凭据。 */
    val ogg: String = "",
)

@Serializable
data class PlaceGazetteer(
    val name: String,
    val aliases: List<String> = emptyList(),
    val modern: String = "",
    val coord: List<Double> = emptyList(),
)

@Serializable
data class PolityProfile(
    val key: String,
    val zh: String,
    val en: String = "",
    val titles: List<String> = emptyList(),
    val from: Int = 0,
    val to: Int = 0,
    // 批次 H12：原先只有上面 5 个字段，ignoreUnknownKeys 把数据里 11068 字的 summaryZh、
    // 94 条的 rulersZh、全部 keywords/seatZh 全丢了 —— 112 份政权档案在 UI 里读不到一个字。
    // 新字段全给默认值：旧产物缺字段时不炸。
    @SerialName("seatZh") val seatZh: String = "",
    val aliases: List<String> = emptyList(),
    @SerialName("rulersZh") val rulersZh: String = "",
    val keywords: List<String> = emptyList(),
    @SerialName("summaryZh") val summaryZh: String = "",
)
