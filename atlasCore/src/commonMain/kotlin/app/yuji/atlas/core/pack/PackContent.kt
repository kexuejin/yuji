package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.core.gzipDecompress
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.IdiomProfile
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PackEventSource
import app.yuji.atlas.model.MediaResource
import app.yuji.atlas.model.PackArcEntry
import app.yuji.atlas.model.PackTheme
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PersonRelation
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.WorldSyncEvent
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class PackGeometrySlice(
    val yearFrom: Int,
    val yearTo: Int,
    val features: List<GeoFeature>,
)

/**
 * 扩展包内容读取（v0.3.0 支持 EVENTS / RELATIONS / RESOURCES / WORLD_SYNC；v0.4.0 增 PERSONS）。
 *
 * PERSONS 维度让包可以「声明式新增人物」：记录即 [PersonProfile] 一条，key 走
 * `own_<dynasty>_pe_*` 命名空间。只在 base 人物表里没有、而本包事件/关系确实需要时使用，
 * 构建期门禁会强制「先声明后引用」（见 tools/build-data/verify_packs.py）。
 *
 * 约定：优先读 `<packs>/<id>/<name>.json.gz`，不存在时兼容未压缩 `<packs>/<id>/<name>.json`。
 */
class PackContent(
    private val assets: AssetSource,
    private val json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
) {
    suspend fun events(pack: PackManifest): List<LandmarkEvent> =
        readList(pack, "events", ListSerializer(LandmarkEvent.serializer()))

    suspend fun relations(pack: PackManifest): List<PersonRelation> =
        readList(pack, "relations", ListSerializer(PersonRelation.serializer()))

    suspend fun resources(pack: PackManifest): List<MediaResource> =
        readList(pack, "resources", ListSerializer(MediaResource.serializer()))

    suspend fun worldSync(pack: PackManifest): List<WorldSyncEvent> =
        readList(pack, "world_sync", ListSerializer(WorldSyncEvent.serializer()))

    /** 包内声明的人物画像（PERSONS 维度）；没有该维度时为空列表。 */
    suspend fun persons(pack: PackManifest): List<PersonProfile> =
        readList(pack, "persons", ListSerializer(PersonProfile.serializer()))

    /** 包内声明的朝代/专题兴衰脉络（ARCS 维度）；没有该维度时为空列表。 */
    suspend fun arcs(pack: PackManifest): List<PackArcEntry> =
        readList(pack, "arcs", ListSerializer(PackArcEntry.serializer()))

    /** 包内声明的多视角专题脉络（THEMES 维度）；没有该维度时为空列表。 */
    suspend fun themes(pack: PackManifest): List<PackTheme> =
        readList(pack, "themes", ListSerializer(PackTheme.serializer()))

    /** 包内声明的城池沿革补丁（CITIES 维度，主键 modern）；没有该维度时为空列表。 */
    suspend fun cities(pack: PackManifest): List<CityLore> =
        readList(pack, "cities", ListSerializer(CityLore.serializer()))

    /** 包内声明的政权/年号扩展（POLITIES 维度，主键 key）；没有该维度时为空列表。 */
    suspend fun polities(pack: PackManifest): List<PolityProfile> =
        readList(pack, "polities", ListSerializer(PolityProfile.serializer()))

    /** 包内声明的专题行旅路线（JOURNEYS 维度，主键 key）；没有该维度时为空列表。 */
    suspend fun journeys(pack: PackManifest): List<Journey> =
        readList(pack, "journeys", ListSerializer(Journey.serializer()))

    /** 包内声明的逐条史源（SOURCES 维度，主键 eventId）；没有该维度时为空列表。 */
    suspend fun sources(pack: PackManifest): List<PackEventSource> =
        readList(pack, "sources", ListSerializer(PackEventSource.serializer()))

    /** 包内声明的成语/典故（IDIOMS 维度，主键 id）；没有该维度时为空列表。 */
    suspend fun idioms(pack: PackManifest): List<IdiomProfile> =
        readList(pack, "idioms", ListSerializer(IdiomProfile.serializer()))

    /** 包内声明的政区几何替换切片（GEOMETRY 维度）；没有该维度时为空列表。 */
    suspend fun geometry(pack: PackManifest): List<PackGeometrySlice> =
        readList(pack, "geometry", ListSerializer(PackGeometrySlice.serializer()))

    private suspend fun <T> readList(
        pack: PackManifest,
        stem: String,
        serializer: DeserializationStrategy<List<T>>,
    ): List<T> {
        val gzName = "$stem.json.gz"
        val plainName = "$stem.json"
        // 清单已声明文件列表时直接按清单剪枝，避免对不存在的维度做无意义的资产探测
        if (pack.files.isNotEmpty()) {
            val hasGz = pack.files.any { it.path == gzName }
            val hasPlain = pack.files.any { it.path == plainName }
            if (!hasGz && !hasPlain) return emptyList()
            if (hasGz) {
                val gzBytes = assets.read("${PackStore.PACKS_DIR}/${pack.id}/$gzName") ?: return emptyList()
                val text = gzipDecompress(gzBytes, maxOutputSize = 8 * 1024 * 1024).decodeToString()
                return json.decodeFromString(serializer, text)
            }
            val plainBytes = assets.read("${PackStore.PACKS_DIR}/${pack.id}/$plainName") ?: return emptyList()
            return json.decodeFromString(serializer, plainBytes.decodeToString())
        }
        val gzPath = "${PackStore.PACKS_DIR}/${pack.id}/$gzName"
        val gzBytes = assets.read(gzPath)
        if (gzBytes != null) {
            val text = gzipDecompress(gzBytes, maxOutputSize = 8 * 1024 * 1024).decodeToString()
            return json.decodeFromString(serializer, text)
        }
        val plainPath = "${PackStore.PACKS_DIR}/${pack.id}/$plainName"
        val plainBytes = assets.read(plainPath) ?: return emptyList()
        return json.decodeFromString(serializer, plainBytes.decodeToString())
    }
}

/**
 * 合并规则与 [MergeMode] 一一对应。纯函数：运行期与构建期门禁共用同一份语义，
 * 不允许两边各写一套「差不多」的合并逻辑。
 *
 * - OVERLAY：只补 base 里没有的 id（默认，最安全）；
 * - OVERRIDE：同 id 用 extra 整条替换，extra 里 base 没有的 id 追加；
 * - REPLACE：整层用 extra（调用前必须由 [PackResolver] 校验覆盖完整年份）。
 */
object ContentMerge {
    fun merge(
        base: List<LandmarkEvent>,
        extra: List<LandmarkEvent>,
        mode: MergeMode,
    ): List<LandmarkEvent> = mergeById(base, extra, mode) { it.id }

    fun <T> mergeById(
        base: List<T>,
        extra: List<T>,
        mode: MergeMode,
        idOf: (T) -> String,
    ): List<T> = when (mode) {
        MergeMode.OVERLAY -> {
            val known = base.mapTo(HashSet(), idOf)
            base + extra.filter { idOf(it) !in known }
        }

        MergeMode.OVERRIDE -> {
            val byId = extra.associateBy(idOf)
            val known = base.mapTo(HashSet(), idOf)
            base.map { byId[idOf(it)] ?: it } + extra.filter { idOf(it) !in known }
        }

        MergeMode.REPLACE -> extra
    }
}
