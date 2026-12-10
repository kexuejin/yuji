package app.yuji.atlas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.yuji.atlas.core.ai.AiEndpointProfile
import app.yuji.atlas.core.ai.AiGuideSession
import app.yuji.atlas.core.ai.AiOrchestrator
import app.yuji.atlas.core.ai.AiProviderPreset
import app.yuji.atlas.core.ai.AnchorValidator
import app.yuji.atlas.core.ai.Citation
import app.yuji.atlas.core.ai.CitationKind
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.core.ai.HttpTransport
import app.yuji.atlas.core.ai.OpenAiCompatibleLlmProvider
import app.yuji.atlas.core.ai.ToolRegistry
import app.yuji.atlas.core.ai.platformHttpTransport
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackLoadResult
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.RemotePackEntry
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.Preferences
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.engine.EventJourneyPlayer
import app.yuji.atlas.engine.JourneyPlayer
import app.yuji.atlas.engine.MentionIndex
import app.yuji.atlas.engine.MultiJourneyPlayer
import app.yuji.atlas.engine.QuizEngine
import app.yuji.atlas.engine.TimelineEngine
import app.yuji.atlas.map.MapCameraState
import app.yuji.atlas.map.MapLayers
import app.yuji.atlas.map.MapLongPress
import app.yuji.atlas.model.ArcStage
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.ui.components.ChronicleData
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.text.AppLocale
import app.yuji.atlas.voice.NoSpeaker
import app.yuji.atlas.voice.Speaker
import app.yuji.atlas.voice.TtsController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** 集中持有各领域引擎与子控制器，供所有屏幕共享（单一数据源与导航协调器）。 */
class AppState(val repo: AtlasRepository, speaker: Speaker = NoSpeaker) {

    init {
        ComposeEngineStateBridge.ensureInstalled()
    }

    val timeline: TimelineEngine by lazy { TimelineEngine(repo) }
    val journey: JourneyPlayer by lazy { JourneyPlayer(repo) }
    /** 多人并看：独立状态机，避免与单人播放器共用 index 互相踩。 */
    val multiJourney: MultiJourneyPlayer by lazy { MultiJourneyPlayer(repo) }
    /** 事件行迹：双阵营逐站推进，同样独立于人物播放器。 */
    val eventJourney: EventJourneyPlayer by lazy { EventJourneyPlayer(repo) }
    val quiz: QuizEngine by lazy { QuizEngine(repo) }

    /** 领域子控制器：界面格式化、AI 配置与工厂、扩展包生命周期。 */
    val formatter = AtlasFormatter()
    val aiConfig = AiConfigController(repo)
    val packController = PackController(repo, formatter::text)

    // ── 扩展包管理委托（保持既有公开 API 不变） ──────────────────────────────
    val packs: PackLoadResult? get() = packController.packs
    val packRevision: Int get() = packController.packRevision
    val packsLoaded: Boolean get() = packController.packsLoaded
    val packConflicts: List<String> get() = packController.packConflicts
    val packDependencyWarnings: Map<String, List<String>> get() = packController.packDependencyWarnings
    val packStats: Map<String, PackStats> get() = packController.packStats
    val disabledPackIds: Set<String> get() = packController.disabledPackIds
    val packCatalogUrl: String get() = packController.packCatalogUrl
    val remoteCatalog: List<RemotePackEntry> get() = packController.remoteCatalog
    val packOpMessage: String? get() = packController.packOpMessage
    val packOpBusy: Boolean get() = packController.packOpBusy
    val packTranslationCount: Int get() = packController.packTranslationCount

    suspend fun loadPacks(forceReload: Boolean = false) = packController.loadPacks(forceReload)
    fun togglePackEnabled(packId: String, enabled: Boolean) = packController.togglePackEnabled(packId, enabled)
    fun setAllPacksEnabled(enabled: Boolean) = packController.setAllPacksEnabled(enabled)
    fun dependentPacksOf(packId: String): List<PackManifest> = packController.dependentPacksOf(packId)
    fun geometryPacksForYear(year: Int): List<PackManifest> = packController.geometryPacksForYear(year)
    fun guideHintPackTitlesFor(dynastyKey: String): List<String> = packController.guideHintPackTitlesFor(dynastyKey)
    fun updatePackCatalogUrl(url: String) = packController.updatePackCatalogUrl(url)
    suspend fun checkPackUpdates(catalogUrl: String = packCatalogUrl) = packController.checkPackUpdates(catalogUrl)
    suspend fun installRemotePack(entry: RemotePackEntry) = packController.installRemotePack(entry)
    suspend fun installAllRemoteUpdates() = packController.installAllRemoteUpdates()
    suspend fun installPackFromManifestUrl(manifestUrl: String) = packController.installPackFromManifestUrl(manifestUrl)
    suspend fun uninstallExternalPack(packId: String) = packController.uninstallExternalPack(packId)

    /** 扩展包管理二级页状态：上提到 AppState 以统一接管系统返回键与平板左栏直达。 */
    var packManagerOpen: Boolean by mutableStateOf(false)
        private set
    var packManagerAutoCheck: Boolean by mutableStateOf(false)
        private set

    fun openPackManager(autoCheckUpdates: Boolean = false) {
        screen = AtlasScreen.Settings
        packManagerAutoCheck = autoCheckUpdates
        packManagerOpen = true
    }

    fun closePackManager() {
        packManagerOpen = false
        packManagerAutoCheck = false
    }

    /** 从资料包详情直达地图体验：切回年谱、收窄时间视窗到包覆盖年份并定位首年。 */
    fun openPackInMap(pack: PackManifest) {
        closePackManager()
        screen = AtlasScreen.Chronicle
        clearDetail()
        if (pack.kind == PackKind.GEOMETRY) {
            mapLayers = mapLayers.copy(territory = true)
        }
        val from = pack.scope.from
        val to = pack.scope.to
        when {
            from != null && to != null -> zoomToWindow(from..to, from)
            from != null -> timeline.seek(from)
            pack.scope.dynasties.isNotEmpty() -> {
                val firstDyn = pack.scope.dynasties.first()
                val label = DynastyKeys.label(firstDyn) ?: firstDyn
                val idx = ChronicleData.dynasties.indexOfFirst {
                    it.name == label || label.endsWith(it.name)
                }
                if (idx >= 0) {
                    val slot = TimelineWindow.slotOf(idx, repo.yearRange())
                    zoomToWindow(slot, slot.first)
                }
            }
        }
    }

    // ── 叙述实体词典 ──────────────────────────────────────────────────────────
    private var mentionIndexCache: MentionIndex? = null
    private var mentionIndexRevision: Int = -1

    fun mentionIndex(): MentionIndex {
        if (!repo.isLoaded) return MentionIndex.build(emptyList())
        val revision = packRevision
        mentionIndexCache?.let { if (mentionIndexRevision == revision) return it }
        val built = MentionIndex.from(
            persons = repo.persons(),
            polities = repo.polities(),
            cities = repo.cities(),
            passes = repo.passes(),
        )
        mentionIndexCache = built
        mentionIndexRevision = revision
        return built
    }

    // ── 旁白 / 行迹 / 政权导航 ────────────────────────────────────────────────
    val voice = TtsController(speaker)

    /** 多人并看的选中人物（按加入顺序），跨抽屉保留；至少 2 人才可播放。 */
    var multiPersons: List<String> by mutableStateOf(emptyList())
        private set

    fun addMultiPerson(key: String) {
        if (repo.findPerson(key) == null) return
        if (key !in multiPersons) multiPersons = multiPersons + key
    }

    fun removeMultiPerson(key: String) {
        if (key in multiPersons) multiPersons = multiPersons - key
    }

    fun startMultiJourney(): Boolean {
        if (!multiJourney.load(multiPersons)) return false
        multiJourney.current()?.year?.let { timeline.seek(it) }
        return true
    }

    fun openMultiSelect() { openDetail(Sheet.MultiSelect) }
    fun openMultiJourney() { openDetail(Sheet.MultiJourney) }

    /** 单人深链/外部入口：切到年谱、跳首站年份、打开人物行迹抽屉（网页 ?person= 同协议）。 */
    fun openPerson(key: String): Boolean {
        val p = repo.findPerson(key) ?: return false
        if (p.isStory) return openEventStory(p.key)
        screen = AtlasScreen.Chronicle
        val journey = repo.journeyForPerson(p.key)
        val years = journey?.stops?.map { it.year }.orEmpty().ifEmpty { p.span }
        focusTimelineOn(years)
        val y = journey?.stops?.firstOrNull()?.year ?: p.span.firstOrNull()
        if (y != null) timeline.seek(y)
        openDetail(Sheet.Person(p.key))
        return true
    }

    var eventReturnKey: String? by mutableStateOf(null)
        private set

    fun openEventActor(personKey: String, switchScreen: Boolean = false): Boolean {
        val p = repo.findPerson(personKey) ?: return false
        if (p.isStory) return false
        val fromEvent = eventJourney.story()?.key
        if (switchScreen) screen = AtlasScreen.Persons
        openDetail(Sheet.Person(p.key))
        eventReturnKey = fromEvent
        return true
    }

    fun openEventStory(key: String, reset: Boolean = true): Boolean {
        val same = eventJourney.story()?.key == key
        if (!same || reset) {
            if (!eventJourney.load(key)) return false
        }
        eventReturnKey = null
        screen = AtlasScreen.Chronicle
        focusTimelineOn(eventJourney.stops().map { it.year })
        eventJourney.currentStop()?.let { timeline.seek(it.year) }
        openDetail(Sheet.EventStory(key))
        return true
    }

    fun openEvents() { openSheet(Sheet.Events) }

    var pinnedPolityKey: String? by mutableStateOf(null)
        private set

    val highlightedPolityKey: String?
        get() = (sheet as? Sheet.Polity)?.key ?: pinnedPolityKey

    fun clearPinnedPolity() { pinnedPolityKey = null }

    fun openPolity(key: String) {
        if (repo.isLoaded) {
            val p = repo.polities().firstOrNull { it.key == key }
            if (p != null) {
                val hasSpan = p.from != 0 || p.to != 0
                val cur = timeline.year()
                if (hasSpan && (cur < p.from || cur > p.to)) {
                    polityFocusYear(key)?.let { y ->
                        if (y in repo.yearRange()) timeline.seek(y)
                    }
                }
                focusMapOnCoord(politySeatCoord(p), minZoom = 1.8f)
            }
        }
        openDetail(Sheet.Polity(key))
    }

    /** 从政权档案定位到舆图：切到代表年份、居中镜头、收起档案并保留该政权疆域高亮描边。 */
    fun locatePolityOnMap(key: String) {
        if (repo.isLoaded) {
            val p = repo.polities().firstOrNull { it.key == key }
            polityFocusYear(key)?.let { y ->
                if (y in repo.yearRange()) timeline.seek(y)
            }
            if (p != null) focusMapOnCoord(politySeatCoord(p), minZoom = 1.8f)
        }
        screen = AtlasScreen.Chronicle
        clearDetail()
        pinnedPolityKey = key
    }

    fun politySeatCoord(p: PolityProfile): List<Double>? {
        if (!repo.isLoaded) return null
        val firstSeat = p.seatZh
            .substringBefore("→").substringBefore("->")
            .substringBefore("、").substringBefore("／").substringBefore("/")
            .substringBefore("（").substringBefore("(")
            .trim()
        if (firstSeat.isEmpty()) return null
        val resolved = repo.resolveCityName(firstSeat)
        if (resolved != null) {
            repo.cities().firstOrNull { it.modern == resolved }?.coord?.takeIf { it.size >= 2 }?.let { return it }
        }
        return repo.findPlace(firstSeat)?.coord?.takeIf { it.size >= 2 }
    }

    fun polityFocusYear(key: String): Int? {
        val p = repo.polities().firstOrNull { it.key == key } ?: return null
        return (p.from + p.to) / 2
    }

    // ── 页面与平板栏位布局 ────────────────────────────────────────────────────
    var screen: AtlasScreen by mutableStateOf(AtlasScreen.Chronicle)

    enum class ExploreTab(val labelZh: String) {
        Story(labelZh = "脉络故事"),
        Relations(labelZh = "人物关系"),
        Guide(labelZh = "AI 导游"),
    }

    var listPaneCollapsed: Boolean by mutableStateOf(true)
    var explorePaneOpen: Boolean by mutableStateOf(true)
        private set
    var exploreTab: ExploreTab by mutableStateOf(ExploreTab.Story)

    fun toggleExplorePane(open: Boolean = !explorePaneOpen) {
        explorePaneOpen = open
        if (open) listPaneCollapsed = true
    }

    fun toggleListPane(collapsed: Boolean = !listPaneCollapsed) {
        listPaneCollapsed = collapsed
        if (!collapsed) explorePaneOpen = false
    }

    fun openExploreTab(tab: ExploreTab) {
        exploreTab = tab
        toggleExplorePane(true)
    }

    // ── AI 配置与导游入口（委托给 AiConfigController） ─────────────────────────
    val aiProfiles: List<AiEndpointProfile> get() = aiConfig.aiProfiles
    val aiProfile: AiEndpointProfile get() = aiConfig.aiProfile
    val aiGuide = AiGuideConversation()

    fun selectAiProfile(profileId: String) = aiConfig.selectAiProfile(profileId)
    fun addAiProfile(preset: AiProviderPreset = AiProviderPreset.DEEPSEEK): AiEndpointProfile =
        aiConfig.addAiProfile(preset)
    fun deleteAiProfile(profileId: String): Boolean = aiConfig.deleteAiProfile(profileId)
    fun currentAiToken(profile: AiEndpointProfile = aiProfile): String? = aiConfig.currentAiToken(profile)
    fun hasAiConfigured(profile: AiEndpointProfile = aiProfile): Boolean = aiConfig.hasAiConfigured(profile)
    fun saveAiProfile(
        next: AiEndpointProfile,
        newToken: String? = null,
        clearToken: Boolean = false,
    ) = aiConfig.saveAiProfile(next, newToken, clearToken)
    fun createAiProvider(profile: AiEndpointProfile = aiProfile): OpenAiCompatibleLlmProvider =
        aiConfig.createAiProvider(profile)
    internal fun buildAiToolRegistry(): ToolRegistry = aiConfig.buildAiToolRegistry()
    internal fun buildAnchorValidator(): AnchorValidator = aiConfig.buildAnchorValidator()
    fun createAiOrchestrator(): AiOrchestrator = aiConfig.createAiOrchestrator()
    fun createHearthGuideSession(
        profile: AiEndpointProfile = aiProfile,
        transport: HttpTransport = platformHttpTransport(),
        initialSnapshotJson: String? = null,
    ): AiGuideSession = aiConfig.createHearthGuideSession(profile, transport, initialSnapshotJson)

    fun openAiGuide(context: GuideContext, initialQuestion: String = "") {
        val packHints = repo.narrative.guideHintsFor(context.dynastyKey.orEmpty())
        val mergedHints = (context.guideHints + packHints).distinct()
        val mergedContext = context.copy(locale = locale.tag, guideHints = mergedHints)
        if (wideLayout) {
            aiGuide.activeContextOverride = mergedContext
            if (initialQuestion.isNotBlank()) {
                aiGuide.pendingInitialQuestion = initialQuestion
            }
            openExploreTab(ExploreTab.Guide)
        } else {
            openDetail(Sheet.AiGuide(mergedContext, initialQuestion))
        }
    }

    /** 将地图相机平滑居中到给定 [lon, lat] 坐标（用于 AI 引文回跳与正文实体点击聚焦）。 */
    fun focusMapOnCoord(coord: List<Double>?, minZoom: Float = 2.4f) {
        if (coord == null || coord.size < 2) return
        val lon = coord[0]
        val lat = coord[1]
        if (!lon.isFinite() || !lat.isFinite()) return
        mapCamera.focusOn(lon, lat, minZoom)
    }

    fun jumpToCitation(citation: Citation) {
        val anchor = if (wideLayout) sheet as? Sheet.AiGuide else null
        screen = AtlasScreen.Chronicle
        citation.year?.let { y ->
            if (y in repo.yearRange()) timeline.seek(y)
        }
        when (citation.kind) {
            CitationKind.EVENT -> {
                if (repo.isLoaded) focusMapOnCoord(repo.findEventById(citation.id)?.coord)
                openDetail(Sheet.Event(citation.id))
            }
            CitationKind.PERSON -> {
                openPerson(citation.id)
                if (repo.isLoaded) focusMapOnCoord(repo.journeyForPerson(citation.id)?.stops?.firstOrNull()?.coord)
            }
            CitationKind.CITY -> {
                if (repo.isLoaded) focusMapOnCoord(repo.cities().firstOrNull { it.modern == citation.id }?.coord)
                openDetail(Sheet.City(citation.id))
            }
            CitationKind.PLACE -> {
                val target = if (repo.isLoaded) resolvePlaceTarget(repo, citation.id) else citation.id
                if (repo.isLoaded) {
                    val coord = repo.findPlace(citation.id)?.coord
                        ?: repo.cities().firstOrNull { it.modern == target }?.coord
                    focusMapOnCoord(coord)
                }
                openDetail(Sheet.City(target))
            }
            CitationKind.PASS -> {
                if (repo.isLoaded) focusMapOnCoord(repo.passes().firstOrNull { it.key == citation.id }?.coord)
                openDetail(Sheet.PassDetail(citation.id))
            }
            CitationKind.POLITY -> {
                if (repo.isLoaded && citation.year == null) {
                    polityFocusYear(citation.id)?.let { y ->
                        if (y in repo.yearRange()) timeline.seek(y)
                    }
                }
                openPolity(citation.id)
            }
            CitationKind.SNAPSHOT -> clearDetail()
        }
        if (anchor != null) aiReturnAnchor = anchor
    }

    // ── 语言与文案格式化（委托给 AtlasFormatter） ─────────────────────────────
    val locale: AppLocale get() = formatter.locale
    fun chooseLocale(next: AppLocale) = formatter.chooseLocale(next)
    fun text(zh: String): String = formatter.text(zh)
    fun dataText(zh: String, en: String?): String = formatter.dataText(zh, en)
    fun eventSite(ev: LandmarkEvent): String = formatter.eventSite(ev)
    fun eventBody(ev: LandmarkEvent): String = formatter.eventBody(ev)
    fun eventStory(ev: LandmarkEvent): String? = formatter.eventStory(ev)
    fun arcTitle(s: ArcStage): String = formatter.arcTitle(s)
    fun arcPolicy(s: ArcStage): String = formatter.arcPolicy(s)
    fun arcCause(s: ArcStage): String = formatter.arcCause(s)
    fun journeyTitle(j: Journey): String = formatter.journeyTitle(j)
    fun journeyShort(j: Journey): String = formatter.journeyShort(j)
    fun journeySpan(j: Journey): String = formatter.journeySpan(j)
    fun stopAncient(stop: JourneyStop): String = formatter.stopAncient(stop)
    fun stopTitle(stop: JourneyStop): String = formatter.stopTitle(stop)
    fun stopDesc(stop: JourneyStop): String = formatter.stopDesc(stop)
    fun stopQuote(stop: JourneyStop): String = formatter.stopQuote(stop)
    fun yearText(year: Int): String = formatter.yearText(year)
    fun eventHeadline(ev: LandmarkEvent, short: Boolean = false, withMonth: Boolean = false): String =
        formatter.eventHeadline(ev, short, withMonth)
    fun eraLine(eraZh: String, start: Int, end: Int): String = formatter.eraLine(eraZh, start, end)
    fun spanLine(start: Int, end: Int): String = formatter.spanLine(start, end)
    fun spanText(start: Int, end: Int): String = formatter.spanText(start, end)
    fun yearShort(year: Int): String = formatter.yearShort(year)
    fun selectionLine(count: Int, names: String): String = formatter.selectionLine(count, names)
    fun cohortLine(size: Int, first: Int, last: Int, shared: Int): String =
        formatter.cohortLine(size, first, last, shared)

    // ── 地图与时间视窗状态 ────────────────────────────────────────────────────
    var deepLinkNotice: String? by mutableStateOf(null)
    var pendingProbe: MapLongPress? by mutableStateOf(null)
    val mapCamera = MapCameraState()

    var bareMap by mutableStateOf(false)
        private set
    fun toggleBareMap() { bareMap = !bareMap }

    var guqinBarVisible by mutableStateOf(false)
        private set
    fun toggleGuqinBar(open: Boolean = !guqinBarVisible) { guqinBarVisible = open }

    var timelineRange by mutableStateOf(repo.yearRange())

    fun zoomTimelineBy(factor: Float, focusYear: Int = timeline.year()): IntRange {
        val global = repo.yearRange()
        val next = TimelineWindow.zoom(
            timelineRange.first,
            timelineRange.last,
            focusYear,
            factor,
            global,
        )
        return setTimelineRange(next.first, next.last)
    }

    fun previewWindow(start: Int, end: Int): IntRange {
        val global = repo.yearRange()
        val minSpan = TimelineWindow.MIN_SPAN
        var s = start.coerceIn(global.first, global.last - minSpan)
        var e = end.coerceIn(s + minSpan, global.last)
        if (e - s < minSpan) e = s + minSpan
        timelineRange = s..e
        return timelineRange
    }

    fun setTimelineRange(start: Int, end: Int): IntRange {
        previewWindow(start, end)
        val y = timeline.year()
        if (y !in timelineRange) timeline.seek(y.coerceIn(timelineRange))
        return timelineRange
    }

    fun zoomToWindow(range: IntRange, anchor: Int): IntRange {
        setTimelineRange(range.first, range.last)
        timeline.seek(anchor)
        return timelineRange
    }

    fun enterDynastySlot(index: Int): IntRange {
        val global = repo.yearRange()
        if (index !in ChronicleData.dynasties.indices) return timelineRange
        val slot = TimelineWindow.slotOf(index, global)
        if (timelineRange == slot) {
            resetTimelineRange()
            return timelineRange
        }
        return zoomToWindow(slot, slot.first)
    }

    fun resetTimelineRange() { timelineRange = repo.yearRange() }

    var eventRange: IntRange? by mutableStateOf(null)
        private set
    private var rangeBeforeEvent: IntRange? = null

    fun focusTimelineOn(years: List<Int>): IntRange? {
        val valid = years.filter { it != 0 }
        if (valid.isEmpty()) return null
        val lo = valid.min()
        val hi = valid.max()
        val pad = if (hi - lo < 8) 4 else 1
        if (rangeBeforeEvent == null) rangeBeforeEvent = timelineRange
        eventRange = setTimelineRange(lo - pad, hi + pad)
        return eventRange
    }

    fun releaseEventRange() {
        val prev = rangeBeforeEvent ?: return
        rangeBeforeEvent = null
        eventRange = null
        timelineRange = prev
    }

    private fun syncEventRange(remaining: List<Sheet>) {
        val top = remaining.lastOrNull()
        val keepsFocus = top is Sheet.EventStory || top is Sheet.Person
        if (!keepsFocus) releaseEventRange()
    }

    var mapLayers by mutableStateOf(MapLayers())
    var hydro: List<GeoFeature> by mutableStateOf(emptyList())
    var corridors: List<GeoFeature> by mutableStateOf(emptyList())

    suspend fun loadExtraLayers() {
        val needHydro = hydro.isEmpty()
        val needCorridors = corridors.isEmpty()
        if (!needHydro && !needCorridors) return
        val (loadedHydro, loadedCorridors) = withContext(Dispatchers.Default) {
            coroutineScope {
                val riversJob = if (needHydro) async { repo.loadLayer("rivers").getOrNull().orEmpty() } else null
                val lakesJob = if (needHydro) async { repo.loadLayer("lakes").getOrNull().orEmpty() } else null
                val corridorsJob = if (needCorridors) async { repo.loadLayer("corridors").getOrNull().orEmpty() } else null
                val nextHydro = if (needHydro) (riversJob?.await().orEmpty() + lakesJob?.await().orEmpty()) else null
                val nextCorridors = if (needCorridors) corridorsJob?.await().orEmpty() else null
                nextHydro to nextCorridors
            }
        }
        if (loadedHydro != null) hydro = loadedHydro
        if (loadedCorridors != null) corridors = loadedCorridors
    }

    var introShown: Boolean by mutableStateOf(
        Preferences.getString(INTRO_SEEN_KEY) == "1",
    )

    fun dismissIntro() {
        introShown = true
        Preferences.putString(INTRO_SEEN_KEY, "1")
    }

    // ── 抽屉栈与返回语义 ──────────────────────────────────────────────────────
    var wideLayout: Boolean by mutableStateOf(false)

    private var sheetStack by mutableStateOf(listOf<Sheet>())
    val sheet: Sheet get() = sheetStack.lastOrNull() ?: Sheet.None
    private var aiReturnAnchor by mutableStateOf<Sheet.AiGuide?>(null)
    private var pageSelection by mutableStateOf<Selection>(Selection.None)
    val selection: Selection get() = sheet.asSelection() ?: pageSelection

    var cityPeek: Boolean by mutableStateOf(false)
        private set

    private val cityEventsOpen = mutableStateMapOf<String, Boolean>()
    fun isCityEventsOpen(modern: String): Boolean = cityEventsOpen[modern] == true
    fun toggleCityEvents(modern: String) {
        cityEventsOpen[modern] = !isCityEventsOpen(modern)
    }

    fun openDetail(s: Sheet) {
        aiReturnAnchor = null
        pinnedPolityKey = null
        stopJourneys()
        eventReturnKey = null
        cityPeek = false
        pageSelection = Selection.None
        sheetStack = if (wideLayout) listOf(s) else sheetStack + s
        syncEventRange(sheetStack)
    }

    fun openSheet(s: Sheet) = openDetail(s)

    fun select(s: Selection) {
        val d = s.asDetail()
        if (d != null) { openDetail(d); return }
        aiReturnAnchor = null
        pinnedPolityKey = null
        if (sheetStack.isNotEmpty()) sheetStack = emptyList()
        pageSelection = s
        cityPeek = false
        syncEventRange(emptyList())
    }

    fun searchPlace(query: String): Boolean {
        val p = repo.findPlace(query) ?: return false
        val city = repo.cities().firstOrNull { it.modern == p.modern }
        openDetail(Sheet.City(if (city != null) p.modern else p.name))
        return true
    }

    fun stopJourneys() { journey.stopPlaying(); multiJourney.stopPlaying(); eventJourney.stopPlaying() }

    fun replaceSheet(s: Sheet) = openDetail(s)

    fun closeSheet() {
        aiReturnAnchor?.let { anchor ->
            if (sheet != anchor) {
                aiReturnAnchor = null
                openDetail(anchor)
                return
            }
        }
        if (sheetStack.isNotEmpty()) {
            val next = sheetStack.dropLast(1)
            sheetStack = next
            cityPeek = false
            if (next.isEmpty()) pageSelection = Selection.None
            syncEventRange(next)
        }
    }

    fun goBack() {
        if (sheetStack.isNotEmpty()) closeSheet() else select(Selection.None)
    }

    fun clearDetail() {
        aiReturnAnchor = null
        pinnedPolityKey = null
        sheetStack = emptyList()
        pageSelection = Selection.None
        cityPeek = false
        stopJourneys()
        syncEventRange(emptyList())
    }

    fun handlesSystemBack(): Boolean =
        bareMap || packManagerOpen || if (sheet != Sheet.None) wideLayout else screen != AtlasScreen.Chronicle

    fun systemBack(): Boolean {
        if (bareMap) {
            bareMap = false
            return true
        }
        if (packManagerOpen) {
            closePackManager()
            return true
        }
        if (sheet != Sheet.None) {
            if (wideLayout) {
                val anchor = aiReturnAnchor
                aiReturnAnchor = null
                if (anchor != null) openDetail(anchor) else clearDetail()
            } else {
                closeSheet()
            }
            return true
        }
        if (screen != AtlasScreen.Chronicle) {
            screen = AtlasScreen.Chronicle
            clearDetail()
            return true
        }
        return false
    }

    fun jumpToYear(year: Int) {
        timeline.seek(year)
        if (!wideLayout && sheet is Sheet.City) cityPeek = true
    }

    fun exitCityPeek() { cityPeek = false }

    /**
     * 应用内/外部深链统一跳转入口：?year=&place= → 跳年份 + 打开地点详情。
     * 返回 false 表示链接无法识别（调用方据此提示）。
     */
    fun applyDeepLink(uri: String): Boolean {
        val t = DeepLinkParser.parse(uri)
        if (t == null || !t.isValid) {
            deepLinkNotice = "链接无法识别：请检查是否为 yuji://atlas?year=…&place=…、" +
                "?persons=甲,乙、?event=qintongyi、?pass=hangu 或 ?probe=经度,纬度"
            return false
        }
        t.personKey?.takeIf { t.isPerson }?.let { key ->
            clearDetail()
            if (!openPerson(key)) {
                deepLinkNotice = "人物不存在：$key"
                return false
            }
            deepLinkNotice = "人物行迹：${repo.findPerson(key)?.zh ?: key}"
            return true
        }
        t.eventKey?.takeIf { t.isEvent }?.let { key ->
            screen = AtlasScreen.Chronicle
            clearDetail()
            if (!openEventStory(key)) {
                deepLinkNotice = "事件行迹不存在：$key（可用 ${repo.stories().joinToString(" / ") { it.key }}）"
                return false
            }
            deepLinkNotice = "事件行迹：${eventJourney.story()?.zh ?: key} · ${eventJourney.size()} 站"
            return true
        }
        if (t.isMulti) {
            val resolved = t.persons.map { repo.findPerson(it)?.key ?: it }.distinct()
            multiPersons = resolved
            if (!startMultiJourney()) {
                deepLinkNotice = "并看失败：至少需要 2 人，且每人都要有行迹或史料事件"
                return false
            }
            screen = AtlasScreen.Chronicle
            clearDetail()
            openMultiJourney()
            deepLinkNotice = "多人并看：${multiJourney.tracks().joinToString(" × ") { it.nameZh }}" +
                " · 同途 ${multiJourney.sharedCount()} 站"
            return true
        }
        t.passKey?.takeIf { t.isPass }?.let { key ->
            val pass = repo.passes().firstOrNull { it.key == key }
            if (pass == null) {
                deepLinkNotice = "关隘不存在：$key"
                return false
            }
            screen = AtlasScreen.Chronicle
            clearDetail()
            timeline.seek(pass.focusYear)
            openDetail(Sheet.PassDetail(key))
            deepLinkNotice = null
            return true
        }
        t.polityKey?.takeIf { t.isPolity }?.let { key ->
            val polity = repo.polities().firstOrNull { it.key == key }
            if (polity == null) {
                deepLinkNotice = "政权档案不存在：$key"
                return false
            }
            screen = AtlasScreen.Chronicle
            clearDetail()
            polityFocusYear(key)?.let { timeline.seek(it) }
            openDetail(Sheet.Polity(key))
            deepLinkNotice = null
            return true
        }
        val probeLon = t.probeLon
        val probeLat = t.probeLat
        if (t.isProbe && probeLon != null && probeLat != null) {
            t.years.firstOrNull()?.let { timeline.seek(it) }
            screen = AtlasScreen.Chronicle
            clearDetail()
            pendingProbe = MapLongPress(
                x = 0f, y = 0f, marker = null,
                lon = probeLon, lat = probeLat,
                openEra = true,
            )
            deepLinkNotice = null
            return true
        }
        timeline.seek(t.years.first())
        screen = AtlasScreen.Chronicle
        clearDetail()
        val place = t.places.first()
        val target = resolvePlaceTarget(repo, place)
        openDetail(Sheet.City(target))
        deepLinkNotice = if (t.years.size > 1)
            "这条链接含 ${t.years.size} 站，当前显示首站「$target」；完整行迹请在「探索」页查看。"
        else null
        return true
    }

    private companion object {
        const val INTRO_SEEN_KEY = "ui.introSeen"
    }
}

/**
 * `?place=` 的落点：先把古地名归一（黄州 → 今黄冈），再匹配 cities。
 */
internal fun resolvePlaceTarget(repo: AtlasRepository, place: String): String {
    repo.resolveCityName(place)?.let { return it }
    val gaz = repo.findPlace(place)
    val city = repo.cities().firstOrNull { it.modern == place || place in it.descZh }
    return when {
        city != null -> city.modern
        gaz != null -> repo.resolveCityName(gaz.modern) ?: gaz.modern
        else -> place
    }
}

private data class ShellUiState(
    val screen: AtlasScreen,
    val listCollapsed: Boolean,
    val exploreOpen: Boolean,
    val exploreTab: Int,
    val bareMap: Boolean,
)

private val ShellUiStateSaver = listSaver<ShellUiState, Any>(
    save = { listOf(it.screen, it.listCollapsed, it.exploreOpen, it.exploreTab, it.bareMap) },
    restore = {
        ShellUiState(
            screen = it[0] as AtlasScreen,
            listCollapsed = it[1] as Boolean,
            exploreOpen = it[2] as Boolean,
            exploreTab = it[3] as Int,
            bareMap = it[4] as Boolean,
        )
    },
)

@Composable
fun rememberAppState(repo: AtlasRepository, speaker: Speaker = NoSpeaker): AppState {
    val savedYear = rememberSaveable { mutableStateOf<Int?>(null) }
    val savedShell = rememberSaveable(stateSaver = ShellUiStateSaver) {
        mutableStateOf(
            ShellUiState(
                screen = AtlasScreen.Chronicle,
                listCollapsed = true,
                exploreOpen = true,
                exploreTab = AppState.ExploreTab.Story.ordinal,
                bareMap = false,
            ),
        )
    }
    val state = remember(repo, speaker) {
        AppState(repo, speaker).also { s ->
            savedYear.value?.let { s.timeline.seek(it) }
            val shell = savedShell.value
            s.screen = shell.screen
            s.toggleExplorePane(shell.exploreOpen)
            s.toggleListPane(shell.listCollapsed)
            s.exploreTab = AppState.ExploreTab.entries[shell.exploreTab.coerceIn(0, AppState.ExploreTab.entries.lastIndex)]
            if (shell.bareMap != s.bareMap) s.toggleBareMap()
        }
    }
    LaunchedEffect(state) {
        snapshotFlow {
            state.timeline.year() to ShellUiState(
                screen = state.screen,
                listCollapsed = state.listPaneCollapsed,
                exploreOpen = state.explorePaneOpen,
                exploreTab = state.exploreTab.ordinal,
                bareMap = state.bareMap,
            )
        }.collect { (year, shell) ->
            savedYear.value = year
            savedShell.value = shell
        }
    }
    return state
}
