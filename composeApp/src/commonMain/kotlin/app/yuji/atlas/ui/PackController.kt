package app.yuji.atlas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.core.ai.platformHttpTransport
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.core.pack.InstallResult
import app.yuji.atlas.core.pack.PackCities
import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackGeometrySlice
import app.yuji.atlas.core.pack.PackInstaller
import app.yuji.atlas.core.pack.PackIdioms
import app.yuji.atlas.core.pack.PackJourneys
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackLoadResult
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackPolities
import app.yuji.atlas.core.pack.PackRejection
import app.yuji.atlas.core.pack.PackResolver
import app.yuji.atlas.core.pack.PackSources
import app.yuji.atlas.core.pack.PackStorage
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.core.pack.RemotePackEntry
import app.yuji.atlas.core.pack.TranslationLoad
import app.yuji.atlas.core.pack.TranslationPackReader
import app.yuji.atlas.core.pack.platformPackStorage
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.NarrativeOverlay
import app.yuji.atlas.data.Preferences
import app.yuji.atlas.ui.text.TranslationOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 扩展包发现、并发解码缓存、启停持久化与在线目录安装控制器。
 */
class PackController(
    private val repo: AtlasRepository,
    private val text: (String) -> String,
) {

    /** 扩展包装载结果。null = 还没读（启动中）；空列表是合法状态（没装任何包）。 */
    var packs: PackLoadResult? by mutableStateOf(null)
        private set

    /** 每次装包/换包/启停后递增，触发首屏与平板地图在同一年份下自动重绘。 */
    var packRevision: Int by mutableIntStateOf(0)
        private set

    /** 首轮扩展包是否已装载完（深链等待用）。 */
    var packsLoaded: Boolean by mutableStateOf(false)
        private set

    /** 当前已启用扩展包之间的同优先级冲突告警（由 PackResolver.conflicts 计算）。 */
    var packConflicts: List<String> by mutableStateOf(emptyList())
        private set

    /** 因用户手动停用前置依赖包而被级联暂停的下游包告警（packId -> 缺失依赖原因）。 */
    var packDependencyWarnings: Map<String, List<String>> by mutableStateOf(emptyMap())
        private set

    /** 已启用扩展包的各维度真实条目统计（随 loadPacks 零额外 IO 计算，供管理页与详情弹窗展示）。 */
    var packStats: Map<String, PackStats> by mutableStateOf(emptyMap())
        private set

    /** M8（WP-25）：用户手动停用的数据包 id 集合（持久化到 Preferences，随时可恢复）。 */
    var disabledPackIds: Set<String> by mutableStateOf(
        Preferences.getString(DISABLED_PACKS_KEY)
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty(),
    )
        private set

    var packCatalogUrl: String by mutableStateOf(
        Preferences.getString(PACK_CATALOG_URL_KEY)
            ?.takeIf { it.isNotBlank() }
            ?: PackInstaller.DEFAULT_CATALOG_URL,
    )
        private set

    var remoteCatalog: List<RemotePackEntry> by mutableStateOf(emptyList())
        private set

    var packOpMessage: String? by mutableStateOf(null)
        private set

    var packOpBusy: Boolean by mutableStateOf(false)
        private set

    /** 语言包实际覆盖的界面条目数（设置页展示用）。 */
    val packTranslationCount: Int get() = TranslationOverlay.size

    private val packStorage: PackStorage by lazy { platformPackStorage() }
    private val packInstaller: PackInstaller by lazy {
        PackInstaller(platformHttpTransport(), packStorage)
    }

    /** 按 (id, version, files sha256) 缓存已解压解析的扩展包内容，单包启停免全量重解。 */
    private val loadPacksMutex = Mutex()
    private val contentPackCache = mutableMapOf<String, LoadedPack>()
    private val geometryPackCache = mutableMapOf<String, List<PackGeometrySlice>>()
    private val translationPackCache = mutableMapOf<String, TranslationLoad>()

    private fun packCacheKey(pack: PackManifest): String =
        "${pack.id}@${pack.version}:${pack.files.joinToString(",") { "${it.path}=${it.sha256}" }}"

    suspend fun loadPacks(forceReload: Boolean = false) = loadPacksMutex.withLock {
        val disabledSnapshot = disabledPackIds
        if (forceReload) {
            contentPackCache.clear()
            geometryPackCache.clear()
            translationPackCache.clear()
        }
        val contentCacheSnapshot = contentPackCache.toMap()
        val geometryCacheSnapshot = geometryPackCache.toMap()
        val translationCacheSnapshot = translationPackCache.toMap()
        // 全部磁盘 IO、Gzip 解压与 JSON 反序列化移至后台线程并发执行，避免阻塞首帧主线程
        val loaded = withContext(Dispatchers.Default) {
            val result = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
            // 过滤用户手动停用的包后，再次执行依赖收敛校验：避免停用前置包导致下游包悬空失效
            val activeCandidates = result.packs.filter { it.id !in disabledSnapshot }.toMutableList()
            val depWarnings = linkedMapOf<String, List<String>>()
            while (true) {
                val depFailures = PackResolver.validateDependencies(activeCandidates)
                if (depFailures.isEmpty()) break
                val iter = activeCandidates.iterator()
                while (iter.hasNext()) {
                    val m = iter.next()
                    val errs = depFailures[m.id] ?: continue
                    depWarnings[m.id] = errs
                    iter.remove()
                }
            }
            val enabledPacks = activeCandidates.toList()
            val conflicts = PackResolver.conflicts(enabledPacks)
            val content = PackContent(repo.assets)
            // ERRATA 必须排在所有 CONTENT 之后：它是最终纠错层，同 id 记录由 OVERRIDE 覆盖
            val contentPacks = enabledPacks.filter { it.kind == PackKind.CONTENT } +
                enabledPacks.filter { it.kind == PackKind.ERRATA }
            val geoCandidates = enabledPacks.filter { it.kind == PackKind.GEOMETRY }
            val transCandidates = enabledPacks.filter { it.kind == PackKind.TRANSLATION }

            coroutineScope {
                val contentJobs = contentPacks.map { pack ->
                    val cacheKey = packCacheKey(pack)
                    val cached = contentCacheSnapshot[cacheKey]
                    async {
                        if (cached != null) return@async Triple(cacheKey, cached, emptyList<String>())
                        val parseErrors = mutableListOf<String>()
                        suspend fun <T> safeRead(label: String, default: T, block: suspend () -> T): T =
                            try {
                                block()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                parseErrors += "$label 解析失败：${t.message ?: t::class.simpleName ?: "未知错误"}"
                                default
                            }

                        val eventsJob = async { safeRead("events", emptyList()) { content.events(pack) } }
                        val personsJob = async { safeRead("persons", emptyList()) { content.persons(pack) } }
                        val relationsJob = async { safeRead("relations", emptyList()) { content.relations(pack) } }
                        val resourcesJob = async { safeRead("resources", emptyList()) { content.resources(pack) } }
                        val worldSyncJob = async { safeRead("worldSync", emptyList()) { content.worldSync(pack) } }
                        val arcsJob = async { safeRead("arcs", emptyList()) { content.arcs(pack) } }
                        val themesJob = async { safeRead("themes", emptyList()) { content.themes(pack) } }
                        val citiesJob = async { safeRead("cities", emptyList()) { content.cities(pack) } }
                        val politiesJob = async { safeRead("polities", emptyList()) { content.polities(pack) } }
                        val journeysJob = async { safeRead("journeys", emptyList()) { content.journeys(pack) } }
                        val sourcesJob = async { safeRead("sources", emptyList()) { content.sources(pack) } }
                        val idiomsJob = async { safeRead("idioms", emptyList()) { content.idioms(pack) } }

                        val hintScopes = pack.scope.dynasties.ifEmpty { listOf("*") }
                        val hintsMap = if (pack.guideHints.isEmpty()) emptyMap() else hintScopes.associateWith { pack.guideHints }
                        val parsed = LoadedPack(
                            events = PackEvents(pack, eventsJob.await()),
                            persons = PackPersons(pack, personsJob.await()),
                            cities = PackCities(pack, citiesJob.await()),
                            polities = PackPolities(pack, politiesJob.await()),
                            journeys = PackJourneys(pack, journeysJob.await()),
                            sources = PackSources(pack, sourcesJob.await()),
                            idioms = PackIdioms(pack, idiomsJob.await()),
                            overlay = NarrativeOverlay(
                                relations = relationsJob.await(),
                                resources = resourcesJob.await(),
                                worldSync = worldSyncJob.await(),
                                arcs = arcsJob.await(),
                                themes = themesJob.await(),
                                guideHints = hintsMap,
                                mergeMode = pack.merge,
                                priority = pack.priority,
                                errata = pack.kind == PackKind.ERRATA,
                            ),
                        )
                        Triple(cacheKey, parsed, parseErrors)
                    }
                }
                val geoJobs = geoCandidates.map { pack ->
                    val cacheKey = packCacheKey(pack)
                    val cached = geometryCacheSnapshot[cacheKey]
                    async {
                        if (cached != null) {
                            Triple(cacheKey, pack, cached to null as String?)
                        } else {
                            val res = runCatching { content.geometry(pack) }
                            val slices = res.getOrDefault(emptyList())
                            val err = res.exceptionOrNull()?.let {
                                "geometry 解析失败：${it.message ?: it::class.simpleName ?: "未知错误"}"
                            }
                            Triple(cacheKey, pack, slices to err)
                        }
                    }
                }
                val transJob = async {
                    val reader = TranslationPackReader(repo.assets)
                    val translations = mutableMapOf<String, String>()
                    val rejects = mutableListOf<PackRejection>()
                    val newTransCache = mutableListOf<Pair<String, TranslationLoad>>()
                    for (pack in transCandidates) {
                        val cacheKey = packCacheKey(pack)
                        val load = translationCacheSnapshot[cacheKey] ?: reader.load(pack).also {
                            newTransCache += cacheKey to it
                        }
                        when (load) {
                            is TranslationLoad.Ok -> translations.putAll(load.entries)
                            is TranslationLoad.Rejected -> rejects += PackRejection(pack.id, listOf(load.reason))
                        }
                    }
                    Triple(translations, rejects, newTransCache)
                }
                val contentResults = contentJobs.map { it.await() }
                val loadedPairs = contentResults.filter { it.third.isEmpty() }.map { it.first to it.second }
                val contentRejects = contentResults.mapNotNull { (_, lp, errs) ->
                    if (errs.isEmpty()) null else PackRejection(lp.events.manifest.id, errs)
                }
                val geoResults = geoJobs.map { it.await() }
                val geoTriples = geoResults.filter { it.third.second == null }.map {
                    Triple(it.first, it.second, it.third.first)
                }
                val geoRejects = geoResults.mapNotNull { (_, pack, pair) ->
                    pair.second?.let { err -> PackRejection(pack.id, listOf(err)) }
                }
                val (translations, translationRejects, newTransCache) = transJob.await()
                val loadedPacks = loadedPairs.map { it.second }
                val geometryPacks = geoTriples.mapNotNull { (_, pack, slices) ->
                    if (slices.isEmpty()) null else pack to slices
                }
                val statsMap = linkedMapOf<String, PackStats>()
                loadedPacks.forEach { lp ->
                    statsMap[lp.events.manifest.id] = PackStats(
                        events = lp.events.events.size,
                        persons = lp.persons.persons.size,
                        relations = lp.overlay.relations.size,
                        resources = lp.overlay.resources.size,
                        worldSync = lp.overlay.worldSync.size,
                        arcs = lp.overlay.arcs.size,
                        themes = lp.overlay.themes.size,
                        cities = lp.cities.cities.size,
                        polities = lp.polities.polities.size,
                        journeys = lp.journeys.journeys.size,
                        sources = lp.sources.sources.size,
                        idioms = lp.idioms.idioms.size,
                    )
                }
                geoTriples.forEach { (_, pack, slices) ->
                    statsMap[pack.id] = PackStats(geometrySlices = slices.size)
                }
                val mergedTransCache = translationCacheSnapshot + newTransCache
                transCandidates.forEach { pack ->
                    val count = (mergedTransCache[packCacheKey(pack)] as? TranslationLoad.Ok)?.entries?.size ?: 0
                    statsMap[pack.id] = PackStats(translations = count)
                }
                val allRejects = contentRejects + geoRejects + translationRejects
                PackLoadBundle(
                    result = if (allRejects.isNotEmpty()) {
                        result.copy(rejected = result.rejected + allRejects)
                    } else {
                        result
                    },
                    events = loadedPacks.map { it.events },
                    persons = loadedPacks.map { it.persons },
                    overlays = loadedPacks.map { it.overlay },
                    cities = loadedPacks.map { it.cities },
                    polities = loadedPacks.map { it.polities },
                    journeys = loadedPacks.map { it.journeys },
                    sources = loadedPacks.map { it.sources },
                    idioms = loadedPacks.map { it.idioms },
                    geometries = geometryPacks,
                    translations = translations,
                    conflicts = conflicts,
                    dependencyWarnings = depWarnings,
                    stats = statsMap,
                    cachedContents = loadedPairs,
                    cachedGeometries = geoTriples.map { it.first to it.third },
                    cachedTranslations = newTransCache,
                )
            }
        }

        loaded.cachedContents.forEach { (k, v) -> contentPackCache[k] = v }
        loaded.cachedGeometries.forEach { (k, v) -> geometryPackCache[k] = v }
        loaded.cachedTranslations.forEach { (k, v) -> translationPackCache[k] = v }
        packs = loaded.result
        packConflicts = loaded.conflicts
        packDependencyWarnings = loaded.dependencyWarnings
        packStats = loaded.stats
        repo.installPackBundle(
            app.yuji.atlas.data.PackInstallPayload(
                events = loaded.events,
                persons = loaded.persons,
                cities = loaded.cities,
                polities = loaded.polities,
                journeys = loaded.journeys,
                sources = loaded.sources,
                idioms = loaded.idioms,
                geometries = loaded.geometries,
                overlays = loaded.overlays,
            ),
        )
        TranslationOverlay.install(loaded.translations)
        packRevision++
        packsLoaded = true
    }

    fun togglePackEnabled(packId: String, enabled: Boolean) {
        disabledPackIds = if (enabled) disabledPackIds - packId else disabledPackIds + packId
        Preferences.putString(DISABLED_PACKS_KEY, disabledPackIds.sorted().joinToString(","))
    }

    /** 批量启用或停用所有已发现扩展包。 */
    fun setAllPacksEnabled(enabled: Boolean) {
        val allIds = packs?.packs?.map { it.id }?.toSet().orEmpty()
        disabledPackIds = if (enabled) emptySet() else allIds
        Preferences.putString(DISABLED_PACKS_KEY, disabledPackIds.sorted().joinToString(","))
    }

    /** 返回当前启用状态中依赖 [packId] 的下游扩展包，供停用前提示用户。 */
    fun dependentPacksOf(packId: String): List<PackManifest> =
        packs?.packs.orEmpty().filter { m ->
            m.id !in disabledPackIds && m.dependencies.any { it.id == packId }
        }

    /** 返回覆盖当前年份的 GEOMETRY 扩展包（含已停用项），供地图图层面板快捷开关。 */
    fun geometryPacksForYear(year: Int): List<PackManifest> {
        val dynastyKey = repo.dynastyKeyForYear(year)
        return packs?.packs.orEmpty().filter { m ->
            val from = m.scope.from
            val to = m.scope.to
            m.kind == PackKind.GEOMETRY &&
                (from == null || year >= from) &&
                (to == null || year <= to) &&
                (m.scope.dynasties.isEmpty() || m.scope.dynasties.any {
                    DynastyKeys.matches(it, dynastyKey)
                })
        }
    }

    /** 返回为当前朝代注入了 AI 导游视角提示（guideHints）的已启用扩展包标题列表。 */
    fun guideHintPackTitlesFor(dynastyKey: String): List<String> = packs?.packs.orEmpty()
        .filter { m ->
            m.id !in disabledPackIds &&
                m.id !in packDependencyWarnings &&
                m.guideHints.isNotEmpty() &&
                (m.scope.dynasties.isEmpty() || m.scope.dynasties.any {
                    DynastyKeys.matches(it, dynastyKey)
                })
        }
        .map { it.title.ifBlank { it.id } }
        .distinct()

    fun updatePackCatalogUrl(url: String) {
        val cleaned = url.trim().ifEmpty { PackInstaller.DEFAULT_CATALOG_URL }
        packCatalogUrl = cleaned
        Preferences.putString(PACK_CATALOG_URL_KEY, cleaned)
    }

    suspend fun checkPackUpdates(catalogUrl: String = packCatalogUrl) {
        updatePackCatalogUrl(catalogUrl)
        packOpBusy = true
        packOpMessage = text("正在检查在线包源…")
        try {
            packInstaller.fetchCatalog(packCatalogUrl).fold(
                onSuccess = { cat ->
                    remoteCatalog = cat.packs
                    packOpMessage = if (cat.packs.isEmpty()) {
                        text("在线包源暂无可用扩展包")
                    } else {
                        "${text("已获取在线包清单")}：${cat.packs.size}"
                    }
                },
                onFailure = { err ->
                    packOpMessage = "${text("检查更新失败")}：${err.message ?: text("网络异常")}"
                },
            )
        } finally {
            packOpBusy = false
        }
    }

    suspend fun installRemotePack(entry: RemotePackEntry) {
        packOpBusy = true
        try {
            val res = packInstaller.installWithDependencies(
                entry = entry,
                installedPacks = packs?.packs.orEmpty(),
                catalog = remoteCatalog,
                baseSchema = AtlasRepository.BASE_SCHEMA_VERSION,
                onProgress = { packOpMessage = it },
            )
            when (res) {
                is InstallResult.Installed -> {
                    repo.clearSnapshotCache()
                    loadPacks(forceReload = true)
                    packOpMessage = "${text("已安装并校验")}：${res.manifest.id} v${res.manifest.version}"
                }
                is InstallResult.Failed -> {
                    packOpMessage = "${text("安装失败")}：${res.reason}"
                }
            }
        } finally {
            packOpBusy = false
        }
    }

    /** 一键安装/更新在线目录中所有可升级或未安装的扩展包。 */
    suspend fun installAllRemoteUpdates() {
        val localById = packs?.packs.orEmpty().associateBy { it.id }
        val pending = remoteCatalog.filter { r ->
            val local = localById[r.id]
            local == null || r.version > local.version
        }
        if (pending.isEmpty()) {
            packOpMessage = text("所有在线扩展包均已是最新版本")
            return
        }
        packOpBusy = true
        var okCount = 0
        val failed = mutableListOf<String>()
        try {
            val known = packs?.packs.orEmpty().toMutableList()
            pending.forEachIndexed { idx, entry ->
                packOpMessage = "${text("正在更新")} (${idx + 1}/${pending.size})：${entry.title.ifBlank { entry.id }}…"
                val res = packInstaller.installWithDependencies(
                    entry = entry,
                    installedPacks = known,
                    catalog = remoteCatalog,
                    baseSchema = AtlasRepository.BASE_SCHEMA_VERSION,
                    onProgress = { packOpMessage = it },
                )
                when (res) {
                    is InstallResult.Installed -> {
                        okCount++
                        known.removeAll { it.id == res.manifest.id }
                        known += res.manifest
                    }
                    is InstallResult.Failed -> failed += "${entry.id}（${res.reason}）"
                }
            }
            if (okCount > 0) {
                repo.clearSnapshotCache()
                loadPacks(forceReload = true)
            }
            packOpMessage = if (failed.isEmpty()) {
                "${text("全部更新完成")}：$okCount"
            } else {
                "${text("更新完成")} $okCount/${pending.size}；${text("失败")}：${failed.joinToString("；")}"
            }
        } finally {
            packOpBusy = false
        }
    }

    /** 通过单包 manifest.json 直链校验并原子安装扩展包。 */
    suspend fun installPackFromManifestUrl(manifestUrl: String) {
        packOpBusy = true
        try {
            val res = packInstaller.installFromManifestUrl(
                manifestUrl = manifestUrl,
                baseSchema = AtlasRepository.BASE_SCHEMA_VERSION,
                onProgress = { packOpMessage = it },
            )
            when (res) {
                is InstallResult.Installed -> {
                    repo.clearSnapshotCache()
                    loadPacks(forceReload = true)
                    packOpMessage = "${text("已安装并校验")}：${res.manifest.id} v${res.manifest.version}"
                }
                is InstallResult.Failed -> {
                    packOpMessage = "${text("安装失败")}：${res.reason}"
                }
            }
        } finally {
            packOpBusy = false
        }
    }

    suspend fun uninstallExternalPack(packId: String) {
        packOpBusy = true
        try {
            packStorage.removeInstalled(packId).fold(
                onSuccess = {
                    repo.clearSnapshotCache()
                    loadPacks(forceReload = true)
                    packOpMessage = "${text("已卸载外部更新")}：$packId"
                },
                onFailure = { err ->
                    packOpMessage = "${text("卸载失败")}：${err.message ?: packId}"
                },
            )
        } finally {
            packOpBusy = false
        }
    }

    private companion object {
        const val DISABLED_PACKS_KEY = "packs.disabled"
        const val PACK_CATALOG_URL_KEY = "packs.catalog.url"
    }
}

private data class LoadedPack(
    val events: PackEvents,
    val persons: PackPersons,
    val overlay: NarrativeOverlay,
    val cities: PackCities,
    val polities: PackPolities,
    val journeys: PackJourneys,
    val sources: PackSources,
    val idioms: PackIdioms,
)

/** 单个已启用扩展包的各维度真实条目统计。 */
data class PackStats(
    val events: Int = 0,
    val persons: Int = 0,
    val relations: Int = 0,
    val resources: Int = 0,
    val worldSync: Int = 0,
    val arcs: Int = 0,
    val themes: Int = 0,
    val cities: Int = 0,
    val polities: Int = 0,
    val journeys: Int = 0,
    val sources: Int = 0,
    val idioms: Int = 0,
    val geometrySlices: Int = 0,
    val translations: Int = 0,
) {
    val totalEntries: Int
        get() = events + persons + relations + resources + worldSync + arcs + themes +
            cities + polities + journeys + sources + idioms + geometrySlices + translations

    fun countFor(dim: Dimension): Int = when (dim) {
        Dimension.EVENTS -> events
        Dimension.PERSONS -> persons
        Dimension.RELATIONS -> relations
        Dimension.RESOURCES -> resources
        Dimension.WORLD_SYNC -> worldSync
        Dimension.ARCS -> arcs
        Dimension.THEMES -> themes
        Dimension.CITIES -> cities
        Dimension.POLITIES -> polities
        Dimension.JOURNEYS -> journeys
        Dimension.SOURCES -> sources
        Dimension.IDIOMS -> idioms
        Dimension.GEOMETRY -> geometrySlices
        Dimension.TEXT -> translations
        Dimension.UNKNOWN -> 0
    }
}

private data class PackLoadBundle(
    val result: PackLoadResult,
    val events: List<PackEvents>,
    val persons: List<PackPersons>,
    val overlays: List<NarrativeOverlay>,
    val cities: List<PackCities>,
    val polities: List<PackPolities>,
    val journeys: List<PackJourneys>,
    val sources: List<PackSources>,
    val idioms: List<PackIdioms>,
    val geometries: List<Pair<PackManifest, List<PackGeometrySlice>>>,
    val translations: Map<String, String>,
    val conflicts: List<String>,
    val dependencyWarnings: Map<String, List<String>>,
    val stats: Map<String, PackStats>,
    val cachedContents: List<Pair<String, LoadedPack>>,
    val cachedGeometries: List<Pair<String, List<PackGeometrySlice>>>,
    val cachedTranslations: List<Pair<String, TranslationLoad>>,
)
