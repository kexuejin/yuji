package app.yuji.atlas.data

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.core.EmptyAssetSource
import app.yuji.atlas.core.LambdaAssetSource
import app.yuji.atlas.core.gzipDecompress
import app.yuji.atlas.core.pack.ContentMerge
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackCities
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackGeometrySlice
import app.yuji.atlas.core.pack.PackIdioms
import app.yuji.atlas.core.pack.PackJourneys
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackOverlay
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackPolities
import app.yuji.atlas.core.pack.PackResolver
import app.yuji.atlas.core.pack.PackSchema
import app.yuji.atlas.core.pack.PackSources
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
import kotlin.concurrent.Volatile

/**
 * 疆域数据仓库：分片懒加载（修复 Android 真机 OOM）。
 *
 * 旧实现把 56MB atlas.json.gz 一次性 decodeFromString 成完整对象树，
 * 峰值 >256MB 堆，Pixel 6 真机 OOM 进不去 App。
 * 新实现启动时只加载 lore(0.3MB)+index(17KB)，地图按年份懒加载单个快照(约 260KB)。
 * 查询、全库搜索与溯源实现位于同包 [AtlasRepositoryQueries.kt]。
 */
class AtlasRepository(
    private val json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
    assets: AssetSource? = null,
    /** 旧构造方式（测试用）：把函数式读取包装成 AssetSource；未传时回退至 [EmptyAssetSource]。 */
    readBytes: (suspend (String) -> ByteArray)? = null,
) {
    /** 供扩展包（[app.yuji.atlas.core.pack.PackStore]/PackContent）复用同一条资产链。 */
    val assets: AssetSource = assets ?: readBytes?.let(::LambdaAssetSource) ?: EmptyAssetSource

    /** 当前数据来源，供设置页展示与排障（"bundled" / "dir:..."）。 */
    val dataSourceId: String get() = assets.id

    /** 离线立体叙事索引实例（随仓库生命周期与扩展包原子提交，避免全局单例串状态）。 */
    val narrative: NarrativeStore = NarrativeStore()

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

    @Volatile private var lore: Lore? = null
    @Volatile private var index: List<Snapshot> = emptyList()          // 仅元数据，features 为空
    /** 有界 LRU（access-order）：拖年份只保留最近 N 片几何。跨平台实现见 [LruCache]。 */
    private val snapshotCache = LruCache<String, List<GeoFeature>>(MAX_CACHED_SNAPSHOTS)

    private var cityIndex: Map<String, List<LandmarkEvent>> = emptyMap()
    /** 批次 H12：按年分桶。757 条事件摊在 2351 年上，每次 seek 都线性扫一遍是不必要的。 */
    private var yearIndex: Map<Int, List<LandmarkEvent>> = emptyMap()
    /** 批次 H18：事件 → 史源（199/757 条有）。 */
    @Volatile private var eventSources: Map<String, List<MilestoneSource>> = emptyMap()

    /** 批次 H19：朝代简介（都城 + 大势）。缺文件时为空列表，主屏少一行而已。 */
    @Volatile private var dynastyBriefs: List<DynastyBriefInfo> = emptyList()
    @Volatile private var hantTable: String = ""
    @Volatile private var englishTable: String = ""

    /**
     * 扩展包覆盖态与派生索引的不可变快照。
     * 所有写操作在 [overlayLock] 内构造新快照后原子替换 [@Volatile overlayState]，
     * 读操作仅抓取一次局部引用即可获得线程安全且无撕裂的视图。
     */
    private val overlayLock = PlatformLock()
    @Volatile private var overlayState = PackOverlayState()

    /** 两样都就绪才算装载完成——防止 lore 先赋值、index 失败导致的半装载锁死。 */
    val isLoaded: Boolean get() = lore != null && index.isNotEmpty()

    // 供同包 AtlasRepositoryQueries.kt 读取的内部视图
    internal val loadedLore: Lore? get() = lore
    internal val loadedCityIndex: Map<String, List<LandmarkEvent>> get() = cityIndex
    internal val loadedEventSources: Map<String, List<MilestoneSource>> get() = eventSources
    internal val loadedPackEvents: List<PackEvents> get() = overlayState.packEvents
    internal val loadedPackPersons: List<PackPersons> get() = overlayState.packPersons
    internal val loadedPackSources: List<PackSources> get() = overlayState.packSources
    internal fun requireLoreInternal(): Lore = requireLore()
    internal fun allPersonsInternal(): List<PersonProfile> = allPersons()
    internal fun allCitiesInternal(): List<CityLore> = allCities()
    internal fun allPolitiesInternal(): List<PolityProfile> = allPolities()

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
                        json.decodeFromString<DynastyBriefs>(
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

            overlayLock.withLock {
                val (cIdx, yIdx) = buildBaseEventBuckets(payload.lore)
                cityIndex = cIdx
                yearIndex = yIdx
                lore = payload.lore
                index = payload.index
                eventSources = payload.sources
                dynastyBriefs = payload.briefs
                hantTable = payload.hant
                englishTable = payload.english
                overlayState = rebuildOverlayState(payload.lore, overlayState)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            resetLoadedState()
            Result.failure(e)
        }
    }

    /** 清空全部装载态——失败回滚与测试重置共用。 */
    private fun resetLoadedState() {
        overlayLock.withLock {
            hantTable = ""
            englishTable = ""
            lore = null
            index = emptyList()
            snapshotCache.clear()
            layerCache.clear()
            cityIndex = emptyMap()
            yearIndex = emptyMap()
            eventSources = emptyMap()
            dynastyBriefs = emptyList()
            overlayState = PackOverlayState()
            narrative.clearPackOverlays()
        }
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

    /** 批次 E2：「此地历代归属」专用——读一片快照的几何，但不写进地图快照缓存。 */
    suspend fun snapshotFeaturesUncached(name: String): Result<List<GeoFeature>> =
        withContext(Dispatchers.Default) {
            runCatching {
                val bytes = gzipDecompress(
                    readAsset("files/atlas/snapshots/$name.json.gz"), maxOutputSize = 8 * 1024 * 1024,
                )
                val baseFeatures = json.decodeFromString<List<GeoFeature>>(bytes.decodeToString())
                val meta = index.firstOrNull { it.name == name }
                val resolved = if (meta != null) applyGeometryPack(meta, baseFeatures) else baseFeatures
                resolved.also { list ->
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
        overlayLock.withLock {
            val (cIdx, yIdx) = buildBaseEventBuckets(parsed.lore)
            cityIndex = cIdx
            yearIndex = yIdx
            lore = parsed.lore
            index = parsed.snapshots
            parsed.snapshots.forEach { snapshotCache[it.name] = it.features }
            overlayState = rebuildOverlayState(parsed.lore, overlayState)
        }
        Unit
    }.onFailure {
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

    /** 批次 H2：正好覆盖这一年的那一片；没有就返回 null。 */
    fun snapshotCovering(year: Int): Snapshot? =
        index.firstOrNull { (it.fromYear ?: Int.MIN_VALUE) <= year && year <= (it.toYear ?: Int.MAX_VALUE) }

    private fun mergeAllPersons(
        base: List<PersonProfile>,
        packPersons: List<PackPersons>,
    ): Pair<List<PersonProfile>, Map<String, PersonProfile>> {
        if (packPersons.isEmpty()) return base to emptyMap()
        val acc = base.toMutableList()
        val aliases = mutableMapOf<String, PersonProfile>()

        for (pack in packPersons.sortedBy { it.manifest.priority }) {
            if (pack.persons.isEmpty()) continue
            if (pack.manifest.merge == MergeMode.REPLACE) {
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
                        MergeMode.OVERLAY -> existing.copy(
                            aliases = mergedAliases,
                            sameAs = mergedSameAs,
                        )
                        MergeMode.OVERRIDE -> incoming.copy(
                            aliases = mergedAliases,
                            sameAs = mergedSameAs,
                        )
                        MergeMode.REPLACE -> incoming
                    }
                    acc[matchIdx] = canonical
                    if (incoming.key != canonical.key) aliases[incoming.key.lowercase()] = canonical
                    if (existing.key != canonical.key) aliases[existing.key.lowercase()] = canonical
                }
            }
        }
        return acc to aliases
    }

    private fun allPersons(): List<PersonProfile> =
        overlayState.mergedPersons ?: requireLore().persons

    fun persons(): List<PersonProfile> = allPersons().filter { !it.isStory }
    fun stories(): List<PersonProfile> = allPersons().filter { it.isStory && it.stops.isNotEmpty() }
    fun story(key: String): PersonProfile? =
        allPersons().firstOrNull { it.isStory && it.key == key && it.stops.isNotEmpty() }

    fun findPerson(query: String): PersonProfile? {
        val st = overlayState
        val q = query.trim().lowercase()
        return st.personIndex[q] ?: st.personKeyAliases[q] ?: persons().firstOrNull { p ->
            p.zh == query.trim() || p.aliases.any { it.contains(query.trim(), ignoreCase = true) }
        }
    }

    fun journeys(): List<Journey> = allJourneys()
    fun journeyForPerson(personKey: String): Journey? = allJourneys().firstOrNull { it.key == personKey }

    /** 全部成语/典故（base 无此维度，全部来自扩展包）。 */
    fun idioms(): List<IdiomProfile> = overlayState.mergedIdioms.orEmpty()

    fun idiomById(id: String): IdiomProfile? = overlayState.idiomIndex[id]

    /** 挂在某条事件上的成语（出处）。 */
    fun idiomsForEvent(eventId: String): List<IdiomProfile> = overlayState.idiomsByEvent[eventId].orEmpty()

    /** 由某人引出的成语（主角，含别名归一后的 key）。 */
    fun idiomsForPerson(personKey: String): List<IdiomProfile> = overlayState.idiomsByPerson[personKey].orEmpty()

    /** 发生在某城的典故。 */
    fun idiomsForPlace(modern: String): List<IdiomProfile> {
        val idx = overlayState.idiomsByPlace
        if (idx.isEmpty()) return emptyList()
        return placeMatchKeys(modern).asSequence()
            .mapNotNull { idx[it] }.flatten().distinctBy { it.id }.toList()
    }
    fun cities(): List<CityLore> = allCities()
    fun polities(): List<PolityProfile> = allPolities()

    /** 轻量溯源：返回提供或覆写指定事件的扩展包清单（base 原生事件返回 null）。 */
    fun packForEvent(eventId: String): PackManifest? = packForEventImpl(eventId)

    /** 轻量溯源：返回提供或覆写指定人物的扩展包清单（base 原生人物返回 null）。 */
    fun packForPerson(personKey: String): PackManifest? = packForPersonImpl(personKey)

    /** 轻量溯源：返回为指定事件补充或覆写史源的扩展包清单（仅 base 史源返回 null）。 */
    fun packForSource(eventId: String): PackManifest? = packForSourceImpl(eventId)

    /** 某年份对应的朝代 key（供几何包与地图联动判断）。 */
    fun dynastyKeyForYear(year: Int): String =
        snapshotForYear(year)?.let { dynastyKeyForSnapshot(it) } ?: ""

    fun installPackEvents(entries: List<PackEvents>) {
        overlayLock.withLock {
            val sorted = entries.sortedBy { it.manifest.priority }
            val next = overlayState.copy(packEvents = sorted)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    fun installPackGeometries(entries: List<Pair<PackManifest, List<PackGeometrySlice>>>) {
        overlayLock.withLock {
            val prev = overlayState.packGeometries
            val next = entries.sortedByDescending { it.first.priority }
            if (prev == next) return
            overlayState = overlayState.copy(packGeometries = next)
            invalidateGeometrySnapshots(prev, next)
        }
    }

    private fun invalidateGeometrySnapshots(
        prev: List<Pair<PackManifest, List<PackGeometrySlice>>>,
        next: List<Pair<PackManifest, List<PackGeometrySlice>>>,
    ) {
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
        val packGeometries = overlayState.packGeometries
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
        val regionFeatures = matchingSlice.features.filter { it.properties.layer == REGION_LAYER }
        if (regionFeatures.isEmpty()) return baseFeatures
        val nonRegion = baseFeatures.filter { it.properties.layer != REGION_LAYER }
        return nonRegion + regionFeatures
    }

    fun installPackPersons(entries: List<PackPersons>) {
        overlayLock.withLock {
            val next = overlayState.copy(packPersons = entries)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    fun installPackCities(entries: List<PackCities>) {
        overlayLock.withLock {
            val next = overlayState.copy(packCities = entries)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    fun installPackPolities(entries: List<PackPolities>) {
        overlayLock.withLock {
            val next = overlayState.copy(packPolities = entries)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    fun installPackJourneys(entries: List<PackJourneys>) {
        overlayLock.withLock {
            val next = overlayState.copy(packJourneys = entries)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    fun installPackSources(entries: List<PackSources>) {
        overlayLock.withLock {
            overlayState = overlayState.copy(packSources = entries)
        }
    }

    fun installPackIdioms(entries: List<PackIdioms>) {
        overlayLock.withLock {
            val next = overlayState.copy(packIdioms = entries)
            overlayState = rebuildOverlayState(lore, next)
        }
    }

    /** 原子提交全部维度的扩展包数据（含立体叙事层），并发读者绝不会看到撕裂的中间态。 */
    fun installPackBundle(payload: PackInstallPayload) {
        overlayLock.withLock {
            val prevGeos = overlayState.packGeometries
            val nextGeos = payload.geometries.sortedByDescending { it.first.priority }
            val draft = PackOverlayState(
                packEvents = payload.events.sortedBy { it.manifest.priority },
                packPersons = payload.persons,
                packGeometries = nextGeos,
                packCities = payload.cities,
                packPolities = payload.polities,
                packJourneys = payload.journeys,
                packSources = payload.sources,
                packIdioms = payload.idioms,
            )
            overlayState = rebuildOverlayState(lore, draft)
            if (prevGeos != nextGeos) {
                invalidateGeometrySnapshots(prevGeos, nextGeos)
            }
            narrative.installPackOverlays(payload.overlays)
        }
    }

    private fun allCities(): List<CityLore> =
        overlayState.mergedCities ?: requireLore().cities

    private fun allJourneys(): List<Journey> =
        overlayState.mergedJourneys ?: requireLore().journeys

    private fun allPolities(): List<PolityProfile> =
        overlayState.mergedPolities ?: requireLore().polities

    fun eventsForYear(year: Int): List<LandmarkEvent> {
        val base = yearIndex[year] ?: emptyList()
        val packEvents = overlayState.packEvents
        if (packEvents.isEmpty()) return base
        val dynastyKey = snapshotForYear(year)?.let { dynastyKeyForSnapshot(it) } ?: ""
        return PackOverlay.apply(base, year, dynastyKey, packEvents)
    }

    fun eventsInSpan(from: Int, to: Int): List<LandmarkEvent> {
        if (to < from) return emptyList()
        val out = ArrayList<LandmarkEvent>()
        for (y in yearsWithEvents()) {
            if (y < from) continue
            if (y > to) break
            out.addAll(eventsForYear(y))
        }
        return out.sortedBy { it.year }
    }

    fun yearsWithEvents(): List<Int> =
        overlayState.yearsWithEvents ?: yearIndex.keys.sorted()

    fun nearestEventBefore(year: Int): LandmarkEvent? {
        val y = yearsWithEvents().filter { it < year }.maxOrNull() ?: return null
        return eventsForYear(y).firstOrNull()
    }

    fun nearestEventAfter(year: Int): LandmarkEvent? {
        val y = yearsWithEvents().filter { it > year }.minOrNull() ?: return null
        return eventsForYear(y).firstOrNull()
    }

    fun resolveCityName(query: String): String? = overlayState.placeNames?.toCity(query)
    fun modernAliasOf(query: String): String? = overlayState.placeNames?.modernOf(query)
    fun politiesFor(dynastyKey: String): List<PolityProfile> = politiesForImpl(dynastyKey)
    fun eventsByDynasty(): Map<String, List<LandmarkEvent>> = eventsByDynastyImpl()
    fun searchAll(query: String, limitPerGroup: Int = 6): SearchResults = searchAllImpl(query, limitPerGroup)

    fun allEvents(): List<LandmarkEvent> {
        val base = lore?.events ?: return emptyList()
        return overlayState.mergedEvents ?: base
    }

    fun findEventById(id: String): LandmarkEvent? = allEvents().firstOrNull { it.id == id }
    fun eventsForPerson(personKey: String): List<LandmarkEvent> = allEvents().filter { personKey in it.persons }
    fun sharedEvents(a: String, b: String): List<LandmarkEvent> = allEvents().filter { a in it.persons && b in it.persons }
    fun personsWithEvents(): Set<String> = allEvents().flatMap { it.persons }.toSet()
    fun eventsForCity(modern: String): List<LandmarkEvent> = eventsForCityImpl(modern)
    fun passes(): List<StrategicPass> = requireLore().passes
    fun guqin(): List<GuqinTrack> = requireLore().guqin
    fun findPlace(query: String): PlaceGazetteer? = findPlaceImpl(query)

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

    fun sourcesFor(eventId: String): List<MilestoneSource> = sourcesForImpl(eventId)
    fun sourcedEventCount(): Int = sourcedEventCountImpl()
    fun briefs(): List<DynastyBriefInfo> = dynastyBriefs

    fun dynastyBriefFor(year: Int): DynastyBriefInfo? =
        dynastyBriefs.filter { year in it.fromYear..it.toYear }
            .minByOrNull { it.toYear - it.fromYear }

    fun hantTableJson(): String = hantTable
    fun englishStringsJson(): String = englishTable

    private fun buildBaseEventBuckets(l: Lore): Pair<Map<String, List<LandmarkEvent>>, Map<Int, List<LandmarkEvent>>> {
        val cIdx = mutableMapOf<String, MutableList<LandmarkEvent>>()
        val yIdx = mutableMapOf<Int, MutableList<LandmarkEvent>>()
        for (e in l.events) {
            cIdx.getOrPut(e.site.lowercase()) { mutableListOf() }.add(e)
            yIdx.getOrPut(e.year) { mutableListOf() }.add(e)
        }
        return cIdx to yIdx
    }

    private fun rebuildOverlayState(l: Lore?, st: PackOverlayState): PackOverlayState {
        if (l == null) return st
        val (mergedPersons, personAliases) = mergeAllPersons(l.persons, st.packPersons)
        val pIndex = buildMap {
            for (p in mergedPersons) {
                put(p.key.lowercase(), p)
                put(p.zh.lowercase(), p)
                p.aliases.forEach { put(it.lowercase(), p) }
                p.sameAs.forEach { tag -> tag.trim().lowercase().takeIf { it.isNotEmpty() }?.let { put(it, p) } }
            }
            for ((aliasKey, target) in personAliases) {
                if (!containsKey(aliasKey)) put(aliasKey, target)
            }
        }
        var mergedCities = l.cities
        for (pack in st.packCities.sortedBy { it.manifest.priority }) {
            mergedCities = ContentMerge.mergeById(mergedCities, pack.cities, pack.manifest.merge) { it.modern }
        }
        var mergedJourneys = l.journeys
        for (pack in st.packJourneys.sortedBy { it.manifest.priority }) {
            mergedJourneys = ContentMerge.mergeById(mergedJourneys, pack.journeys, pack.manifest.merge) { it.key }
        }
        var mergedPolities = l.polities
        for (pack in st.packPolities.sortedBy { it.manifest.priority }) {
            mergedPolities = ContentMerge.mergeById(mergedPolities, pack.polities, pack.manifest.merge) { it.key }
        }
        var mergedIdioms = emptyList<IdiomProfile>()
        for (pack in st.packIdioms.sortedBy { it.manifest.priority }) {
            mergedIdioms = ContentMerge.mergeById(mergedIdioms, pack.idioms, pack.manifest.merge) { it.id }
        }
        val idiomIndex = mergedIdioms.associateBy { it.id }
        val idiomsByEvent = mergedIdioms.filter { !it.eventId.isNullOrBlank() }.groupBy { it.eventId!! }
        // 一条成语可挂多人/多城：每个人物卡、每座城池卡都要能看到它，所以按声明 key 展开建索引。
        val idiomsByPerson = buildMap<String, MutableList<IdiomProfile>> {
            for (i in mergedIdioms) for (k in i.personKeys) getOrPut(k) { mutableListOf() }.add(i)
        }
        // 地名匹配：成语里写的常是「邢台市」「西安市」这类带行政后缀的写法，而城池卡的
        // modern 是「邢台」「西安」。两侧都展开成「原名 + 去后缀名」，任一命中即算同地——
        // 否则数据全对、城池卡上却一条 chip 都不出（只有 18/100 精确命中）。
        val idiomsByPlace = buildMap<String, MutableList<IdiomProfile>> {
            for (i in mergedIdioms) {
                for (m in i.placeModerns) {
                    for (k in placeMatchKeys(m)) getOrPut(k) { mutableListOf() }.add(i)
                }
            }
        }
        var mergedEvents = l.events
        for (pack in st.packEvents) {
            if (pack.events.isEmpty()) continue
            mergedEvents = ContentMerge.merge(mergedEvents, pack.events, pack.manifest.merge)
        }
        val years = (yearIndex.keys + st.packEvents.flatMap { p -> p.events.map { it.year } }).toSet().sorted()
        val pNames = PlaceNames.build(l, mergedCities.map { it.modern })
        return st.copy(
            personIndex = pIndex,
            personKeyAliases = personAliases,
            placeNames = pNames,
            mergedPersons = mergedPersons,
            mergedEvents = mergedEvents,
            mergedCities = mergedCities,
            mergedPolities = mergedPolities,
            mergedJourneys = mergedJourneys,
            mergedIdioms = mergedIdioms,
            idiomIndex = idiomIndex,
            idiomsByEvent = idiomsByEvent,
            idiomsByPerson = idiomsByPerson,
            idiomsByPlace = idiomsByPlace,
            yearsWithEvents = years,
        )
    }
}

private data class PackOverlayState(
    val packEvents: List<PackEvents> = emptyList(),
    val packPersons: List<PackPersons> = emptyList(),
    val packGeometries: List<Pair<PackManifest, List<PackGeometrySlice>>> = emptyList(),
    val packCities: List<PackCities> = emptyList(),
    val packPolities: List<PackPolities> = emptyList(),
    val packJourneys: List<PackJourneys> = emptyList(),
    val packSources: List<PackSources> = emptyList(),
    val packIdioms: List<PackIdioms> = emptyList(),
    val personIndex: Map<String, PersonProfile> = emptyMap(),
    val personKeyAliases: Map<String, PersonProfile> = emptyMap(),
    val placeNames: PlaceNames? = null,
    val mergedPersons: List<PersonProfile>? = null,
    val mergedEvents: List<LandmarkEvent>? = null,
    val mergedCities: List<CityLore>? = null,
    val mergedPolities: List<PolityProfile>? = null,
    val mergedJourneys: List<Journey>? = null,
    val mergedIdioms: List<IdiomProfile>? = null,
    val idiomIndex: Map<String, IdiomProfile> = emptyMap(),
    val idiomsByEvent: Map<String, List<IdiomProfile>> = emptyMap(),
    val idiomsByPerson: Map<String, List<IdiomProfile>> = emptyMap(),
    val idiomsByPlace: Map<String, List<IdiomProfile>> = emptyMap(),
    val yearsWithEvents: List<Int>? = null,
)

private data class StartupPayload(
    val lore: Lore,
    val index: List<Snapshot>,
    val sources: Map<String, List<MilestoneSource>>,
    val briefs: List<DynastyBriefInfo>,
    val hant: String,
    val english: String,
)

data class PackInstallPayload(
    val events: List<PackEvents> = emptyList(),
    val persons: List<PackPersons> = emptyList(),
    val cities: List<PackCities> = emptyList(),
    val polities: List<PackPolities> = emptyList(),
    val journeys: List<PackJourneys> = emptyList(),
    val sources: List<PackSources> = emptyList(),
    val idioms: List<PackIdioms> = emptyList(),
    val geometries: List<Pair<PackManifest, List<PackGeometrySlice>>> = emptyList(),
    val overlays: List<NarrativeOverlay> = emptyList(),
)

data class EraInfo(val year: Int, val era: String, val emperorZh: String)

/**
 * 地名的匹配键：原名 + 去掉行政后缀的主名。
 *
 * 只做「省/市/县/区/州/盟/旗」这几种确定后缀的剥离，不做同音、简称、古今对照——
 * 那些需要译名表，猜出来的等于把两座城悄悄并成一座。至少长度 2，避免「县」这类
 * 单字键把整张索引扩大成噪声。
 */
internal fun placeMatchKeys(raw: String): List<String> {
    val t = raw.trim()
    if (t.isEmpty()) return emptyList()
    val keys = linkedSetOf(t)
    for (suffix in PLACE_SUFFIXES) {
        if (t.length > suffix.length && t.endsWith(suffix)) keys += t.dropLast(suffix.length)
    }
    return keys.filter { it.length >= 2 }
}

private val PLACE_SUFFIXES = listOf("特别行政区", "自治区", "自治州", "地区", "省", "市", "县", "区", "州", "盟", "旗")
