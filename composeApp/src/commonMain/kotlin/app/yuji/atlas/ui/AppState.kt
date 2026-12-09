package app.yuji.atlas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.async
import app.yuji.atlas.core.pack.InstallResult
import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackInstaller
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackLoadResult
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackStorage
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.core.pack.PackRejection
import app.yuji.atlas.core.pack.RemotePackEntry
import app.yuji.atlas.core.pack.TranslationLoad
import app.yuji.atlas.core.pack.TranslationPackReader
import app.yuji.atlas.core.pack.platformPackStorage
import app.yuji.atlas.ui.text.LocaleResolver
import app.yuji.atlas.ui.text.TranslationOverlay
import app.yuji.atlas.ui.text.systemLocaleTag
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.text.AppLocale
import app.yuji.atlas.ui.text.translate
import app.yuji.atlas.engine.EventJourneyPlayer
import app.yuji.atlas.engine.JourneyPlayer
import app.yuji.atlas.engine.MultiJourneyPlayer
import app.yuji.atlas.engine.QuizEngine
import app.yuji.atlas.engine.TimelineEngine
import app.yuji.atlas.map.MapLayers
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.voice.NoSpeaker
import app.yuji.atlas.voice.Speaker
import app.yuji.atlas.voice.TtsController

/** 集中持有所有引擎实例，供各屏幕共享（单一数据源）。 */
class AppState(val repo: AtlasRepository, speaker: Speaker = NoSpeaker) {

    val timeline: TimelineEngine by lazy { TimelineEngine(repo) }
    val journey: JourneyPlayer by lazy { JourneyPlayer(repo) }
    /** 多人并看：独立状态机，避免与单人播放器共用 index 互相踩。 */
    val multiJourney: MultiJourneyPlayer by lazy { MultiJourneyPlayer(repo) }
    /** 事件行迹：双阵营逐站推进，同样独立于人物播放器。 */
    val eventJourney: EventJourneyPlayer by lazy { EventJourneyPlayer(repo) }
    val quiz: QuizEngine by lazy { QuizEngine(repo) }

    /**
     * M2b：扩展包装载结果。null = 还没读（启动中）；空列表是合法状态（没装任何包）。
     * 只读展示用，消费（overlay 合并）在下一小步接进事件读取。
     */
    var packs: PackLoadResult? by mutableStateOf(null)
        private set

    /** 每次装包/换包/启停后递增，触发首屏与平板地图在同一年份下自动重绘。 */
    var packRevision: Int by mutableIntStateOf(0)
        private set

    /**
     * 首轮扩展包是否已装载完（深链等待用）。
     * 包内声明的人物要在 installPackPersons 建好索引后才能 openPerson，
     * 冷启动时深链与装包是并发的，不等这个标志会撞「人物不存在」。
     */
    var packsLoaded by mutableStateOf(false)
        private set

    suspend fun loadPacks() {
        val disabledSnapshot = disabledPackIds
        // 全部磁盘 IO、Gzip 解压与 JSON 反序列化移至后台线程并发执行，避免阻塞首帧主线程
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val result = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
            val enabledPacks = result.packs.filter { it.id !in disabledSnapshot }
            val content = PackContent(repo.assets)
            val contentPacks = enabledPacks.filter { it.kind == PackKind.CONTENT }
            val geoCandidates = enabledPacks.filter { it.kind == PackKind.GEOMETRY }
            val transCandidates = enabledPacks.filter { it.kind == PackKind.TRANSLATION }

            kotlinx.coroutines.coroutineScope {
                val contentJobs = contentPacks.map { pack ->
                    async {
                        val eventsJob = async { runCatching { content.events(pack) }.getOrDefault(emptyList()) }
                        val personsJob = async { runCatching { content.persons(pack) }.getOrDefault(emptyList()) }
                        val relationsJob = async { runCatching { content.relations(pack) }.getOrDefault(emptyList()) }
                        val resourcesJob = async { runCatching { content.resources(pack) }.getOrDefault(emptyList()) }
                        val worldSyncJob = async { runCatching { content.worldSync(pack) }.getOrDefault(emptyList()) }
                        val arcsJob = async { runCatching { content.arcs(pack) }.getOrDefault(emptyList()) }
                        val themesJob = async { runCatching { content.themes(pack) }.getOrDefault(emptyList()) }

                        val hintScopes = pack.scope.dynasties.ifEmpty { listOf("*") }
                        val hintsMap = if (pack.guideHints.isEmpty()) emptyMap() else hintScopes.associateWith { pack.guideHints }
                        Triple(
                            PackEvents(pack, eventsJob.await()),
                            PackPersons(pack, personsJob.await()),
                            app.yuji.atlas.data.NarrativeOverlay(
                                relations = relationsJob.await(),
                                resources = resourcesJob.await(),
                                worldSync = worldSyncJob.await(),
                                arcs = arcsJob.await(),
                                themes = themesJob.await(),
                                guideHints = hintsMap,
                                mergeMode = pack.merge,
                                priority = pack.priority,
                            ),
                        )
                    }
                }
                val geoJobs = geoCandidates.map { pack ->
                    async {
                        val slices = runCatching { content.geometry(pack) }.getOrDefault(emptyList())
                        if (slices.isEmpty()) null else pack to slices
                    }
                }
                val transJob = async {
                    val reader = TranslationPackReader(repo.assets)
                    val translations = mutableMapOf<String, String>()
                    val rejects = mutableListOf<PackRejection>()
                    for (pack in transCandidates) {
                        when (val load = reader.load(pack)) {
                            is TranslationLoad.Ok -> translations.putAll(load.entries)
                            is TranslationLoad.Rejected -> rejects += PackRejection(pack.id, listOf(load.reason))
                        }
                    }
                    translations to rejects
                }
                val contentTriples = contentJobs.map { it.await() }
                val geometryPacks = geoJobs.mapNotNull { it.await() }
                val (translations, translationRejects) = transJob.await()
                PackLoadBundle(
                    result = if (translationRejects.isNotEmpty()) {
                        result.copy(rejected = result.rejected + translationRejects)
                    } else {
                        result
                    },
                    events = contentTriples.map { it.first },
                    persons = contentTriples.map { it.second },
                    overlays = contentTriples.map { it.third },
                    geometries = geometryPacks,
                    translations = translations,
                )
            }
        }

        packs = loaded.result
        repo.installPackEvents(loaded.events)
        repo.installPackPersons(loaded.persons)
        app.yuji.atlas.data.NarrativeIndex.installPackOverlays(loaded.overlays)
        repo.installPackGeometries(loaded.geometries)
        TranslationOverlay.install(loaded.translations)
        packRevision++
        packsLoaded = true
    }

    /** 语言包实际覆盖的界面条目数（设置页展示用）。 */
    val packTranslationCount: Int get() = TranslationOverlay.size

    /**
     * 批次 H21：旁白。引擎由平台入口注入（Android 的 TextToSpeech / iOS 的 AVSpeechSynthesizer），
     * 默认 [NoSpeaker]——JVM 单测与预览里它就是个空操作，不会真出声。
     */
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

    /** 手机走抽屉、平板走右栏：同一入口同时更新两种容器，避免平板点了没反应。 */
    fun openMultiSelect() { openDetail(Sheet.MultiSelect) }
    fun openMultiJourney() { openDetail(Sheet.MultiJourney) }

    /** 单人深链/外部入口：切到年谱、跳首站年份、打开人物行迹抽屉（网页 ?person= 同协议）。 */
    fun openPerson(key: String): Boolean {
        val p = repo.findPerson(key) ?: return false
        // 故事也在 PERSON_PROFILES 索引里；?person=qintongyi 这类链接按事件行迹处理，
        // 不能再打开一个「暂无行迹」的人物抽屉。
        if (p.isStory) return openEventStory(p.key)
        screen = AtlasScreen.Chronicle
        val journey = repo.journeyForPerson(p.key)
        // 批次 F3：人物行迹与事件沙盘共用视窗聚焦。此前只跳首站年份、不收窗——
        // 苏轼 1056→1101 的行迹落在全域 403–1948 的滑轨上，一站只有几像素，播放时
        // 年份卡在跳、滑块几乎不动。先收窗再跳年（顺序反了会被旧视窗 20 年下限推回）。
        // 无正式行迹的人物退用 span（生卒年），仍比全域有用；两者都空则不动视窗。
        val years = journey?.stops?.map { it.year }.orEmpty().ifEmpty { p.span }
        focusTimelineOn(years)
        val y = journey?.stops?.firstOrNull()?.year ?: p.span.firstOrNull()
        if (y != null) timeline.seek(y)
        // 批次 H1：只开详情，选中由详情派生（此前还要再写一次 select，漏写就是「平板点了没反应」）
        openDetail(Sheet.Person(p.key))
        return true
    }

    /**
     * 从事件当前站跳到出场人物：手机在事件抽屉上再压一层人物抽屉，返回即回事件；
     * 平板没有抽屉栈，记下 eventReturnKey，让 PersonDetailPanel 给出「返回事件行迹」。
     */
    var eventReturnKey: String? by mutableStateOf(null)
        private set

    fun openEventActor(personKey: String, switchScreen: Boolean = false): Boolean {
        val p = repo.findPerson(personKey) ?: return false
        if (p.isStory) return false
        val fromEvent = eventJourney.story()?.key
        // 平板没有抽屉栈：切到人物页，由 PersonDetailPanel 提供「返回事件行迹」；
        // 手机保持在年谱页，在事件抽屉上再压一层人物抽屉。
        if (switchScreen) screen = AtlasScreen.Persons
        openDetail(Sheet.Person(p.key))
        // openDetail 会清掉上一次的事件返回标记，这里再写本次的来源
        eventReturnKey = fromEvent
        return true
    }

    /**
     * 事件行迹：手机抽屉、平板右栏同一入口。
     * [reset] 默认从第一站开始；从出场人物返回时传 false，保留用户已经走到的那一站。
     */
    fun openEventStory(key: String, reset: Boolean = true): Boolean {
        val same = eventJourney.story()?.key == key
        if (!same || reset) {
            if (!eventJourney.load(key)) return false
        }
        eventReturnKey = null
        // 事件行迹的主角是地图上的攻守路线：手机从人物页进入也要切回年谱，
        // 否则抽屉盖在人物列表上，看不到任何一站的行军。
        screen = AtlasScreen.Chronicle
        // 先把视窗收到事件起止年，再跳当前站：顺序反了会被旧视窗的 20 年下限推回来
        focusTimelineOn(eventJourney.stops().map { it.year })
        eventJourney.currentStop()?.let { timeline.seek(it.year) }
        openDetail(Sheet.EventStory(key))
        return true
    }

    /**
     * 批次 D1：事件总览。手机走抽屉（事件此前只能从人物页第二屏进入，发现成本过高）；
     * 平板左栏本就列出全部五条，不需要再开一页，故这里只推抽屉。
     */
    fun openEvents() { openSheet(Sheet.Events) }

    /**
     * 批次 H12：政权档案抽屉。定位年份取 `(from + to) / 2`——政权的起讫两端都是
     * 「刚立/将亡」的临界点，中点才代表它真正存在的那些年。
     */
    fun openPolity(key: String) { openDetail(Sheet.Polity(key)) }

    /** 政权档案的定位年（`Sheet.Polity` 与 `PolitySheet` 共用，避免两处各算一遍）。 */
    fun polityFocusYear(key: String): Int? {
        val p = repo.bundleForMeta().lore.polities.firstOrNull { it.key == key } ?: return null
        return (p.from + p.to) / 2
    }

    var screen: AtlasScreen by mutableStateOf(AtlasScreen.Chronicle)
    /** 平板右侧探索工作台页签（M9 · WP-27）。 */
    enum class ExploreTab(val labelZh: String) {
        // 字面量用命名参数挂 labelZh：i18n 门禁据此认领「渲染处 state.text(tab.labelZh)」，
        // 否则这三个页签名在覆盖率里是假的未路由。
        Story(labelZh = "脉络故事"),
        Relations(labelZh = "人物关系"),
        Guide(labelZh = "AI 导游"),
    }

    /**
     * 平板三栏的左列表可折叠：320dp 固定列在 1024dp 屏上吃掉近四成宽度，
     * 而平板的主角是地图（用户反馈「太占地方」）。折叠状态放这里，切页签不丢。
     */
    // 原型平板首屏没有左列表：默认收起，需要时再从侧轨打开。
    var listPaneCollapsed: Boolean by mutableStateOf(true)

    /**
     * M9（WP-27）：平板右侧持久化探索工作台（360dp）。
     * 严格与左列表互斥：打开右栏自动收起左栏，展开左栏自动收起右栏，
     * 保证 1024dp 横屏地图恒占 ≥ 55% 视口宽度。
     */
    // 原型平板首屏右侧工作台是展开的。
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

    /** M8（WP-25）：用户手动停用的数据包 id 集合（持久化到 Preferences，随时可恢复）。 */
    var disabledPackIds: Set<String> by mutableStateOf(
        app.yuji.atlas.data.Preferences.getString("packs.disabled")
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty(),
    )
        private set

    fun togglePackEnabled(packId: String, enabled: Boolean) {
        disabledPackIds = if (enabled) disabledPackIds - packId else disabledPackIds + packId
        app.yuji.atlas.data.Preferences.putString("packs.disabled", disabledPackIds.sorted().joinToString(","))
    }

    var packCatalogUrl: String by mutableStateOf(
        app.yuji.atlas.data.Preferences.getString(PACK_CATALOG_URL_KEY)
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

    private val packStorage: PackStorage by lazy { platformPackStorage() }
    private val packInstaller: PackInstaller by lazy {
        PackInstaller(app.yuji.atlas.core.ai.platformHttpTransport(), packStorage)
    }

    fun updatePackCatalogUrl(url: String) {
        val cleaned = url.trim().ifEmpty { PackInstaller.DEFAULT_CATALOG_URL }
        packCatalogUrl = cleaned
        app.yuji.atlas.data.Preferences.putString(PACK_CATALOG_URL_KEY, cleaned)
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
            when (val res = packInstaller.install(entry, AtlasRepository.BASE_SCHEMA_VERSION) { packOpMessage = it }) {
                is InstallResult.Installed -> {
                    loadPacks()
                    repo.clearSnapshotCache()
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
                    loadPacks()
                    repo.clearSnapshotCache()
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

    // 交互 S4：深链多站点时的诚实提示（只显示首站，不谎称恢复整条行迹）
    var deepLinkNotice: String? by mutableStateOf(null)

    /**
     * 批次 H5：深链 ?probe=经度,纬度 落下的一次性「此处是什么」探询。
     *
     * 长按是手势，链接表达不了；而这张卡上的每一样东西都只取决于那个坐标，
     * 所以把坐标写进链接，卡就能被重新打开（脚本化截图、分享「看这里」都用它）。
     * 这里只放**意图**：卡片本身是地图屏的局部状态，消费后即清空，避免旋转/重进地图时再弹一次。
     */
    var pendingProbe: app.yuji.atlas.map.MapLongPress? by mutableStateOf(null)

    // 交互 M5：地图相机（缩放/平移）提升到 AppState，切页签不再丢失
    val mapCamera = app.yuji.atlas.map.MapCameraState()

    // 批次4：时间轴视窗（双手柄），切页签跨页保留；拖手柄只改视窗不改当前年份。
    // 年份滑块 valueRange 收窄到视窗内，编年带定位 clamp 到视窗；双击复位到全局年范围。
    /**
     * 批次 H20「只看版图」：藏起年份卡、图例、搜索、书脊与滑轨，只留舆图。
     *
     * 网页版靠浏览器全屏 + 隐藏侧栏做到同一件事；手机上最需要它的时刻是
     * 「这张疆域图我想看清楚」——而首屏四周全是控件。退出按钮常驻右上角，
     * 不靠手势：藏起来的控件没法再点一次「恢复」。
     */
    /**
     * 界面文字：简体 / 繁體。英文要另配一套界面词表，属于下一批。
     *
     * 为什么放在 AppState 而不是 CompositionLocal：要转的不只是 Composable 里的字，
     * 还有无障碍 contentDescription、朗读文本、复制出去的链接文案——它们都在
     * 非 Composable 的地方拼。走一个入口，谁都能调。
     */
    var locale by mutableStateOf(
        // 冷启优先级：上次显式选择 > 系统语言 > 简体。prefs 存枚举 tag，
        // 不存序号——将来加语言档不会因为插入位置而错位。
        LocaleResolver.resolve(
            app.yuji.atlas.data.Preferences.getString(LOCALE_KEY),
            systemLocaleTag(),
        ),
    )
        private set

    // 不能叫 setLocale：`var locale` 的私有 setter 在 JVM 上就是 setLocale，
    // 会撞成 Platform declaration clash（朗读那个 enabled 已经踩过一次）。
    fun chooseLocale(next: AppLocale) {
        locale = next
        app.yuji.atlas.data.Preferences.putString(LOCALE_KEY, next.tag)
    }

    private companion object {
        /** 首次引导是否已看过（一次性的，跨进程记住；v0.4 首屏体验收口）。 */
        const val INTRO_SEEN_KEY = "ui.introSeen"
        const val LOCALE_KEY = "ui.locale"
        const val PACK_CATALOG_URL_KEY = "packs.catalog.url"
        const val AI_PROFILE_KEY = "ai.profile.v1"
        const val AI_PROFILES_KEY = "ai.profiles.v1"
        const val AI_ACTIVE_PROFILE_KEY = "ai.profile.active"
    }

    private val aiJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val secretStore by lazy { app.yuji.atlas.core.platformSecretStore() }
    private val aiProfileListSerializer = kotlinx.serialization.builtins.ListSerializer(
        app.yuji.atlas.core.ai.AiEndpointProfile.serializer(),
    )

    /** M7（WP-22）：已保存的多套 AI 端点配置（支持一键切换云端 / 本地模型）。 */
    var aiProfiles: List<app.yuji.atlas.core.ai.AiEndpointProfile> by mutableStateOf(loadAiProfiles())
        private set

    /** 当前生效的 AI 端点配置。 */
    var aiProfile: app.yuji.atlas.core.ai.AiEndpointProfile by mutableStateOf(resolveInitialActiveProfile())
        private set

    /**
     * review P1：AI 导游会话不再挂在组合的 `remember` 上。
     * 切页签 / 收起工作台 / 缩到单栏都会让 AI 页离开组合，此前对话与生成中的回答一起丢失；
     * 现在三个宿主（平板工作台、平板浮层、手机抽屉）共用这一份会话。
     */
    val aiGuide = AiGuideConversation()

    private fun loadAiProfiles(): List<app.yuji.atlas.core.ai.AiEndpointProfile> {
        val rawList = app.yuji.atlas.data.Preferences.getString(AI_PROFILES_KEY)
        if (!rawList.isNullOrBlank()) {
            runCatching {
                val decoded = aiJson.decodeFromString(aiProfileListSerializer, rawList)
                if (decoded.isNotEmpty()) return decoded
            }
        }
        return listOf(loadLegacySingleAiProfile())
    }

    private fun loadLegacySingleAiProfile(): app.yuji.atlas.core.ai.AiEndpointProfile {
        val raw = app.yuji.atlas.data.Preferences.getString(AI_PROFILE_KEY)
        if (!raw.isNullOrBlank()) {
            runCatching {
                return aiJson.decodeFromString(app.yuji.atlas.core.ai.AiEndpointProfile.serializer(), raw)
            }
        }
        return app.yuji.atlas.core.ai.AiEndpointProfile.fromPreset(
            id = "default",
            preset = app.yuji.atlas.core.ai.AiProviderPreset.OPENAI_COMPAT,
        )
    }

    private fun resolveInitialActiveProfile(): app.yuji.atlas.core.ai.AiEndpointProfile {
        val activeId = app.yuji.atlas.data.Preferences.getString(AI_ACTIVE_PROFILE_KEY)
        return aiProfiles.firstOrNull { it.id == activeId } ?: aiProfiles.first()
    }

    private fun persistAiProfiles(list: List<app.yuji.atlas.core.ai.AiEndpointProfile>, active: app.yuji.atlas.core.ai.AiEndpointProfile) {
        aiProfiles = list
        aiProfile = active
        app.yuji.atlas.data.Preferences.putString(AI_PROFILES_KEY, aiJson.encodeToString(aiProfileListSerializer, list))
        app.yuji.atlas.data.Preferences.putString(AI_ACTIVE_PROFILE_KEY, active.id)
        app.yuji.atlas.data.Preferences.putString(
            AI_PROFILE_KEY,
            aiJson.encodeToString(app.yuji.atlas.core.ai.AiEndpointProfile.serializer(), active),
        )
    }

    fun selectAiProfile(profileId: String) {
        val target = aiProfiles.firstOrNull { it.id == profileId } ?: return
        persistAiProfiles(aiProfiles, target)
    }

    fun addAiProfile(
        preset: app.yuji.atlas.core.ai.AiProviderPreset = app.yuji.atlas.core.ai.AiProviderPreset.DEEPSEEK,
    ): app.yuji.atlas.core.ai.AiEndpointProfile {
        val existingIds = aiProfiles.map { it.id }.toSet()
        var idx = aiProfiles.size + 1
        var candidateId = "profile_${preset.name.lowercase()}_$idx"
        while (candidateId in existingIds) {
            idx++
            candidateId = "profile_${preset.name.lowercase()}_$idx"
        }
        val created = app.yuji.atlas.core.ai.AiEndpointProfile.fromPreset(
            id = candidateId,
            preset = preset,
            label = "${preset.labelZh} #$idx",
        )
        persistAiProfiles(aiProfiles + created, created)
        return created
    }

    fun deleteAiProfile(profileId: String): Boolean {
        if (aiProfiles.size <= 1) return false
        val target = aiProfiles.firstOrNull { it.id == profileId } ?: return false
        secretStore.clear(target.profileKeyId())
        val remaining = aiProfiles.filterNot { it.id == profileId }
        val nextActive = if (aiProfile.id == profileId) remaining.first() else aiProfile
        persistAiProfiles(remaining, nextActive)
        return true
    }

    fun currentAiToken(profile: app.yuji.atlas.core.ai.AiEndpointProfile = aiProfile): String? {
        val perProfile = secretStore.get(profile.profileKeyId())?.takeIf { it.isNotBlank() }
        if (perProfile != null) return perProfile
        // 仅默认配置向下兼容 v0.2 旧键，避免多配置间误串密钥
        return if (profile.id == "default") {
            secretStore.get(app.yuji.atlas.core.SecretStore.LLM_API_KEY)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    fun hasAiConfigured(profile: app.yuji.atlas.core.ai.AiEndpointProfile = aiProfile): Boolean {
        val validEndpoint = profile.validate().isEmpty()
        if (!validEndpoint) return false
        return profile.preset == app.yuji.atlas.core.ai.AiProviderPreset.OLLAMA || !currentAiToken(profile).isNullOrBlank()
    }

    fun saveAiProfile(
        next: app.yuji.atlas.core.ai.AiEndpointProfile,
        newToken: String? = null,
        clearToken: Boolean = false,
    ) {
        val updatedList = if (aiProfiles.any { it.id == next.id }) {
            aiProfiles.map { if (it.id == next.id) next else it }
        } else {
            aiProfiles + next
        }
        persistAiProfiles(updatedList, next)
        if (clearToken) {
            secretStore.clear(next.profileKeyId())
            if (next.id == "default") {
                secretStore.clear(app.yuji.atlas.core.SecretStore.LLM_API_KEY)
            }
        } else if (!newToken.isNullOrBlank()) {
            val trimmed = newToken.trim()
            secretStore.put(next.profileKeyId(), trimmed)
            if (next.id == "default") {
                secretStore.put(app.yuji.atlas.core.SecretStore.LLM_API_KEY, trimmed)
            }
        }
    }

    fun createAiProvider(profile: app.yuji.atlas.core.ai.AiEndpointProfile = aiProfile): app.yuji.atlas.core.ai.OpenAiCompatibleLlmProvider =
        app.yuji.atlas.core.ai.OpenAiCompatibleLlmProvider(
            profile = profile,
            credentialProvider = { currentAiToken(profile) },
        )

    internal fun buildAiToolRegistry(): app.yuji.atlas.core.ai.ToolRegistry {
        val corePkg = object : app.yuji.atlas.core.ai.AtlasToolPackage {
            override val id = "core-atlas"
            override fun tools() = app.yuji.atlas.core.ai.AtlasQueryTools(repo).all()
        }
        return app.yuji.atlas.core.ai.ToolPackageRegistry(
            listOf(corePkg, app.yuji.atlas.core.ai.NarrativeToolPackage()),
        ).buildRegistry(
            setOf(
                app.yuji.atlas.core.pack.Dimension.EVENTS,
                app.yuji.atlas.core.pack.Dimension.PERSONS,
                app.yuji.atlas.core.pack.Dimension.RELATIONS,
                app.yuji.atlas.core.pack.Dimension.WORLD_SYNC,
            ),
        )
    }

    internal fun buildAnchorValidator(): app.yuji.atlas.core.ai.AnchorValidator =
        app.yuji.atlas.core.ai.AnchorValidator { kind, id ->
            when (kind) {
                app.yuji.atlas.core.ai.CitationKind.EVENT -> repo.bundleForMeta().lore.events.any { it.id == id }
                app.yuji.atlas.core.ai.CitationKind.PERSON -> repo.findPerson(id) != null
                app.yuji.atlas.core.ai.CitationKind.PLACE -> repo.findPlace(id) != null
                app.yuji.atlas.core.ai.CitationKind.CITY -> repo.cities().any { it.modern == id }
                app.yuji.atlas.core.ai.CitationKind.PASS -> repo.passes().any { it.key == id }
                app.yuji.atlas.core.ai.CitationKind.POLITY -> repo.bundleForMeta().lore.polities.any { it.key == id }
                app.yuji.atlas.core.ai.CitationKind.SNAPSHOT -> repo.snapshots().any { it.name == id }
            }
        }

    fun createAiOrchestrator(): app.yuji.atlas.core.ai.AiOrchestrator {
        val provider: app.yuji.atlas.core.ai.LlmProvider =
            if (hasAiConfigured()) createAiProvider() else app.yuji.atlas.core.ai.NoLlm
        return app.yuji.atlas.core.ai.AiOrchestrator(
            registry = buildAiToolRegistry(),
            provider = provider,
            anchorValidator = buildAnchorValidator(),
        )
    }

    fun createHearthGuideSession(
        profile: app.yuji.atlas.core.ai.AiEndpointProfile = aiProfile,
        transport: app.yuji.atlas.core.ai.HttpTransport = app.yuji.atlas.core.ai.platformHttpTransport(),
        initialSnapshotJson: String? = null,
    ): app.yuji.atlas.core.ai.YujiHearthSession =
        app.yuji.atlas.core.ai.YujiHearthSession(
            registry = buildAiToolRegistry(),
            profile = profile,
            apiKeyProvider = { currentAiToken(profile) },
            transport = transport,
            anchorValidator = buildAnchorValidator(),
            sessionId = "yuji-guide-${profile.id}",
            initialSnapshotJson = initialSnapshotJson,
        )

    fun openAiGuide(context: app.yuji.atlas.core.ai.GuideContext, initialQuestion: String = "") {
        val packHints = app.yuji.atlas.data.NarrativeIndex.guideHintsFor(context.dynastyKey.orEmpty())
        val mergedHints = (context.guideHints + packHints).distinct()
        openDetail(Sheet.AiGuide(context.copy(locale = locale.tag, guideHints = mergedHints), initialQuestion))
    }

    fun jumpToCitation(citation: app.yuji.atlas.core.ai.Citation) {
        // 平板右栏是「替换」栈：从 AI 对话点引用跳走后，返回只剩空栏、回不到对话。
        // 记下这段对话，返回/收起时先回到它（手机本来就是压栈，不需要锚点）。
        val anchor = if (wideLayout) sheet as? Sheet.AiGuide else null
        citation.year?.let { y ->
            if (y in repo.yearRange()) timeline.seek(y)
        }
        when (citation.kind) {
            app.yuji.atlas.core.ai.CitationKind.EVENT -> openDetail(Sheet.Event(citation.id))
            app.yuji.atlas.core.ai.CitationKind.PERSON -> openPerson(citation.id)
            app.yuji.atlas.core.ai.CitationKind.CITY -> openDetail(Sheet.City(citation.id))
            app.yuji.atlas.core.ai.CitationKind.PLACE -> searchPlace(citation.id)
            app.yuji.atlas.core.ai.CitationKind.PASS -> openDetail(Sheet.PassDetail(citation.id))
            app.yuji.atlas.core.ai.CitationKind.POLITY -> openPolity(citation.id)
            app.yuji.atlas.core.ai.CitationKind.SNAPSHOT -> clearDetail()
        }
        if (anchor != null) aiReturnAnchor = anchor
    }

    /** 按当前界面文字转一段写死的简体文案。 */
    /**
     * 数据自带的英文（上游 87 条城池、757 条大事都有 en/descEn）。
     *
     * 与 [text] 的区别：那边查的是界面文案词表，这边优先用数据里现成的译文。
     * 英文缺失时回退中文——半句英文配半句中文比整句中文更难读。
     */
    fun dataText(zh: String, en: String?): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En && !en.isNullOrBlank()) en else text(zh)

    /** 大事的地点与正文：英文模式下用上游自带的 siteEn / en。 */
    fun eventSite(ev: app.yuji.atlas.model.LandmarkEvent): String = dataText(ev.site, ev.siteEn)

    fun eventBody(ev: app.yuji.atlas.model.LandmarkEvent): String = dataText(ev.zh, ev.en)

    /** 年份：英文模式写 221 BCE / 1948 CE，中文走全站唯一的 yearLabel。 */
    fun yearText(year: Int): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) {
            if (year < 0) "${-year} BCE" else "$year CE"
        } else {
            yearLabel(year)
        }

    /**
     * 大事一行的标题：「年份 · 地点：正文」。
     *
     * 批次 H22f：此前这些句子是 `"${yearLabel(ev.year)} · ${ev.site}：${ev.zh}"` 这样的
     * **模板串**，词表里没有对应 key（运行期拼出来的字串永远查不到），于是英文模式下
     * 出现「前 221 · Xianyang：Qin Shi Huang unifies China」——半句中文半句英文。
     * 模板串没法翻译，只能把拼装搬进这里，让分隔符、纪元写法、月份写法都跟着语言走。
     *
     * @param short true 时用「前 221 / 221 BCE」这种短写法（列表里一格放得下）
     * @param withMonth 带上月份（详情页才带，列表里太挤）
     */
    fun eventHeadline(
        ev: app.yuji.atlas.model.LandmarkEvent,
        short: Boolean = false,
        withMonth: Boolean = false,
    ): String {
        val en = locale == app.yuji.atlas.ui.text.AppLocale.En
        val year = if (en || short) {
            if (en) yearText(ev.year) else yearShortLabel(ev.year)
        } else {
            yearLabel(ev.year)
        }
        val month = if (withMonth) {
            app.yuji.atlas.ui.components.EventWhen.monthZh(ev.month)?.let { " · $it" } ?: ""
        } else {
            ""
        }
        val sep = if (en) ": " else "："
        return "$year$month · ${eventSite(ev)}$sep${eventBody(ev)}"
    }

    /**
     * 沿革一行的右侧：「唐 · 679—685」。
     *
     * 中文沿用 yearSpanShort 的紧凑写法（同为公元前时纪元只写一次）；
     * 英文里 `—` 号容易被读成破折号，改用 en dash 并在跨纪元时写全两端。
     */
    fun eraLine(eraZh: String, start: Int, end: Int): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) {
            "$eraZh · ${spanText(start, end)}"
        } else {
            "$eraZh · ${yearSpanShort(start, end)}"
        }

    /**
     * 区间：中文走 yearSpanShort（「前 403—331」），英文走 [spanText]（「403–331 BCE」）。
     *
     * 上一轮就是在这里翻过车：中文分支直接调了只出英文格式的 spanText，
     * 于是中文界面被写成「当前 公元前 206 年 · 同年片 206–203 CE」，
     * 单测与意图门禁全绿、只有 golden 的 rmse 抓到。所以再包一层，让调用点没得选错。
     */
    fun spanLine(start: Int, end: Int): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) spanText(start, end)
        else yearSpanShort(start, end)

    /** 英文的区间写法：跨纪元写全两端，同年只写一次。 */
    fun spanText(start: Int, end: Int): String = when {
        start == end -> yearText(start)
        start < 0 && end < 0 -> "${-start}–${-end} BCE"
        start < 0 -> "${-start} BCE–$end CE"
        else -> "$start–$end CE"
    }

    /** 短年份：中文「前 221」，英文「221 BCE」。列表与页码行用。 */
    fun yearShort(year: Int): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) {
            if (year < 0) "${-year} BCE" else "$year"
        } else {
            yearShortLabel(year)
        }

    /** 多选页的头部：「已选 3 人（至少 2 人）· 苏轼、李白」。 */
    fun selectionLine(count: Int, names: String): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) {
            "$count selected (at least 2) · $names"
        } else {
            "已选 $count 人（至少 2 人）· $names"
        }

    /** 并看页的同世一行：「6 人同世 701—770 · 同途 3 站」。 */
    fun cohortLine(size: Int, first: Int, last: Int, shared: Int): String =
        if (locale == app.yuji.atlas.ui.text.AppLocale.En) {
            "$size lives in ${spanText(first, last)} · $shared stops shared"
        } else {
            "$size 人同世 ${yearSpanShort(first, last)} · 同途 $shared 站"
        }

    fun text(zh: String): String = locale.translate(zh)

    var bareMap by mutableStateOf(false)
        private set

    fun toggleBareMap() { bareMap = !bareMap }

    /** 全局古琴悬浮微播条开关（v0.4 读图伴听，不再占用一级底栏）。 */
    var guqinBarVisible by mutableStateOf(false)
        private set

    fun toggleGuqinBar(open: Boolean = !guqinBarVisible) { guqinBarVisible = open }

    /** 以焦点年份为中心按倍率缩放时间视窗（供单手 －/＋ 缩放按钮与双指手势共用）。 */
    fun zoomTimelineBy(factor: Float, focusYear: Int = timeline.year()): IntRange {
        val global = repo.yearRange()
        val next = app.yuji.atlas.ui.components.TimelineWindow.zoom(
            timelineRange.first,
            timelineRange.last,
            focusYear,
            factor,
            global,
        )
        return setTimelineRange(next.first, next.last)
    }

    var timelineRange by mutableStateOf(repo.yearRange())

    /**
     * 批次H11：只改视窗、不动当前年。
     *
     * 捏合缩放时每秒几十次调用：seek 会触发地图重投影与要素重绘，边捏边重绘在
     * 30 万要素量级上必然掉帧，所以捏合过程只改窗口（编年带跟着拉伸），
     * 手指抬起时才由 [setTimelineRange] 补一次跳年。
     */
    fun previewWindow(start: Int, end: Int): IntRange {
        val global = repo.yearRange()
        val minSpan = app.yuji.atlas.ui.components.TimelineWindow.MIN_SPAN
        var s = start.coerceIn(global.first, global.last - minSpan)
        var e = end.coerceIn(s + minSpan, global.last)
        if (e - s < minSpan) e = s + minSpan
        timelineRange = s..e
        return timelineRange
    }

    /** 批次4：设时间视窗，钳制在全局年内且最小跨度 MIN_SPAN 年。 */
    fun setTimelineRange(start: Int, end: Int): IntRange {
        previewWindow(start, end)
        // 视窗收窄后若当前年落在窗外，把年份拉进窗内，避免年份卡与视窗不一致
        val y = timeline.year()
        if (y !in timelineRange) timeline.seek(y.coerceIn(timelineRange))
        return timelineRange
    }

    /** 批次H11：「朝代」入口——窗口设成该朝槽位并把年份跳到锚点年。 */
    fun zoomToWindow(range: IntRange, anchor: Int): IntRange {
        setTimelineRange(range.first, range.last)
        timeline.seek(anchor)
        return timelineRange
    }

    /** 批次4：双击复位时间视窗到全局年范围。 */
    /**
     * 批次H15：点书脊某一朝 = 把时间窗设成这一朝的区间（再点一次退出到全域）。
     *
     * 为什么把「缩放」挂在这里：真机上双指捏合在这条 3dp 细线上捏不动（用户实测第 1 条），
     * 双击又常常被系统拆成两次单击。而「点书脊某一朝」本来就是用户已经在做的手势，
     * 一根手指、零学习成本、读屏也能用（每一行都有读点），并且让「秦 / 隋 / 五代」
     * 这类窄朝代第一次有了一个确定的进入方式。
     */
    fun enterDynastySlot(index: Int): IntRange {
        val global = repo.yearRange()
        if (index !in app.yuji.atlas.ui.components.ChronicleData.dynasties.indices) return timelineRange
        val slot = app.yuji.atlas.ui.components.TimelineWindow.slotOf(index, global)
        if (timelineRange == slot) {
            resetTimelineRange()
            return timelineRange
        }
        return zoomToWindow(slot, slot.first)
    }

    fun resetTimelineRange() { timelineRange = repo.yearRange() }

    /**
     * 批次 E1：事件聚焦视窗。进沙盘时把时间轴收窄到该事件起止年，退出时还原。
     * 此前看「靖康之变」得先在全域滑块上找准 1127：视窗横跨三千年，一格几十年。
     * 非空表示当前视窗是被事件收窄的（抽屉上会给出「恢复全域」出口）。
     */
    var eventRange: IntRange? by mutableStateOf(null)
        private set
    private var rangeBeforeEvent: IntRange? = null

    /** 聚焦到给定年份集合（事件各站年份）；返回聚焦后的视窗，空集合返回 null 不动。 */
    fun focusTimelineOn(years: List<Int>): IntRange? {
        val valid = years.filter { it != 0 }
        if (valid.isEmpty()) return null
        val lo = valid.min()
        val hi = valid.max()
        // 起止各留一点余量：单年事件（如 1945 受降）也给几年上下文，
        // 小跨度再被 setTimelineRange 的 20 年下限托住，避免手柄挤成一根针。
        val pad = if (hi - lo < 8) 4 else 1
        if (rangeBeforeEvent == null) rangeBeforeEvent = timelineRange
        eventRange = setTimelineRange(lo - pad, hi + pad)
        return eventRange
    }

    /** 退出事件 / 手动「恢复全域」：把视窗还原成进事件之前的那一段。 */
    fun releaseEventRange() {
        val prev = rangeBeforeEvent ?: return
        rangeBeforeEvent = null
        eventRange = null
        timelineRange = prev
    }

    /**
     * 详情栈变化后同步：**栈顶**是人物或事件沙盘才占着时间视窗，其余一律还回去。
     *
     * 只看栈顶是有意的：手机上「人物 → 点开某座城」时，人物那张卡片还压在栈里，
     * 但用户此刻读的是城——若按「栈里还有人」保住视窗，舆图会停在那个人的几十年里、
     * 城池页却没有任何说明（城池页不出聚焦说明条）。平板栈永远只有一条，
     * 于是两种容器在这里又是同一条规则。
     *
     * 不看「有没有行迹」：栈顶是人物就说明用户还在读人物，无行迹的人按生卒年（span）
     * 收的窗同样该留住——旧实现在 `select()` 里另写了一条「Person 一律不撤」，
     * 两处规则不一致，正是这批要收掉的。
     */
    private fun syncEventRange(remaining: List<Sheet>) {
        val top = remaining.lastOrNull()
        val keepsFocus = top is Sheet.EventStory || top is Sheet.Person
        if (!keepsFocus) releaseEventRange()
    }

    // 批次3：地图分层开关（晕渲/疆域/残影/水系/廊道/地标/地名），切页签不丢失
    var mapLayers by mutableStateOf(MapLayers())

    // 批次3：动态增强图层（水系 rivers+lakes / 廊道 corridors），只加载一次，repo 内有界 LRU 缓存
    var hydro: List<GeoFeature> by mutableStateOf(emptyList())
    var corridors: List<GeoFeature> by mutableStateOf(emptyList())

    /** 批次3：并发加载增强图层（幂等；失败留空，地图退化为只有疆域也不崩）。 */
    suspend fun loadExtraLayers() {
        val needHydro = hydro.isEmpty()
        val needCorridors = corridors.isEmpty()
        if (!needHydro && !needCorridors) return
        val (loadedHydro, loadedCorridors) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.coroutineScope {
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

    // UX H0-b：引导是否已展示提升到 AppState，切页签（MapScreen 退出组合）后不重弹。
    // v0.4 性能/体验收口：引导是「第一次使用」的一次性提示，持久化到偏好里——
    // 真机每次冷启动都弹会盖住地图首屏（深链进入还要等它让位），属于首屏体验问题。
    var introShown: Boolean by mutableStateOf(
        app.yuji.atlas.data.Preferences.getString(INTRO_SEEN_KEY) == "1",
    )

    /** 关闭首次引导：同时写偏好，下次冷启动不再弹。 */
    fun dismissIntro() {
        introShown = true
        app.yuji.atlas.data.Preferences.putString(INTRO_SEEN_KEY, "1")
    }

    /**
     * 批次 G3：当前是否「宽屏」布局（平板 / 折叠展开 = 选中驱动右栏，而非手机抽屉栈）。
     *
     * AppState 此前不知道自己落在哪个容器里：每个入口都靠调用方另传 `expanded` / `switchScreen`，
     * 漏传一处就出现「平板点了没反应」「返回回到半路」。布局由 MainShell 每帧写入这一处，
     * 凡是要分容器判断的逻辑（详情栈语义、时间视窗还原、跳年后的处置）都只认它。
     */
    var wideLayout: Boolean by mutableStateOf(false)

    // review P1-12：抽屉改成栈，支持「详情→返回列表」而非一次清空
    private var sheetStack by mutableStateOf(listOf<Sheet>())
    val sheet: Sheet get() = sheetStack.lastOrNull() ?: Sheet.None

    /**
     * review P2：AI 对话里点引用跳转后，返回该回到的那段对话。
     * 平板右栏是替换栈（[openDetail] 里 `listOf(s)`），没有这个锚点，返回只能落到空栏。
     * 任何普通导航都会把它清掉（[openDetail]），只有 [jumpToCitation] 自己会重新设上。
     */
    private var aiReturnAnchor by mutableStateOf<Sheet.AiGuide?>(null)

    /**
     * 非舆图页的选中（古琴曲目、设置子页）：它们不在地图详情栈里，右栏就地渲染。
     * 一旦打开舆图详情就被 [openDetail] 清空——否则关掉详情后会「想起」上一次的曲目页。
     */
    private var pageSelection by mutableStateOf<Selection>(Selection.None)

    /**
     * 批次 H1：选中状态由抽屉栈派生，**不再单独存一份**。
     *
     * 此前 [sheet] 与 selection 是两份并行状态，靠每个入口手工同时写两处
     * （`openSheet(…)` + `select(…)`），漏写或写岔一次就是「平板点了没反应」、
     * 「手机上抽屉与右栏说的不是同一件事」。现在只有栈是源：想知道「选中什么」读这里，
     * 想换选中走 [select] / [openDetail]。
     */
    val selection: Selection get() = sheet.asSelection() ?: pageSelection

    /**
     * 批次 H3：手机沿革页跳年后，城市抽屉是否折成一条「城市回执」。
     * 跳年要看得见版图，但把抽屉整个收掉又会丢掉「我在看哪座城」——折成一条两者都留着。
     */
    var cityPeek: Boolean by mutableStateOf(false)
        private set

    /**
     * 批次 H9：「此地大事」的折叠态，按城记。
     *
     * 折叠本身是 H5 的决定（平板右栏一屏装不下「沿革 + 十几期归属 + 十几条大事」），
     * 但折叠态原先挂在 `remember(modern)` 上——抽屉一关就没了。于是同一座城连看两次，
     * 第一次特意展开的大事，第二次又要重新展一次。「我上次摊开过」是**这座城市**的属性，
     * 不是这一次组合的属性，所以搬到状态层，键是城（[Sheet.City.modern]）。
     *
     * 只活在进程内：这是一次浏览的偏好，不是用户设置——重启后回到「先折叠」是对的，
     * 那才是 H5 定的默认。也正因为如此，不值得进 saveable / 存储。
     */
    private val cityEventsOpen = mutableStateMapOf<String, Boolean>()

    fun isCityEventsOpen(modern: String): Boolean = cityEventsOpen[modern] == true

    fun toggleCityEvents(modern: String) {
        cityEventsOpen[modern] = !isCityEventsOpen(modern)
    }

    /**
     * 打开一个详情。手机压栈（详情 → 返回列表），平板替换（右栏就是「当前选中」）。
     *
     * 平板若也压栈，点十个城市要按十次返回，可平板上从来没有「返回列表」这一步；
     * 反过来手机若只替换，从「城市沿革」列表点进城市再返回就回不到列表了。
     * 容器语义只在这里分一次，其余入口一律调它——这是「两套状态收敛」的落点。
     */
    fun openDetail(s: Sheet) {
        aiReturnAnchor = null
        stopJourneys()
        eventReturnKey = null
        cityPeek = false
        pageSelection = Selection.None
        sheetStack = if (wideLayout) listOf(s) else sheetStack + s
        syncEventRange(sheetStack)
    }

    /** 列表类抽屉（年谱面板 / 城市列表 / 关隘列表 / 地标清单）：与详情共用同一套栈规则。 */
    fun openSheet(s: Sheet) = openDetail(s)

    /**
     * 薄适配：把「换选中」翻译成「开详情」，调用方不必知道容器。
     * [Selection.None] 与古琴曲/设置子页不产生舆图详情，直接换右栏（并清掉舆图详情栈）。
     */
    fun select(s: Selection) {
        val d = s.asDetail()
        if (d != null) { openDetail(d); return }
        aiReturnAnchor = null
        if (sheetStack.isNotEmpty()) sheetStack = emptyList()
        pageSelection = s
        cityPeek = false
        syncEventRange(emptyList())
    }

    /** UX H2：按地名（古名/今名/别名）搜索并打开详情；返回是否找到。 */
    fun searchPlace(query: String): Boolean {
        val p = repo.findPlace(query) ?: return false
        // 打开地点详情：优先用现代名匹配 city，否则以 Place 形式展示（Selection.City 用 name 兜底）
        val city = repo.cities().firstOrNull { it.modern == p.modern }
        openDetail(Sheet.City(if (city != null) p.modern else p.name))
        return true
    }

    /** 任何抽屉切换都停掉全部播放器，避免多个 2.2s LaunchedEffect 同时推进年份。 */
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
            // 回执条属于「那座城的沿革」：出栈后不再成立
            cityPeek = false
            if (next.isEmpty()) pageSelection = Selection.None
            syncEventRange(next)
        }
    }

    /** 交互 M2：通用返回——手机抽屉出栈；平板已无详情时清选中（右栏回到空态），按钮不再点了没反应 */
    fun goBack() {
        if (sheetStack.isNotEmpty()) closeSheet() else select(Selection.None)
    }

    /** 收起全部详情（手机抽屉关闭 / 平板右栏回空态）。 */
    fun clearDetail() {
        aiReturnAnchor = null
        sheetStack = emptyList()
        pageSelection = Selection.None
        cityPeek = false
        stopJourneys()
        syncEventRange(emptyList())
    }
    /**
     * 批次 H10：系统返回键该不该由我们处理。
     *
     * 两种容器对这一下键的期待不一样：
     * - **手机**：抽屉是 `ModalBottomSheet`，它自己挂了返回处理（滑走 + 回调 `onDismissRequest`）。
     *   我们不该抢——抢了就丢掉那条下滑动画，抽屉会「瞬间消失」。手机只在**没有抽屉**时
     *   才需要我们：人在人物/寻址/古琴/设置页时，返回回年谱，而不是把 App 关掉。
     * - **平板**：没有抽屉也没有模态层，右栏详情是**就地替换**的（[openDetail] 里 `wideLayout` 那条），
     *   栈深永远是 1。可「右栏开着详情」在用户眼里就是「我进了一层」，返回该先出这一层。
     *   此前这里没有返回处理，系统直接把 Activity 结束——想退出详情只能去点 ✕ 或换一座城。
     *
     * 返回 false 表示「这一下不归我们」，交回系统按它自己的规矩办（退出 App）。
     *
     * 取代了此前的 `canGoBackInSheet()`（`sheetStack.size > 1`）：那个判据只被测试引用过，
     * 从没接到返回键上，而且它的口径**正是这个 bug 的成因**——「栈深 1」不等于「没有可退的东西」。
     */
    fun handlesSystemBack(): Boolean =
        bareMap || if (sheet != Sheet.None) wideLayout else screen != AtlasScreen.Chronicle

    /**
     * 消费一次系统返回，返回是否吃掉。
     *
     * 顺序就是用户心里的层：**先收最上面那层，收到没有可收的才让 App 退**。
     * 手机抽屉那一支正常走不到（[handlesSystemBack] 已让位给 ModalBottomSheet），
     * 留着是为了「谁调都不出错」——它是栈语义的唯一实现，不该因为一处入口的取舍而分叉。
     */
    fun systemBack(): Boolean {
        // 净图模式是一层「看得见的模式」：这一下键先退出它，而不是直接关 App。
        if (bareMap) {
            bareMap = false
            return true
        }
        if (sheet != Sheet.None) {
            if (wideLayout) {
                // 从 AI 对话跳出去的，这一下先回到对话；否则才是清空右栏。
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

    /**
     * 沿革页两种跳年（归属行 / 大事行）共用一条路。批次 H3：跳完不再把抽屉整个收掉。
     * - 平板：右栏浮层不挡地图，就地留着沿革，只改年份。
     * - 手机：抽屉盖着整张舆图。收掉会丢掉「我在看哪座城」，留全高又看不见版图 ——
     *   折成一条城市回执（[cityPeek]），抬头写清这一刻归谁，点一下就能展开回沿革。
     */
    fun jumpToYear(year: Int) {
        timeline.seek(year)
        if (!wideLayout && sheet is Sheet.City) cityPeek = true
    }

    /** 从回执条回到整页沿革。 */
    fun exitCityPeek() { cityPeek = false }

    /**
     * 应用内/外部深链统一跳转入口：?year=&place= → 跳年份 + 打开地点详情。
     * 返回 false 表示链接无法识别（调用方据此提示）。
     */
    fun applyDeepLink(uri: String): Boolean {
        val t = app.yuji.atlas.engine.DeepLinkParser.parse(uri)
        if (t == null || !t.isValid) {
            // 交互 M3：外部深链失败也要有可见反馈（不再静默）
            deepLinkNotice = "链接无法识别：请检查是否为 yuji://atlas?year=…&place=…、" +
                "?persons=甲,乙、?event=qintongyi、?pass=hangu 或 ?probe=经度,纬度"
            return false
        }
        if (t.isPerson) {
            val key = t.personKey!!
            clearDetail()
            if (!openPerson(key)) {
                deepLinkNotice = "人物不存在：$key"
                return false
            }
            deepLinkNotice = "人物行迹：${repo.findPerson(key)?.zh ?: key}"
            return true
        }
        if (t.isEvent) {
            val key = t.eventKey!!
            screen = AtlasScreen.Chronicle
            clearDetail()
            if (!openEventStory(key)) {
                deepLinkNotice = "事件行迹不存在：$key（可用 qintongyi / chuhan / anshi / jingkang / changzheng）"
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
        if (t.isPass) {
            val key = t.passKey!!
            val pass = repo.passes().firstOrNull { it.key == key }
            if (pass == null) {
                // 不静默开一张「未找到关隘」的空卡：链接是从别处拿来的，收的人要知道
                // 是这条链接坏了还是自己点错了。
                deepLinkNotice = "关隘不存在：$key"
                return false
            }
            screen = AtlasScreen.Chronicle
            clearDetail()
            // 落到 focusYear 而不是「保持当前年」：关隘有 appear/vanish，落在区间外时
            // 卡片在讲一座地图上没有的关（复制这条链接的人看到的是它在的年份）。
            timeline.seek(pass.focusYear)
            openDetail(Sheet.PassDetail(key))
            deepLinkNotice = null
            return true
        }
        if (t.isPolity) {
            val key = t.polityKey!!
            val polity = repo.bundleForMeta().lore.polities.firstOrNull { it.key == key }
            if (polity == null) {
                deepLinkNotice = "政权档案不存在：$key"
                return false
            }
            screen = AtlasScreen.Chronicle
            clearDetail()
            // 落点取 (from + to) / 2：起讫两端都是「刚立/将亡」的临界点，中点才代表它真正存在的那些年。
            polityFocusYear(key)?.let { timeline.seek(it) }
            openDetail(Sheet.Polity(key))
            deepLinkNotice = null
            return true
        }
        if (t.isProbe) {
            t.years.firstOrNull()?.let { timeline.seek(it) }
            screen = AtlasScreen.Chronicle
            clearDetail()
            // openEra：卡片一出现就把「历代归属」摊开、并且不再 4s 自散——
            // 从链接进来的人看到的是别人指给他的一处地方，这张卡就是全部内容，
            // 自己跑掉等于把链接的内容删了。收起仍可点地图空白或「收起」。
            pendingProbe = app.yuji.atlas.map.MapLongPress(
                x = 0f, y = 0f, marker = null,
                lon = t.probeLon!!, lat = t.probeLat!!,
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
        // 交互 S4：多站点链接诚实提示（避免对方以为能看到整条行迹）
        deepLinkNotice = if (t.years.size > 1)
            "这条链接含 ${t.years.size} 站，当前显示首站「$target」；完整行迹请在「探索」页查看。"
        else null
        return true
    }
}

/**
 * `?place=` 的落点：先把古地名归一（黄州 → 今黄冈），再匹配 cities。
 *
 * 批次 H8：从 [AppState.applyDeepLink] 里提出来，因为城市卡开始**生成**这种链接了。
 * 「写得出去」和「解得回来」互为逆运算，这两半必须能被同一条测试钉住——留在
 * Compose 类的方法体里就只能靠真机上点，而点错了也不报错，只是开出一张同名空卡。
 *
 * 顺序是有意的：cities 优先。两处都命中时，`Sheet.City` 要的是 cities 的 modern
 * （卡片上一整套沿革都挂在它上面），gazetteer 只是古地名的兜底。
 * 都对不上就原样返回：宁可开一张「暂无沿革资料」的空卡并让标题写着用户点的名字，
 * 也不要悄悄换到一座名字相近的城。
 *
 * 批次 H12 补第 0 步：先按城池名归一（`resolveCityName`）。因为 gazetteer 的 `modern`
 * 带省名（`河南洛阳`），旧代码拿它当 `Sheet.City` 的 modern 会开出一张查不到沿革的空卡
 * ——「城市在列表里点得开、从深链进来却是空的」就是这么来的。
 */
internal fun resolvePlaceTarget(repo: AtlasRepository, place: String): String {
    repo.resolveCityName(place)?.let { return it }
    val gaz = repo.findPlace(place)
    val city = repo.cities().firstOrNull { it.modern == place || place in it.descZh }
    return when {
        city != null -> city.modern
        // 兜底值是 gaz.modern 而不是 gaz.name：黄州的 modern 是「黄冈」，
        // 卡片标题应该跟着今名走（cities 里查得到就用 cities，查不到就用它）。
        gaz != null -> repo.resolveCityName(gaz.modern) ?: gaz.modern
        else -> place
    }
}

private data class PackLoadBundle(
    val result: PackLoadResult,
    val events: List<PackEvents>,
    val persons: List<PackPersons>,
    val overlays: List<app.yuji.atlas.data.NarrativeOverlay>,
    val geometries: List<Pair<app.yuji.atlas.core.pack.PackManifest, List<app.yuji.atlas.core.pack.PackGeometrySlice>>>,
    val translations: Map<String, String>,
)

/**
 * 跨 Activity 重建（旋转 / 分屏缩放）保活的骨架状态。
 *
 * 此前只保年份：转一下屏，页签、左右栏、工作台页签、净图全回到默认值。
 * 抽屉栈不在此列（Sheet 形态太多，保活代价大于收益），但「我看的是哪一页、哪几栏」应当保留。
 */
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
    // review P1-10：年份跨旋转保活（重建 TimelineEngine 后恢复）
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
    return remember(repo, speaker) {
        AppState(repo, speaker).also { state ->
            savedYear.value?.let { state.timeline.seek(it) }
            val shell = savedShell.value
            state.screen = shell.screen
            // 先工作台再左列表：toggleExplorePane(true) 会强制收起左列表，
            // 反过来会被 toggleListPane(false) 又把工作台关掉。
            state.toggleExplorePane(shell.exploreOpen)
            state.toggleListPane(shell.listCollapsed)
            state.exploreTab = AppState.ExploreTab.entries[shell.exploreTab]
            if (shell.bareMap != state.bareMap) state.toggleBareMap()
        }
    }.also { state ->
        // 每次重组同步当前状态到 saveable 容器
        savedYear.value = state.timeline.year()
        savedShell.value = ShellUiState(
            screen = state.screen,
            listCollapsed = state.listPaneCollapsed,
            exploreOpen = state.explorePaneOpen,
            exploreTab = state.exploreTab.ordinal,
            bareMap = state.bareMap,
        )
    }
}
