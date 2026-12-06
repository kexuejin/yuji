package app.yuji.atlas.data

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackGeometrySlice
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackOverlay
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackResolver
import app.yuji.atlas.core.pack.PackSchema
import app.yuji.atlas.core.LambdaAssetSource
import app.yuji.atlas.core.gzipDecompress
import app.yuji.atlas.generated.resources.Res
import app.yuji.atlas.map.RegionLayer
import app.yuji.atlas.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 疆域数据仓库：分片懒加载（修复 Android 真机 OOM）。
 *
 * 旧实现把 56MB atlas.json.gz 一次性 decodeFromString 成完整对象树，
 * 峰值 >256MB 堆，Pixel 6 真机 OOM 进不去 App。
 * 新实现启动时只加载 lore(0.3MB)+index(17KB)，地图按年份懒加载单个快照(约 260KB)。
 */
class AtlasRepository(
    private val json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
    assets: AssetSource? = null,
    /** 旧构造方式（测试用）：把函数式读取包装成 AssetSource。 */
    readBytes: suspend (String) -> ByteArray = { Res.readBytes(it) },
) {
    /** 供扩展包（[app.yuji.atlas.core.pack.PackStore]/PackContent）复用同一条资产链。 */
    val assets: AssetSource = assets ?: LambdaAssetSource(readBytes)

    /** 当前数据来源，供设置页展示与排障（"bundled" / "dir:..."）。 */
    val dataSourceId: String get() = assets.id

    companion object {
        /** 快照几何缓存上限。214 片未压缩共约 56MB，无上限会 OOM（review P1）。 */
        const val MAX_CACHED_SNAPSHOTS = 4

        /** base 数据 schema；manifest.json 里的 schemaVersion 与之不符即拒绝加载。 */
        const val BASE_SCHEMA_VERSION = PackSchema.BASE_VERSION
    }

    private suspend fun readAsset(path: String): ByteArray =
        assets.read(path) ?: error("缺少资源：$path（来源 ${assets.id}）")

    /** 旧数据没有 manifest 时不拦（兼容）；有 manifest 就必须声明且匹配。 */
    private suspend fun declaredSchema(): Int? = runCatching {
        json.parseToJsonElement(readAsset("files/atlas/manifest.json").decodeToString())
            .jsonObject["schemaVersion"]?.jsonPrimitive?.int
    }.getOrNull()

    private var lore: Lore? = null
    private var index: List<Snapshot> = emptyList()          // 仅元数据，features 为空
    /** 有界 LRU（access-order）：拖年份只保留最近 N 片几何。跨平台实现见 [LruCache]。 */
    private val snapshotCache = LruCache<String, List<GeoFeature>>(MAX_CACHED_SNAPSHOTS)

    private val cityIndex = mutableMapOf<String, MutableList<LandmarkEvent>>()
    private val personIndex = mutableMapOf<String, PersonProfile>()
    /** 批次 H12：按年分桶。757 条事件摊在 2351 年上，每次 seek 都线性扫一遍是不必要的。 */
    private val yearIndex = mutableMapOf<Int, MutableList<LandmarkEvent>>()
    /** 批次 H12：地名归一。装载时一次建好，之后只读。 */
    private var placeNames: PlaceNames? = null
    /**
     * 批次 H18：事件 → 史源（199/757 条有）。
     * 单独一个小文件（47KB）而不是塞进 8MB 的 lore：谁缺了出处一目了然，
     * 重新生成也不必重打整包。
     */
    private var eventSources: Map<String, List<MilestoneSource>> = emptyMap()

    /** 批次 H19：朝代简介（都城 + 大势）。缺文件时为空列表，主屏少一行而已。 */
    private var dynastyBriefs: List<app.yuji.atlas.model.DynastyBriefInfo> = emptyList()
    private var hantTable: String = ""
    private var englishTable: String = ""

    /** 两样都就绪才算装载完成——防止 lore 先赋值、index 失败导致的半装载锁死。 */
    val isLoaded: Boolean get() = lore != null && index.isNotEmpty()

    suspend fun load(): Result<Unit> = withContext(Dispatchers.Default) {
        if (isLoaded) return@withContext Result.success(Unit)
        try {
            val schema = declaredSchema()
            if (schema != null && schema != BASE_SCHEMA_VERSION) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "数据 schema=$schema，应用要求 $BASE_SCHEMA_VERSION；请更新数据包",
                    ),
                )
            }
            // 并发读取并解压所有启动资产，缩短冷启关键路径
            val payload = coroutineScope {
                val loreJob = async {
                    val loreBytes = gzipDecompress(
                        readAsset("files/atlas/lore.json.gz"), maxOutputSize = 8 * 1024 * 1024,
                    )
                    json.decodeFromString<Lore>(loreBytes.decodeToString())
                }
                val indexJob = async {
                    val idxBytes = gzipDecompress(
                        readAsset("files/atlas/snapshots/index.json.gz"), maxOutputSize = 4 * 1024 * 1024,
                    )
                    json.decodeFromString<List<Snapshot>>(idxBytes.decodeToString())
                }
                val sourcesJob = async {
                    runCatching {
                        json.decodeFromString<EventSourceFile>(
                            readAsset("files/atlas/event_sources.json").decodeToString(),
                        ).sources
                    }.getOrDefault(emptyMap())
                }
                val briefsJob = async {
                    runCatching {
                        json.decodeFromString<app.yuji.atlas.model.DynastyBriefs>(
                            readAsset("files/atlas/dynasty_briefs.json").decodeToString(),
                        ).briefs.values.toList()
                    }.getOrDefault(emptyList())
                }
                val hantJob = async {
                    runCatching {
                        readAsset("files/atlas/hant_s2t.json").decodeToString()
                    }.getOrDefault("")
                }
                val englishJob = async {
                    runCatching {
                        readAsset("files/atlas/strings_en.json").decodeToString()
                    }.getOrDefault("")
                }
                StartupPayload(
                    lore = loreJob.await(),
                    index = indexJob.await(),
                    sources = sourcesJob.await(),
                    briefs = briefsJob.await(),
                    hant = hantJob.await(),
                    english = englishJob.await(),
                )
            }

            // 全部成功后统一提交；buildIndex 也只在成功路径调用
            buildIndex(payload.lore)
            lore = payload.lore
            index = payload.index
            eventSources = payload.sources
            dynastyBriefs = payload.briefs
            hantTable = payload.hant
            englishTable = payload.english
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e  // 协程取消必须向上传播，不能被当成装载失败吞掉
        } catch (e: Throwable) {
            // 任何一步失败都回到干净未装载态，允许重试（旧实现被 lore!=null 早退封死）
            resetLoadedState()
            Result.failure(e)
        }
    }

    /** 清空全部装载态——失败回滚与测试重置共用。 */
    private fun resetLoadedState() {
        hantTable = ""
        englishTable = ""
        lore = null
        index = emptyList()
        snapshotCache.clear()
        layerCache.clear()
        cityIndex.clear()
        personIndex.clear()
        personKeyAliases.clear()
        yearIndex.clear()
        placeNames = null
        eventSources = emptyMap()
        dynastyBriefs = emptyList()
        packEvents = emptyList()
        packPersons = emptyList()
        packGeometries = emptyList()
    }

    /** 检查某片快照是否已在内存缓存中（用于 UI 跳过闪烁的加载指示）。 */
    fun isSnapshotCached(name: String): Boolean = snapshotCache[name] != null

    /** 按需加载单个快照的几何（地图按年份调用，带缓存，并在后台线程预解码扁平环坐标）。 */
    suspend fun loadSnapshot(name: String): Result<Snapshot> = withContext(Dispatchers.Default) {
        runCatching {
            val meta = index.first { it.name == name }
            val features = snapshotCache.getOrPut(name) {
                val bytes = gzipDecompress(
                    readAsset("files/atlas/snapshots/$name.json.gz"), maxOutputSize = 8 * 1024 * 1024,
                )
                val baseFeatures = json.decodeFromString<List<GeoFeature>>(bytes.decodeToString())
                applyGeometryPack(meta, baseFeatures).also { resolved ->
                    resolved.forEach { it.geometry?.predecode() }
                }
            }
            meta.copy(features = features)
        }
    }

    /**
     * 批次 E2：「此地历代归属」专用——读一片快照的几何，但**不写进地图快照缓存**。
     *
     * 走 [loadSnapshot] 会占用上限 4 片的 LRU：翻检十几片代表年份，会把用户正在看的
     * 那一年挤出去，地图得重解一次。这里现读现丢，峰值只多一片（约 250KB 未压缩）。
     */
    suspend fun snapshotFeaturesUncached(name: String): Result<List<GeoFeature>> =
        withContext(Dispatchers.Default) {
            runCatching {
                val bytes = gzipDecompress(
                    readAsset("files/atlas/snapshots/$name.json.gz"), maxOutputSize = 8 * 1024 * 1024,
                )
                json.decodeFromString<List<GeoFeature>>(bytes.decodeToString()).also { list ->
                    list.forEach { it.geometry?.predecode() }
                }
            }
        }

    /** 增强图层缓存（复用有界 LRU 思路，防止反复拖动年份时重复解压）。 */
    private val layerCache = LruCache<String, List<GeoFeature>>(8)

    /** 批次2：按需加载单个增强图层（features 数组），带缓存，并在后台预解码扁平环坐标。 */
    suspend fun loadLayer(name: String): Result<List<GeoFeature>> = withContext(Dispatchers.Default) {
        runCatching {
            layerCache.getOrPut(name) {
                val bytes = gzipDecompress(
                    readAsset("files/atlas/layers/$name.json.gz"), maxOutputSize = 12 * 1024 * 1024,
                )
                json.decodeFromString<List<GeoFeature>>(bytes.decodeToString()).also { list ->
                    list.forEach { it.geometry?.predecode() }
                }
            }
        }
    }

    /** 一次性加载所有已声明图层（供渲染层建缓存；图层总解压量约数 MB，可驻留）。 */
    suspend fun loadAllLayers(names: List<String>): Map<String, List<GeoFeature>> =
        names.associateWith { name -> loadLayer(name).getOrElse { emptyList() } }

    /** 从 JSON 文本装载（供单测注入小样本；仍走同一索引结构）。 */
    fun loadFromJsonText(text: String): Result<Unit> = runCatching {
        val parsed = json.decodeFromString<AtlasBundle>(text)
        buildIndex(parsed.lore)
        lore = parsed.lore
        index = parsed.snapshots
        parsed.snapshots.forEach { snapshotCache[it.name] = it.features }
        Unit
    }.onFailure {
        // 与 load() 同一条纪律：失败回到干净未装载态，允许重试。
        // 不这么做的话，先成功装载一次、再装载一份坏数据，仓库会停在上一次的索引上——
        // 单测里表现为「换了数据但查询结果没变」，真机上表现为「换了个仓库还是老内容」。
        resetLoadedState()
    }

    /** 主动淘汰单张快照缓存（内存压力时可用）；返回是否确实移除。 */
    fun evictSnapshot(name: String): Boolean = snapshotCache.remove(name) != null

    fun snapshots(): List<Snapshot> = index

    fun snapshotForYear(year: Int): Snapshot? {
        index.firstOrNull { s -> (s.fromYear ?: Int.MIN_VALUE) <= year && year <= (s.toYear ?: Int.MAX_VALUE) }
            ?.let { return it }
        return index.filter { (it.fromYear ?: Int.MIN_VALUE) <= year }
            .maxByOrNull { it.fromYear ?: Int.MIN_VALUE }
    }

    /**
     * 批次 H2：**正好**覆盖这一年的那一片；没有就返回 null。
     *
     * 与 [snapshotForYear] 的差别是「不许猜」：[snapshotForYear] 找不到就退到最近的前一片，
     * 那对地图是对的（总得画点什么），对「这一年此地属谁」却是错的——拿 1038 年的疆域
     * 回答 1120 年，读者没法从年份上看出这是近似值。这里严格按 `from..to` 包含判定，
     * 找不到就让调用方说「没有这一年的片」。
     */
    fun snapshotCovering(year: Int): Snapshot? =
        index.firstOrNull { (it.fromYear ?: Int.MIN_VALUE) <= year && year <= (it.toYear ?: Int.MIN_VALUE) }

    /** 跨包同人去重后保留的次要 key 别名表（确保另一包中引用旧 key 的事件/关系不断链）。 */
    private val personKeyAliases = mutableMapOf<String, PersonProfile>()

    /**
     * 全部人物画像 = base `PERSON_PROFILES` + 已装载包的 PERSONS 维度（按 priority 从低到高叠加）。
     * 同 key 按 [app.yuji.atlas.core.pack.MergeMode] 合并；不同 key 但共享 `sameAs` 外部标识（如
     * `wikidata:Q...`）的跨包人物自动去重并保留 key 别名映射，防止多包叠加出现双份人物卡。
     */
    private fun mergeAllPersons(): Pair<List<PersonProfile>, Map<String, PersonProfile>> {
        val base = requireLore().persons
        if (packPersons.isEmpty()) return base to emptyMap()
        val acc = base.toMutableList()
        val aliases = mutableMapOf<String, PersonProfile>()

        for (pack in packPersons.sortedBy { it.manifest.priority }) {
            if (pack.persons.isEmpty()) continue
            if (pack.manifest.merge == app.yuji.atlas.core.pack.MergeMode.REPLACE) {
                acc.clear()
                acc.addAll(pack.persons)
                aliases.clear()
                continue
            }
            for (incoming in pack.persons) {
                val incomingTags = incoming.sameAs.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
                val matchIdx = acc.indexOfFirst { existing ->
                    existing.key == incoming.key ||
                        (incomingTags.isNotEmpty() && existing.sameAs.any { it.trim().lowercase() in incomingTags })
                }
                if (matchIdx < 0) {
                    acc += incoming
                } else {
                    val existing = acc[matchIdx]
                    val mergedAliases = (existing.aliases + incoming.aliases).distinct()
                    val mergedSameAs = (existing.sameAs + incoming.sameAs).distinct()
                    val canonical = when (pack.manifest.merge) {
                        app.yuji.atlas.core.pack.MergeMode.OVERLAY -> existing.copy(
                            aliases = mergedAliases,
                            sameAs = mergedSameAs,
                        )
                        app.yuji.atlas.core.pack.MergeMode.OVERRIDE -> incoming.copy(
                            aliases = mergedAliases,
                            sameAs = mergedSameAs,
                        )
                        app.yuji.atlas.core.pack.MergeMode.REPLACE -> incoming
                    }
                    acc[matchIdx] = canonical
                    if (incoming.key != canonical.key) aliases[incoming.key.lowercase()] = canonical
                    if (existing.key != canonical.key) aliases[existing.key.lowercase()] = canonical
                }
            }
        }
        return acc to aliases
    }

    private fun allPersons(): List<PersonProfile> = mergeAllPersons().first

    /** 人物列表不混入事件故事：它们没有生卒/行迹，混排会让「人物档案」出现「安史之乱」。 */
    fun persons(): List<PersonProfile> = allPersons().filter { !it.isStory }

    /** 事件行迹（点事溯局）：5 条双阵营沙盘，数据与人物共用 PERSON_PROFILES。 */
    fun stories(): List<PersonProfile> = allPersons().filter { it.isStory && it.stops.isNotEmpty() }
    fun story(key: String): PersonProfile? =
        allPersons().firstOrNull { it.isStory && it.key == key && it.stops.isNotEmpty() }

    fun findPerson(query: String): PersonProfile? {
        val q = query.trim().lowercase()
        return personIndex[q] ?: personKeyAliases[q] ?: persons().firstOrNull { p ->
            p.zh == query.trim() || p.aliases.any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    fun journeys(): List<Journey> = requireLore().journeys
    fun journeyForPerson(personKey: String): Journey? = requireLore().journeys.firstOrNull { it.key == personKey }
    fun cities(): List<CityLore> = requireLore().cities
    /** 已装载的扩展包事件（启动时一次读入；空表示没装包）。 */
    private var packEvents: List<PackEvents> = emptyList()

    /** 已装载的扩展包人物（PERSONS 维度；空表示没装包）。 */
    private var packPersons: List<PackPersons> = emptyList()

    /** 已装载的扩展包政区几何（GEOMETRY 维度；空表示没装包）。 */
    private var packGeometries: List<Pair<PackManifest, List<PackGeometrySlice>>> = emptyList()

    /** 装/换扩展包：由 AppState 在数据就绪后调用；传空列表即卸载。 */
    fun installPackEvents(entries: List<PackEvents>) {
        packEvents = entries
    }

    /**
     * 装/换扩展包政区几何，按优先级降序存放。
     * 仅按受影响的年份区间精准淘汰快照缓存，避免冷启 loadPacks() 误清首屏缓存触发二次解压与重绘。
     */
    fun installPackGeometries(entries: List<Pair<PackManifest, List<PackGeometrySlice>>>) {
        val prev = packGeometries
        val next = entries.sortedByDescending { it.first.priority }
        if (prev == next) return
        packGeometries = next
        val affectedManifests = (prev + next).map { it.first }
        if (affectedManifests.isEmpty()) return
        for (meta in index) {
            val sFrom = meta.fromYear ?: meta.toYear ?: continue
            val sTo = meta.toYear ?: sFrom
            val overlaps = affectedManifests.any { m ->
                val pFrom = m.scope.from ?: Int.MIN_VALUE
                val pTo = m.scope.to ?: Int.MAX_VALUE
                sFrom <= pTo && pFrom <= sTo
            }
            if (overlaps) snapshotCache.remove(meta.name)
        }
    }

    fun clearSnapshotCache() {
        snapshotCache.clear()
    }

    private fun dynastyKeyForSnapshot(meta: Snapshot): String {
        val byName = DynastyKeys.of(meta.name)
        if (byName.isNotEmpty()) return byName
        val from = meta.fromYear ?: meta.toYear ?: return ""
        val to = meta.toYear ?: from
        return lore?.events?.firstOrNull { it.year in from..to }?.dynastyKey ?: ""
    }

    private fun applyGeometryPack(meta: Snapshot, baseFeatures: List<GeoFeature>): List<GeoFeature> {
        if (packGeometries.isEmpty()) return baseFeatures
        val dynastyKey = dynastyKeyForSnapshot(meta)
        val snapFrom = meta.fromYear ?: meta.toYear ?: return baseFeatures
        val snapTo = meta.toYear ?: snapFrom
        val queryYear = packGeometries.firstNotNullOfOrNull { (manifest, _) ->
            val dynOk = manifest.scope.dynasties.isEmpty() ||
                manifest.scope.dynasties.any { DynastyKeys.matches(it, dynastyKey) }
            if (!dynOk) return@firstNotNullOfOrNull null
            val pFrom = manifest.scope.from ?: snapFrom
            val pTo = manifest.scope.to ?: snapTo
            val lo = maxOf(snapFrom, pFrom)
            val hi = minOf(snapTo, pTo)
            if (lo <= hi) (lo + hi) / 2 else null
        } ?: ((snapFrom + snapTo) / 2)

        val decision = PackResolver.select(
            packGeometries.map { it.first },
            dynastyKey,
            queryYear,
            Dimension.GEOMETRY,
        )
        val apply = decision as? PackResolver.Decision.Apply ?: return baseFeatures
        if (apply.mode != MergeMode.REPLACE) return baseFeatures
        val winner = apply.winners.firstOrNull() ?: return baseFeatures
        val slices = packGeometries.firstOrNull { it.first.id == winner.id }?.second ?: return baseFeatures
        val matchingSlice = slices.firstOrNull { queryYear in it.yearFrom..it.yearTo } ?: return baseFeatures
        val regionFeatures = matchingSlice.features.filter { it.properties.layer == RegionLayer.LAYER }
        if (regionFeatures.isEmpty()) return baseFeatures
        val nonRegion = baseFeatures.filter { it.properties.layer != RegionLayer.LAYER }
        return nonRegion + regionFeatures
    }

    /**
     * 装/换扩展包人物：立刻重建 personIndex（key / 中文名 / 别名 / sameAs / 跨包去重别名），
     * 传空列表即整体回退到 base 人物表（不残留半装状态）。
     */
    fun installPackPersons(entries: List<PackPersons>) {
        packPersons = entries
        if (lore != null) {
            val (merged, aliases) = mergeAllPersons()
            personKeyAliases.clear()
            personKeyAliases.putAll(aliases)
            rebuildPersonIndex(merged)
        }
    }

    /**
     * 这一年的基础事件 + 按 scope（年份区间 + dynastyKey）生效的包事件。
     * 没有装包时与旧行为逐字节相同——这是「装了包才有变化」的最低保证。
     */
    fun eventsForYear(year: Int): List<LandmarkEvent> {
        val base = yearIndex[year] ?: emptyList()
        if (packEvents.isEmpty()) return base
        val dynastyKey = snapshotForYear(year)?.let { DynastyKeys.of(it.name) } ?: ""
        return PackOverlay.apply(base, year, dynastyKey, packEvents)
    }

    /**
     * 批次 H12：闭区间内的事件，按年份升序。
     *
     * 与 [eventsForYear] 是两个不同的语义，不要互相替代：`eventsForYear` 回答「恰好这一年」，
     * 地图标记依赖这个语义（见 `MapMarkers.buildMarkers`）；这里回答「这一段里都有什么」。
     */
    fun eventsInSpan(from: Int, to: Int): List<LandmarkEvent> {
        if (to < from) return emptyList()
        val out = ArrayList<LandmarkEvent>()
        for (y in from..to) out.addAll(eventsForYear(y))
        return out.sortedBy { it.year }
    }

    /** 有事件的年份，升序去重（实测 571 个）。 */
    fun yearsWithEvents(): List<Int> = (yearIndex.keys + packEvents.flatMap { p -> p.events.map { it.year } }).toSet().sorted()

    /**
     * 严格早于 [year] 的最近一条事件（同一年有多条时取第一条）。
     *
     * 「最近」按年份算，不按条数：它是「往哪边拖」的路标，不是「该读什么」的推荐。
     */
    fun nearestEventBefore(year: Int): LandmarkEvent? {
        val y = yearsWithEvents().filter { it < year }.maxOrNull() ?: return null
        return eventsForYear(y).firstOrNull()
    }

    /** 严格晚于 [year] 的最近一条事件。 */
    fun nearestEventAfter(year: Int): LandmarkEvent? {
        val y = yearIndex.keys.filter { it > year }.minOrNull() ?: return null
        return yearIndex[y]?.firstOrNull()
    }

    /** 地名归一：任何形态的输入 → 城池现代名；认不出 null。 */
    fun resolveCityName(query: String): String? = placeNames?.toCity(query)

    /** 搜「长安」时给出「西安」，用于界面写「长安（今西安）」。自己就是城时 null。 */
    fun modernAliasOf(query: String): String? = placeNames?.modernOf(query)

    /** 按朝代取政权档案：`from..to` 与该朝事件年份区间相交的政权（不靠 key 匹配，两边 key 零交集）。 */
    fun politiesFor(dynastyKey: String): List<PolityProfile> {
        val events = requireLore().events.filter { it.dynastyKey == dynastyKey }
        if (events.isEmpty()) return emptyList()
        val lo = events.minOf { it.year }
        val hi = events.maxOf { it.year }
        return requireLore().polities
            .filter { it.from <= hi && it.to >= lo }
            .sortedBy { it.from }
    }

    /** 事件故事（6 条沙盘）之外的 757 条大事，按 18 朝 key 分组；未知 key 放在末尾。 */
    fun eventsByDynasty(): Map<String, List<LandmarkEvent>> {
        val out = LinkedHashMap<String, MutableList<LandmarkEvent>>()
        for (e in requireLore().events) {
            out.getOrPut(e.dynastyKey) { mutableListOf() }.add(e)
        }
        return out.mapValues { (_, v) -> v.sortedBy { it.year } }
    }

    /**
     * 一次搜索的全部结果（批次 H12）。
     *
     * 手机与平板共用这一个入口、只换渲染：平板右栏只认 `Selection`，
     * 列表类 Sheet 在平板上没有位子，所以搜索必须是「数据同一份、容器各一套」。
     * 空查询返回空结果——否则每次点开搜索框都要渲染 757 行。
     */
    fun searchAll(query: String, limitPerGroup: Int = 6): SearchResults {
        val q = query.trim()
        if (q.isBlank()) return SearchResults(query = query)
        // 未装载时给空结果而不是抛：搜索框可以在数据还没到位时被点开，
        // 抛异常会把「正在装载」变成一次崩溃。
        val l = lore ?: return SearchResults(query = query)
        val lower = q.lowercase()

        // 城池：归一化命中 + 裸名包含（后者兜住「西」这种半截输入，排在归一化之后）
        val cityHits = ArrayList<CityHit>()
        resolveCityName(q)?.let { m ->
            if (l.cities.any { it.modern == m }) cityHits.add(CityHit(m, modernAliasOf(q)))
        }
        // 半截输入（「西」「洛」）的兜底：只走前缀，不做任意子串。
        // 任意子串会把「广州」命到「雷州（广东湛江雷州）」的城——宁可少给几条。
        for (c in l.cities) {
            if (cityHits.size >= limitPerGroup) break
            if (cityHits.any { it.modern == c.modern }) continue
            if (c.modern.startsWith(q) || (c.tagZh.isNotBlank() && c.tagZh.contains(q))) {
                cityHits.add(CityHit(c.modern, null))
            }
        }

        val places = l.gazetteer.filter { g ->
            g.name.contains(q) || g.modern.contains(q) ||
                g.aliases.any { it.contains(q, ignoreCase = true) }
        }.take(limitPerGroup)

        val persons = allPersons().filter { p ->
            !p.isStory && (
                p.zh.contains(q, ignoreCase = true) ||
                    p.en.contains(q, ignoreCase = true) ||
                    p.aliases.any { it.contains(q, ignoreCase = true) }
                )
        }.take(limitPerGroup)

        // 大事：正文、地点、年份都能搜；年份支持「755」「公元755」
        val yearQ = lower.removePrefix("公元").toIntOrNull()
        val events = l.events.filter { e ->
            e.zh.contains(q) || e.site.contains(q) || (yearQ != null && e.year == yearQ)
        }.sortedBy { it.year }.take(limitPerGroup)

        return SearchResults(
            query = query,
            cities = cityHits,
            places = places,
            persons = persons,
            events = events,
        )
    }

    /** 全库事件（base + 已装扩展包，按 id 去重；未装载时返回空列表）。 */
    fun allEvents(): List<LandmarkEvent> {
        val base = lore?.events ?: return emptyList()
        if (packEvents.isEmpty()) return base
        val extra = packEvents.flatMap { it.events }
        return if (extra.isEmpty()) base else (base + extra).distinctBy { it.id }
    }

    /** 按事件 ID 查找真实事件（覆盖 base 与扩展包）。 */
    fun findEventById(id: String): LandmarkEvent? = allEvents().firstOrNull { it.id == id }

    /** 双人并看：按人物标签取事件——无正式行迹的人物（杜甫/高适等）靠它合成轨道。 */
    fun eventsForPerson(personKey: String): List<LandmarkEvent> =
        allEvents().filter { personKey in it.persons }

    /** 双人并看：同时标注两人的事件；同年多事件（744 洛阳/睢阳）不能被去重成一条。 */
    fun sharedEvents(a: String, b: String): List<LandmarkEvent> =
        allEvents().filter { a in it.persons && b in it.persons }

    /** 双人并看：有事件标签的人物候选（含只有史料、无行迹的人）。 */
    fun personsWithEvents(): Set<String> = requireLore().events.flatMap { it.persons }.toSet()

    fun eventsForCity(modern: String): List<LandmarkEvent> {
        val q = modern.trim().lowercase()
        val direct = cityIndex[q] ?: emptyList()
        if (direct.isNotEmpty()) return direct
        val gazetteer = requireLore().gazetteer
        val city = gazetteer.firstOrNull { g -> g.modern == modern.trim() || g.name == modern.trim() }
        val keywords = (listOfNotNull(city?.name) + (city?.aliases ?: emptyList()) + listOf(modern)).map { it.lowercase() }
        val byAlias = requireLore().events.filter { e -> keywords.any { kw -> e.site.lowercase().contains(kw) } }
        if (byAlias.isNotEmpty()) return byAlias
        val center = city?.coord ?: cities().firstOrNull { it.modern == modern.trim() }?.coord
        if (center != null && center.size >= 2) {
            return requireLore().events.filter { e ->
                e.coord.size >= 2 && app.yuji.atlas.engine.GeoMath.haversineKm(center, e.coord) <= 50.0
            }
        }
        return emptyList()
    }

    fun passes(): List<StrategicPass> = requireLore().passes
    fun guqin(): List<GuqinTrack> = requireLore().guqin

    /**
     * UX H2 / 批次 H12：从 gazetteer（古地名）查地点。
     *
     * 原来只做精确等值匹配，而 gazetteer 的 `modern` 带省名（`河南洛阳`）、
     * 城池表是裸名（`洛阳`），两条路都对不上——87 座城池只有 7 座搜得到。
     * 现在先把查询归一成城池名，再回过头找 gazetteer 条目；
     * 归一失败才退回原来的三路精确匹配（保住「香积寺」这类非城池地名的既有行为）。
     */
    fun findPlace(query: String): app.yuji.atlas.model.PlaceGazetteer? {
        val q = query.trim()
        if (q.isBlank()) return null
        val gaz = requireLore().gazetteer
        val city = resolveCityName(q)
        if (city != null) {
            // 先找「modern 归一后就是这座城」的条目，它就是这座城的古地名代表
            gaz.firstOrNull { g ->
                PlaceNames.stripAdmin(g.modern) == city || g.name == city
            }?.let { return it }
            // 再找「name/alias 归一后是这座城」的（长安 → 西安 这类）
            gaz.firstOrNull { g ->
                resolveCityName(g.name) == city || g.aliases.any { resolveCityName(it) == city }
            }?.let { return it }
        }
        return gaz.firstOrNull { g ->
            g.name == q || g.modern == q ||
                g.aliases.any { it.equals(q, ignoreCase = true) }
        }
    }
    /**
     * 归属元数据：随 lore 进包（atlas.json.gz 是门禁基线不进 App）。
     * 从已加载的 lore 直接取，零新增 IO；旧产物没这两个字段时会得到空串，设置页另有兜底。
     */
    fun bundleForMeta(): AtlasBundle {
        val l = requireLore()
        return AtlasBundle(
            license = l.licenseNote.ifBlank { "GPL-3.0" },
            vendorCommit = l.vendorCommit,
            snapshots = index,
            lore = l,
        )
    }

    fun eraForYear(year: Int): EraInfo? {
        val spans = requireLore().eraSpans
        val match = spans.lastOrNull { arr ->
            (arr.getOrNull(0) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                ?.let { it <= year } == true
        } ?: return null
        fun textAt(i: Int): String = (match.getOrNull(i) as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
        return EraInfo(year = textAt(0).toIntOrNull() ?: year, era = textAt(1), emperorZh = textAt(3))
    }

    fun yearRange(): IntRange {
        val first = index.mapNotNull { it.fromYear }.minOrNull() ?: return 0..0
        val last = index.mapNotNull { it.toYear }.maxOrNull() ?: first
        return first..last
    }

    private fun requireLore(): Lore = lore ?: error("AtlasRepository.load() 尚未调用")

    /** 批次 H18：某条大事的史源；上游没给的返回空表（不编造出处）。 */
    fun sourcesFor(eventId: String): List<MilestoneSource> = eventSources[eventId] ?: emptyList()

    /** 有出处的事件条数，供设置页/报告核对覆盖率。 */
    fun sourcedEventCount(): Int = eventSources.size

    /** 批次 H19：全部朝代简介（18 条，很小），UI 按当前年挑用哪一条。 */
    fun briefs(): List<app.yuji.atlas.model.DynastyBriefInfo> = dynastyBriefs

    /**
     * 批次 H19：某年的朝代简介。上游按「西汉 / 东汉」分段，这里按年份挑包含的那一条；
     * 多条都包含时取最窄的（分段越细越贴合当下）。
     */
    fun dynastyBriefFor(year: Int): app.yuji.atlas.model.DynastyBriefInfo? =
        dynastyBriefs.filter { year in it.fromYear..it.toYear }
            .minByOrNull { it.toYear - it.fromYear }
    /** 简繁对照表原文（27KB）。界面装载时交给 HanConverter，仓储本身不解析它。 */
    fun hantTableJson(): String = hantTable

    fun englishStringsJson(): String = englishTable

    /** 重建人物索引（key / 中文名 / 别名 / sameAs / 跨包去重别名，全部小写归一）。base 装载与包装卸共用。 */
    private fun rebuildPersonIndex(persons: List<PersonProfile>) {
        personIndex.clear()
        for (p in persons) {
            personIndex[p.key.lowercase()] = p
            personIndex[p.zh.lowercase()] = p
            p.aliases.forEach { personIndex[it.lowercase()] = p }
            p.sameAs.forEach { tag -> tag.trim().lowercase().takeIf { it.isNotEmpty() }?.let { personIndex[it] = p } }
        }
        for ((aliasKey, target) in personKeyAliases) {
            if (aliasKey !in personIndex) personIndex[aliasKey] = target
        }
    }

    private fun buildIndex(l: Lore) {
        rebuildPersonIndex(l.persons)
        cityIndex.clear()
        yearIndex.clear()
        for (e in l.events) {
            cityIndex.getOrPut(e.site.lowercase()) { mutableListOf() }.add(e)
            yearIndex.getOrPut(e.year) { mutableListOf() }.add(e)
        }
        // placeNames 要读 l.cities，所以必须排在上面两份索引之后（见设计 §8 不变量 3）。
        placeNames = PlaceNames.build(l, l.cities.map { it.modern })
    }
}

private data class StartupPayload(
    val lore: Lore,
    val index: List<Snapshot>,
    val sources: Map<String, List<MilestoneSource>>,
    val briefs: List<app.yuji.atlas.model.DynastyBriefInfo>,
    val hant: String,
    val english: String,
)

data class EraInfo(val year: Int, val era: String, val emperorZh: String)
