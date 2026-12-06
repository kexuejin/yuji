package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.MediaResource
import app.yuji.atlas.model.PackArcEntry
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PersonRelation
import app.yuji.atlas.model.WorldSyncEvent
import com.rafambn.kflate.KFlate
import com.rafambn.kflate.decompression.Gzip
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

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

    private suspend fun <T> readList(
        pack: PackManifest,
        stem: String,
        serializer: DeserializationStrategy<List<T>>,
    ): List<T> {
        val gzPath = "${PackStore.PACKS_DIR}/${pack.id}/$stem.json.gz"
        val gzBytes = assets.read(gzPath)
        if (gzBytes != null) {
            val text = KFlate.decompress(gzBytes, Gzip(maxOutputSize = 8 * 1024 * 1024)).decodeToString()
            return json.decodeFromString(serializer, text)
        }
        val plainPath = "${PackStore.PACKS_DIR}/${pack.id}/$stem.json"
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
