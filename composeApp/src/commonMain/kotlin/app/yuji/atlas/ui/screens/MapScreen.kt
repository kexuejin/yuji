package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.async
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.map.AtlasMapView
import app.yuji.atlas.map.MapLongPress
import app.yuji.atlas.map.MapMarker
import app.yuji.atlas.map.buildMarkers
import app.yuji.atlas.voice.NarrationPlan
import app.yuji.atlas.map.fmtKm
import app.yuji.atlas.map.toSheet
import app.yuji.atlas.map.MapLayers
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import androidx.compose.foundation.shape.RoundedCornerShape
import com.composables.icons.lucide.Crosshair
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.List
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.Music2
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.X
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.PaperIsland
import app.yuji.atlas.ui.components.ShareLink
import app.yuji.atlas.ui.components.WorldSyncCapsule
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 地图主屏：全屏自绘舆图 + 悬浮控件。
 * 「打开就知道该做什么」：首屏给当前年份/朝代 + 一句引导 + 「拖动时间轴」入口。
 */
@Composable
fun MapScreen(state: AppState) {
    // UX H0-b：引导状态提升到 AppState（进程级），切页签退出组合后不重弹
    val showIntro = !state.introShown

    // 横竖屏适配：横屏（宽屏）隐藏首次引导、时间轴胶囊收窄，做「沉浸全图」；
    // 竖屏为默认布局。用 BoxWithConstraints 判据，零新增依赖。
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val isLandscape = maxWidth > maxHeight
        MapScreenContent(state, showIntro, { state.dismissIntro() }, isLandscape)
    }
}

// `androidx.compose.ui.backhandler.BackHandler` 目前仍是实验 API（与 MainShell.kt 同款 OptIn）。
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MapScreenContent(state: AppState, showIntro: Boolean, onIntroDismiss: () -> Unit, isLandscape: Boolean) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // 自绘地图层：当前快照 + 上一快照作朱砂残影（分片懒加载，修复 OOM）
        val year = state.timeline.year()
        val loaded = remember { mutableStateOf<Pair<app.yuji.atlas.model.Snapshot?, app.yuji.atlas.model.Snapshot?>>(null to null) }
        // UX M4：快照加载失败要有原因与出路，不做白纸
        val loadError = remember { mutableStateOf<String?>(null) }
        val mapLoading = remember { mutableStateOf(false) }
        val retryTrigger = remember { mutableIntStateOf(0) }
        // 批次3：增强图层（水系/廊道）只加载一次，repo 内有界 LRU 缓存
        LaunchedEffect(Unit) { state.loadExtraLayers() }
        LaunchedEffect(year, retryTrigger.intValue, state.packRevision) {
            val meta = state.timeline.currentSnapshot()
            val all = state.repo.snapshots()
            val idx = meta?.let { all.indexOf(it) } ?: -1
            val ghostMeta = all.getOrNull(idx - 1)
            val cached = meta != null && state.repo.isSnapshotCached(meta.name)
            // 仅在真正需要解压/读取磁盘时才展示加载指示，避免缓存命中或 packRevision 刷新时闪烁
            if (!cached) mapLoading.value = true
            kotlinx.coroutines.coroutineScope {
                val curJob = meta?.let { async { state.repo.loadSnapshot(it.name) } }
                val ghostJob = ghostMeta?.let { async { state.repo.loadSnapshot(it.name).getOrNull() } }
                val curResult = curJob?.await()
                if (curResult != null && curResult.isFailure) {
                    loadError.value = curResult.exceptionOrNull()?.message ?: "未知错误"
                    loaded.value = null to null
                    mapLoading.value = false
                } else {
                    loadError.value = null
                    val curSnap = curResult?.getOrNull()
                    // 先把主图交付渲染，不必阻塞等待残影快照解压完成
                    val reuseGhost = loaded.value.second?.takeIf { it.name == ghostMeta?.name }
                    if (loaded.value.first !== curSnap || loaded.value.second !== reuseGhost) {
                        loaded.value = curSnap to reuseGhost
                    }
                    mapLoading.value = false
                    val gh = ghostJob?.await()
                    if (loaded.value.second !== gh) {
                        loaded.value = curSnap to gh
                    }
                }
            }
        }
        // 批次 H21：年份一变就念一遍。去重在 TtsController 里做——这个 LaunchedEffect
        // 会随重组反复进入，没有去重层一句话会被念几十遍。
        LaunchedEffect(year, state.voice.enabled) {
            if (!state.voice.enabled) return@LaunchedEffect
            state.voice.speakOnce(
                NarrationPlan.line(
                    NarrationPlan.segments(
                        year = year,
                        era = state.timeline.currentEra(),
                        event = state.repo.eventsForYear(year).firstOrNull(),
                    )
                )
            )
        }
        val snapshot = loaded.value.first
        val ghost = loaded.value.second
        val markers = remember(year) { buildMarkers(state.repo, year) }
        // review P2：高亮由当前抽屉派生，抽屉关闭自动清除（不再残留选中圈）
        val selectedId = (state.sheet as? app.yuji.atlas.ui.Sheet.City)?.modern?.let { "city:$it" }
            ?: (state.sheet as? app.yuji.atlas.ui.Sheet.Event)?.id?.let { "event:$it" }
            ?: (state.sheet as? app.yuji.atlas.ui.Sheet.PassDetail)?.key?.let { "pass:$it" }
        // 地名避让（真机发现）：浮层矩形实测后传给地图，标签不许压在浮层上。
        // 不硬编码坐标——平板/横屏/大字体下浮层尺寸都不同，写死必错。
        val chromeRects = remember { mutableStateMapOf<String, Rect>() }
        // 批次B3：长按地图出「这里是什么」小卡。放在图层之上、抽屉之下；4s 自散或点卡进详情。
        var longPress by remember { mutableStateOf<MapLongPress?>(null) }
        // 批次 D2：点地溯源。单条缓存按快照名复用几何——只有真的长按才拆多边形，
        // 拖年份时不做任何额外解析（预取 214 片会直接把内存打满）。
        val probeCache = remember { app.yuji.atlas.map.PlaceProbeCache() }
        val allCities = remember { state.repo.cities() }
        val allEvents = remember { state.repo.bundleForMeta().lore.events }
        val probe = remember(longPress, snapshot?.name) {
            longPress?.takeIf { it.marker == null }?.let {
                probeCache.probe(snapshot, allCities, allEvents, it.lon, it.lat)
            }
        }
        // 批次 E2：历代归属按需翻检（15 片代表快照）。只有用户明确点「此地历代归属」才去读，
        // 长按本身仍只查当期——否则每次长按都要多扫 1MB 快照，长按就变卡了。
        val probeHistory = remember { app.yuji.atlas.map.PolityHistory(state.repo) }
        var histOpen by remember { mutableStateOf(false) }
        var histLoading by remember { mutableStateOf(false) }
        var histRows by remember { mutableStateOf(listOf<app.yuji.atlas.map.EraOwnership>()) }
        // 批次 H4：展开段也要带上当前年。15 片代表年份答的是「换过几次主人」，
        // 拖到 950 年时清单里没有这一年（锚片是 951 的后周，那一年其实是后汉）。
        // 这里补读 1 片同年片，插进清单的正确位置，并把那一枚标成「当前」。
        var eraAnswer by remember { mutableStateOf<YearAnswer?>(null) }
        // 批次 H5：深链 ?probe= 落下的探询只消费一次。不做成常驻状态——旋转、重进地图不该再弹。
        LaunchedEffect(state.pendingProbe) {
            val p = state.pendingProbe ?: return@LaunchedEffect
            state.pendingProbe = null
            longPress = p
        }
        LaunchedEffect(longPress) {
            // 从链接进来时卡片自带「展开历代」的意图；手势长按仍是一张收起的小卡。
            histOpen = longPress?.openEra == true
            histLoading = false
            histRows = emptyList()
            eraAnswer = null
        }
        LaunchedEffect(longPress, histOpen) {
            val lp = longPress
            if (!histOpen || lp == null || lp.marker != null) return@LaunchedEffect
            histLoading = true
            histRows = app.yuji.atlas.map.ownershipTransitions(probeHistory.at(lp.lon, lp.lat))
            histLoading = false
        }
        // 与沿革页同一条约定：220ms 防抖（拖动时一年一跳，每跳都解压一片会把拖动拖成幻灯片，
        // key 变了协程即被取消），答案带年份戳，只认 year == 当前年——绝不把去年的答案
        // 连着今年的年份一起印出来。
        LaunchedEffect(longPress, histOpen, year) {
            val lp = longPress
            if (!histOpen || lp == null || lp.marker != null) return@LaunchedEffect
            kotlinx.coroutines.delay(220)
            eraAnswer = probeHistory.atYear(lp.lon, lp.lat, year).fold(
                onSuccess = { YearAnswer(year, it) },
                onFailure = { YearAnswer(year, null, it.message ?: "疆域片读取失败") },
            )
        }
        val nowEra = eraAnswer?.takeIf { it.year == year }
        val eventStory = (state.sheet as? Sheet.EventStory)?.let { state.repo.story(it.key) }
        val eventActive = if (eventStory != null && state.eventJourney.story()?.key == eventStory.key)
            state.eventJourney.index() else -1
        AtlasMapView(
            snapshot = snapshot,
            ghost = ghost,
            markers = markers,
            selectedId = selectedId,
            onMarkerClick = { marker ->
                longPress = null
                state.openSheet(marker.toSheet())
            },
            // 地标层关掉后，长按/单击不能再命中「看不见的地标」——否则卡片报一个屏上没有的城名
            showMarkers = state.mapLayers.markers,
            // 竖屏底部底座叠加同期世界史 + 朝代大势 + 比例编年尺，比例尺需整体抬高避让。
            // 缩放控件改由右侧工具列自绘（原型没有地图右下那条竖轨），这里只留比例尺。
            controlsBottom = if (isLandscape) 118.dp else 192.dp,
            showControls = false,
            showScale = !state.bareMap,
            // UX H3：单人行迹叠加；多人并看抽屉打开时改画 N 条分色轨道（两者互斥，避免叠两套线）
            journeyStops = if (state.sheet is Sheet.MultiJourney || eventStory != null) emptyList()
                else state.journey.allStops(),
            activeStopIndex = if (state.sheet is Sheet.MultiJourney || eventStory != null) -1
                else state.journey.index(),
            journeyTracks = if (state.sheet is Sheet.MultiJourney) state.multiJourney.tracks() else emptyList(),
            journeySteps = if (state.sheet is Sheet.MultiJourney) state.multiJourney.steps() else emptyList(),
            activeJourneyStep = if (state.sheet is Sheet.MultiJourney) state.multiJourney.index() else -1,
            eventStops = eventStory?.stops ?: emptyList(),
            eventCamps = eventStory?.camps ?: emptyList(),
            activeEventStop = eventActive,
            camera = state.mapCamera,  // 交互 M5：缩放/平移跨页签保留
            // 批次3 分层管线：按年过滤水系/廊道 + 图层开关
            year = year,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            modifier = Modifier.fillMaxSize(),
            chromeObstacles = chromeRects.values.toList(),
            onLongPress = { longPress = it },
            // 原型：单击地图空白即「点地溯源」，卡片常驻到点 ✕；长按仍保留同一张卡。
            onMapClick = { lon, lat ->
                longPress = MapLongPress(x = 0f, y = 0f, marker = null, lon = lon, lat = lat)
            },
        )

        // v0.4：移除左缘常驻竖带（比例尺度完整迁移至底部真实比例朝代编年尺），解放地图左缘与比例尺

        // 点地溯源卡：原型固定在顶部浮岛下方、左右 14dp、全宽常驻，点 ✕ 关闭。
        // 单击地图空白或长按都能打开；用「出现即淡入 + 轻微上浮」而不是弹窗。
        longPress?.let { lp ->
            // 批次 H4 真机：卡片是同年份卡/图例/搜索同一层 Box 的兄弟，后写的浮层画在上面，
            // 于是展开后那一排期正好被「地标/图层/事件」和搜索框压穿。卡片虽小，但它是
            // 用户此刻唯一在读的东西，必须提亮到最上层（不是把浮层往下挪——那会随按压点乱跑）。
            BoxWithConstraints(Modifier.fillMaxSize().zIndex(1f)) {
            val appear by animateFloatAsState(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.7f, stiffness = 700f),
                label = "longPressCard",
            )
            // 原型：溯源卡左右各留 14dp、常驻显示，直到用户点 ✕ 或打开别的抽屉；
            // 不再计时自动消散，也不随按压点漂移。
            val cardWidth = maxWidth - 28.dp
            // 批次 H7：把「此处」变成一条可以转给别人的链接。坐标本来就只由按压点决定，
            // 而 H5 加的 ?probe= 已经能把这张卡原样打开——用户拿得到，它才算真的有用。
            // 批次 H8：动作本体（写剪贴板 + 1.6s 复原）抽进 CopyLinkText，城市卡共用同一套口径；
            // 这里只剩「复制什么」——buildProbe(经度, 纬度, 当前年)，年份必须跟着走。
            val offsetX = 14.dp
            // 原型 top:122px：正好落在顶部时空浮岛下方。
            val offsetY = 122.dp
            // 局部展开可空结果：when 里的 null 判断不会给 probe 本身做智能转换
            val nearest = probe?.nearest
            val firstEvent = probe?.nearbyEvents?.firstOrNull()
            val evCount = probe?.nearbyEventCount ?: 0
            Surface(
                modifier = Modifier
                    .offset(x = offsetX, y = offsetY)
                    .width(cardWidth)
                    .heightIn(max = maxHeight - 140.dp)
                    .graphicsLayer {
                        alpha = appear
                        translationY = (1f - appear) * -10.dp.toPx()
                        scaleX = 0.94f + 0.06f * appear
                        scaleY = 0.94f + 0.06f * appear
                    }
                    .clickable {
                        val m = lp.marker
                        when {
                            m != null -> state.openSheet(m.toSheet())
                            // 点卡即「溯源」：优先进入就近城邑的沿革；无城邑则进最近一条史料
                            nearest != null -> state.openSheet(Sheet.City(nearest.modern))
                            firstEvent != null -> state.openSheet(Sheet.Event(firstEvent.id))
                        }
                        longPress = null
                    },
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val m = lp.marker
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = m?.label ?: nearest?.modern ?: "此处",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        // 只有坐标点给链接：命中地标时卡片指向的是已有条目（城市/关隘/事件），
                        // 那条东西有自己的入口；拿「此处」的坐标链接去代表它，等于把两件事糊在一起。
                        if (m == null) {
                            CopyLinkText(
                                link = { DeepLinkParser.buildProbe(lp.lon, lp.lat, year) },
                                resetKey = lp,
                            )
                            ShareLink(
                                link = { DeepLinkParser.buildProbe(lp.lon, lp.lat, year) },
                            )
                        }
                        IconButton(onClick = { longPress = null }, modifier = Modifier.size(24.dp)) {
                            Icon(
                                Lucide.X,
                                contentDescription = tr("关闭"),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (m != null) {
                        Text(
                            text = tr("长按 · 轻点查看详情"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = tr("${state.timeline.year()} 年 · 东经 ${fmtDeg(lp.lon)}° · 北纬 ${fmtDeg(lp.lat)}°"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                        )
                    } else {
                        // 归属：政权 + 行政区（能同时给出就给两层答案），落空时诚实说不在疆域内
                        val polity = probe?.polityZh
                        val region = probe?.regionZh
                        val belong = when {
                            polity != null && region != null -> "$polity · $region"
                            polity != null -> polity
                            region != null -> region
                            else -> "此处不在当期疆域内"
                        }
                        Text(
                            text = tr("${state.timeline.year()} 年 · $belong"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = nearest?.let { "近「${it.modern}」· 直线 ${fmtKm(it.km)} km · 点开沿革" }
                                ?: "东经 ${fmtDeg(lp.lon)}° · 北纬 ${fmtDeg(lp.lat)}°",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (evCount > 0 && firstEvent != null) {
                                "此地 $evCount 条大事 · 最近 ${firstEvent.year} 年"
                            } else {
                                "此处暂无载录大事"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                        )
                        // 批次 E2：历代归属。默认不展开——自动翻检会让每次长按多扫约 1MB 快照，
                        // 长按就从「即时」变成「等一秒」。用户点了才去读，读的时候明确写出在读什么。
                        if (!histOpen) {
                            Text(
                                text = tr("此地历代归属 ▸"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { histOpen = true }
                                    .padding(top = 2.dp, bottom = 2.dp),
                            )
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = when {
                                        histLoading -> "翻检历代疆域…"
                                        // 同年片读失败不能装作只是「没标当前」：说明这一排只剩代表年份
                                        nowEra?.error != null -> "历代归属 · 同年片读取失败，只列代表年份"
                                        histRows.size >= 2 -> "历代归属 · 点一期跳到该年"
                                        histRows.size == 1 -> "历代皆属「${histRows.first().polityZh}」· 无变迁"
                                        else -> "历代多不在载籍疆域内"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!histLoading && histRows.isNotEmpty()) {
                                    Text(
                                        text = tr("收起"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clickable { histOpen = false }
                                            .padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
                                    )
                                }
                            }
                            if (!histLoading && histRows.size >= 2) {
                                // 批次 H4：当前这一期按年份插进清单（不重复列、也不硬指相邻的锚片），
                                // 描朱砂边、年份写当前年——读者才看得出「我在时间线的哪一段」。
                                val chips = remember(histRows, nowEra) {
                                    app.yuji.atlas.map.eraChips(histRows, nowEra?.row)
                                }
                                // 批次 H5：一排 chip 从最早那期排起，当前那枚常在被切掉的右半边——
                                // 插进去却看不见，等于没做。打开时滚到当前那枚（左边留一枚做上下文）。
                                val chipState = rememberLazyListState()
                                LaunchedEffect(chips, histOpen) {
                                    if (!histOpen) return@LaunchedEffect
                                    val at = chips.indexOfFirst { it.current }
                                    if (at > 0) chipState.scrollToItem(at - 1)
                                }
                                LazyRow(
                                    state = chipState,
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // key 带上下标：片名@年份理论上唯一，但上游若给出两片同名同年，
                                    // 重复 key 会让 LazyRow 直接抛异常——宁可放弃动画里的身份稳定。
                                    items(chips.size, key = { i -> "$i:${chips[i].row.sliceName}@${chips[i].row.year}" }) { i ->
                                        val c = chips[i]
                                        val body: @Composable () -> Unit = {
                                            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                                Text(
                                                    text = c.row.polityZh ?: if (c.current) "无载" else "—",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (c.current) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSecondaryContainer,
                                                    maxLines = 1,
                                                )
                                                Text(
                                                    text = if (c.current) "当前 · ${yearShortLabel(year)}"
                                                        else "${c.row.eraZh} · ${yearShortLabel(c.row.year)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (c.current) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        if (c.jumps) {
                                            Surface(
                                                onClick = { state.timeline.seek(c.row.year) },
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                            ) { body() }
                                        } else {
                                            // 当前这一枚不可点：人已经在那一期里，点它只会偷偷倒回片的起始年
                                            Surface(
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                            ) { body() }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        // DynastyBriefBar 与 WorldSyncCapsule 统一收拢进底部时空底座（紧贴 MapScrubber 上方）

        // 交互 M7：快照加载中的轻量指示（年份已变但底图还在加载时，避免用户以为卡顿）
        if (mapLoading.value && loadError.value == null) {
            Row(Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(state.text("展开舆图…"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // 交互 S4：深链多站点诚实提示（顶部横幅，可关闭）
        state.deepLinkNotice?.let { notice ->
            Card(
                Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(notice, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { state.deepLinkNotice = null }) { Text(state.text("知道了")) }
                }
            }
        }

        // UX M4：快照加载失败的覆盖态（原因 + 重试 / 看其他年份）
        loadError.value?.let { err ->
            androidx.compose.material3.Card(
                Modifier.align(Alignment.Center).padding(24.dp),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(state.text("这一年的疆域图未能展开"), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error)
                    Text(err, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { retryTrigger.intValue++ }) { Text(state.text("重试")) }
                    TextButton(onClick = { state.openSheet(Sheet.Timeline) }) { Text(state.text("换一个年份")) }
                }
            }
        }

        // v0.4 顶部一体化时空浮岛（年份/年号/大势 + 检索 + AI 导游），取代旧版大年份卡与三排散落入口
        var showLayerPanel by remember { mutableStateOf(false) }
        var showCatalogPanel by remember { mutableStateOf(false) }
        var showSearchPanel by remember { mutableStateOf(false) }
        val era = state.timeline.currentEra()

        if (!state.bareMap) Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .onGloballyPositioned { chromeRects["yearCard"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaperIsland(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                elevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f).clickable {
                            // 原型：点年份主体打开当前朝代都城的沿革页；无都城数据时退回时间轴抽屉。
                            val seat = state.repo.dynastyBriefFor(year)?.seat.orEmpty()
                                .substringBefore("→").substringBefore("->").trim()
                            val city = seat.takeIf { it.isNotBlank() }?.let { state.repo.resolveCityName(it) }
                            state.openSheet(if (city != null) Sheet.City(city) else Sheet.Timeline)
                        },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = state.yearText(year),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                            if (era != null && (era.emperorZh.isNotBlank() || era.era.isNotBlank())) {
                                val subtitle = when {
                                    era.emperorZh.isBlank() -> state.text(era.era)
                                    era.era.isBlank() || era.era == era.emperorZh -> state.text(era.emperorZh)
                                    else -> "${state.text(era.emperorZh)} · ${state.text(era.era)}"
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        snapshot?.caption?.let {
                            Text(
                                text = state.text(it),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // 搜索按钮（原型 34×34、圆角 11、细边）
                    Surface(
                        onClick = {
                            showSearchPanel = !showSearchPanel
                            if (showSearchPanel) { showLayerPanel = false; showCatalogPanel = false }
                        },
                        modifier = Modifier.size(34.dp),
                        shape = RoundedCornerShape(11.dp),
                        color = if (showSearchPanel) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Lucide.Search,
                                contentDescription = state.text("搜索"),
                                modifier = Modifier.size(16.dp),
                                tint = if (showSearchPanel) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // AI 历史导游按钮（朱砂实底，原型 accent 样式）
                    Surface(
                        onClick = {
                            state.openAiGuide(
                                GuideContext(
                                    year = year,
                                    entityLabel = state.yearText(year),
                                    locale = state.locale.tag,
                                ),
                            )
                        },
                        modifier = Modifier.size(34.dp),
                        shape = RoundedCornerShape(11.dp),
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Lucide.Sparkles,
                                contentDescription = state.text("AI 导游"),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showSearchPanel,
                enter = expandVertically(tween(180)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(140)),
            ) {
                SearchPanel(state)
            }
        }

        // v0.4 右侧极简浮动工具列（图层 / 名录 / 古琴伴读 / 净图），彻底解放地图左侧视野
        if (!state.bareMap) Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 92.dp, end = 12.dp)
                .onGloballyPositioned { chromeRects["legend"] = it.boundsInRoot() },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // 图层开关气泡
            AnimatedVisibility(
                visible = showLayerPanel,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
            ) {
                val L = state.mapLayers
                fun toggle(which: String) {
                    state.mapLayers = when (which) {
                        "relief" -> L.copy(relief = !L.relief)
                        "ghost" -> L.copy(ghost = !L.ghost)
                        "hydro" -> L.copy(hydro = !L.hydro)
                        "corridors" -> L.copy(corridors = !L.corridors)
                        "labels" -> L.copy(labels = !L.labels)
                        "territory" -> L.copy(territory = !L.territory)
                        "markers" -> L.copy(markers = !L.markers)
                        "regions" -> L.copy(regions = !L.regions)
                        else -> L
                    }
                }
                fun setAll(on: Boolean) {
                    state.mapLayers = L.copy(
                        relief = on, territory = on, ghost = on,
                        hydro = on, corridors = on, markers = on, labels = on, regions = on,
                    )
                }
                PaperIsland(shape = RoundedCornerShape(16.dp), elevation = 6.dp) {
                    Column(
                        modifier = Modifier.widthIn(max = 248.dp).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.text("图层"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LegendDot(AtlasColors.Ink, state.text("城"))
                                LegendDot(AtlasColors.Gold, state.text("关"))
                                LegendDot(AtlasColors.Cinnabar, state.text("事"))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = L.relief, onClick = { toggle("relief") }, label = { Text(state.text("地形")) })
                            FilterChip(selected = L.hydro, onClick = { toggle("hydro") }, label = { Text(state.text("水系")) })
                            FilterChip(selected = L.corridors, onClick = { toggle("corridors") }, label = { Text(state.text("廊道")) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = L.ghost, onClick = { toggle("ghost") }, label = { Text(state.text("残影")) })
                            FilterChip(selected = L.labels, onClick = { toggle("labels") }, label = { Text(state.text("地名")) })
                            FilterChip(selected = L.regions, onClick = { toggle("regions") }, label = { Text(state.text("政区")) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = L.territory, onClick = { toggle("territory") }, label = { Text(state.text("疆域")) })
                            FilterChip(selected = L.markers, onClick = { toggle("markers") }, label = { Text(state.text("地标")) })
                            val allOn = L.relief && L.territory && L.ghost && L.hydro &&
                                L.corridors && L.markers && L.labels && L.regions
                            val allOff = !(L.relief || L.territory || L.ghost || L.hydro ||
                                L.corridors || L.markers || L.labels || L.regions)
                            TextButton(onClick = { setAll(true) }, enabled = !allOn, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(state.text("全开")) }
                            TextButton(onClick = { setAll(false) }, enabled = !allOff, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(state.text("全关")) }
                        }
                    }
                }
            }

            // 名录快捷气泡（城市 / 关隘 / 地标 / 事件）
            AnimatedVisibility(
                visible = showCatalogPanel,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
            ) {
                PaperIsland(shape = RoundedCornerShape(16.dp), elevation = 6.dp) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        MiniAction(state.text("城市")) { showCatalogPanel = false; state.openSheet(Sheet.Cities) }
                        MiniAction(state.text("关隘")) { showCatalogPanel = false; state.openSheet(Sheet.Passes) }
                        MiniAction(state.text("地标")) { showCatalogPanel = false; state.openSheet(Sheet.MarkerList) }
                        MiniAction(state.text("事件")) { showCatalogPanel = false; state.openEvents() }
                    }
                }
            }

            // 竖排极简图标栈 + 缩放栈（原型右侧两枚小浮岛，缩放不再画在地图右下）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperIsland(shape = RoundedCornerShape(14.dp), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = { showLayerPanel = !showLayerPanel; if (showLayerPanel) showCatalogPanel = false },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Lucide.Layers,
                            contentDescription = state.text("图层"),
                            tint = if (showLayerPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = { showCatalogPanel = !showCatalogPanel; if (showCatalogPanel) showLayerPanel = false },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Lucide.List,
                            contentDescription = state.text("地标"),
                            tint = if (showCatalogPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = { state.toggleGuqinBar() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Lucide.Music2,
                            contentDescription = state.text("古琴"),
                            tint = if (state.guqinBarVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = { state.toggleBareMap() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Lucide.Maximize2,
                            contentDescription = state.text("净图"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            PaperIsland(shape = RoundedCornerShape(14.dp), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = { state.mapCamera.zoomBy(1.4f) }, modifier = Modifier.size(40.dp)) {
                        Icon(Lucide.Plus, contentDescription = state.text("放大"), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { state.mapCamera.zoomBy(1f / 1.4f) }, modifier = Modifier.size(40.dp)) {
                        Icon(Lucide.Minus, contentDescription = state.text("缩小"), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { state.mapCamera.resetView() }, modifier = Modifier.size(40.dp)) {
                        Icon(Lucide.Crosshair, contentDescription = state.text("复位全图"), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
            }
        }

        // 底部一体化时空底座：沙盘推演激活时切换为 SandboxDock，否则展示同期世界史 + 朝代大势 + 编年尺
        val sandboxActive = state.eventJourney.story() != null || state.journey.current() != null
        if (!state.bareMap) Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // 原型 m-bottom-dock bottom:76px，给悬浮 4-Tab 胶囊（bottom 12 + 高 56）让位；
                // 横屏走左侧轨，不需要让。
                .padding(bottom = if (isLandscape) 0.dp else 76.dp)
                .onGloballyPositioned { chromeRects["timeline"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (sandboxActive) {
                app.yuji.atlas.ui.components.SandboxDock(state = state)
            } else {
                if (!isLandscape) {
                    WorldSyncCapsule(
                        state = state,
                        year = year,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                    app.yuji.atlas.ui.components.DynastyBriefBar(
                        state,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
                MapScrubber(
                    state = state,
                    showDynastyRail = isLandscape,
                )
            }
        }

        // 批次 H20：净图模式的退出按钮。常驻右上角——藏起来的控件没法再点一次「恢复」。
        if (state.bareMap) {
            Surface(
                onClick = { state.toggleBareMap() },
                Modifier.align(Alignment.TopEnd).padding(12.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(state.text("退出净图"),
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // 首次引导遮罩（横屏沉浸模式不弹，避免遮挡全图）
        if (showIntro && !isLandscape) {
            // 交互 S6：普通 Box 会触摸穿透到底层地图/按钮——加 clickable 拦截，点遮罩也关闭引导
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                    .clickable(onClick = onIntroDismiss),
                contentAlignment = Alignment.Center) {
                Card(Modifier.padding(32.dp)) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(state.text("禹迹"), style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary)
                        Text(state.text("拖时间轴，看两千四百年疆域涨落；\n点城池，读它的一生；\n搜古人，跟着他走一遍山河。"),
                            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface)
                        Button(onClick = onIntroDismiss) { Text(state.text("从这里开始")) }
                    }
                }
            }
        }
    }
}

/** 主屏上的小字入口（城市/关隘/地标/图层）：不用 TextButton 默认 48dp 内边距，否则四个就换行。 */
@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
        modifier = Modifier.heightIn(min = 30.dp),
    ) {
        Text(
            app.yuji.atlas.ui.text.LocalTranslate.current(text),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 搜索胶囊里的放大镜：两笔自绘，省一个图标依赖。 */

@Composable
private fun LegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(
            app.yuji.atlas.ui.text.LocalTranslate.current(label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


/**
 * 一位小数格式化（经纬度读数）。
 * 不用 Java 的格式化扩展：那属于 JVM 平台 API，Kotlin/Native 编译不过——
 * 而 Android 构建是绿的，会一直掩盖到 iOS 构建（批次 B 的真实回归，2026-12-03 被 iOS 链接暴露）。
 */
private fun fmtDeg(v: Double): String {
    val tenths = kotlin.math.round(v * 10.0).toLong()
    val neg = tenths < 0
    val abs = if (neg) -tenths else tenths
    return (if (neg) "-" else "") + "${abs / 10}.${abs % 10}"
}

/**
 * 搜索结果的就地浮层（批次 H12）。
 *
 * 顶部时空浮岛所在容器本身是 `Column(verticalArrangement = spacedBy(8.dp))`，
 * 浮层直接排在搜索框下面即可，不需要 Popup／Dialog——Popup 会开一个独立窗口，
 * 而 `golden-prepare-android.sh` 靠 `mCurrentFocus` 判前台，弹窗会让它误判（H11 踩过）。
 *
 * 最大高 320dp 且内滚动：小屏（横屏手机 411dp）上不会把地图整个盖住。
 */
@Composable
internal fun SearchOverlay(
    state: app.yuji.atlas.ui.AppState,
    results: app.yuji.atlas.data.SearchResults,
    onClose: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().heightIn(max = 320.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            @Composable
            fun groupTitle(t: String) {
                Text(t, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 2.dp))
            }
            if (results.isEmpty) {
                Text(state.text("未找到「${results.query}」"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp))
            }
            if (results.cities.isNotEmpty()) {
                groupTitle(tr("城池"))
                results.cities.forEach { hit ->
                    val via = hit.viaZh
                    SearchRow(
                        title = if (via != null) "${results.query.trim()}（今 $via）" else hit.modern,
                        trailing = via,
                    ) { state.openDetail(app.yuji.atlas.ui.Sheet.City(hit.modern)); onClose() }
                }
            }
            if (results.places.isNotEmpty()) {
                groupTitle(tr("古地名"))
                results.places.forEach { p ->
                    SearchRow(p.name, p.modern) {
                        // 与 searchPlace 的老规则一致：有对应城池就开城卡，否则按古地名开
                        // （resolvePlaceTarget 会再兜一次，开不出沿革也不会白跳）。
                        state.openDetail(app.yuji.atlas.ui.Sheet.City(
                            state.repo.resolveCityName(p.name)
                                ?: state.repo.resolveCityName(p.modern)
                                ?: p.name
                        ))
                        onClose()
                    }
                }
            }
            if (results.persons.isNotEmpty()) {
                groupTitle(tr("人物"))
                results.persons.forEach { p ->
                    SearchRow("${p.zh} · ${p.en}".trim(' ', '·'), p.courtesyZh.ifBlank { null }) {
                        state.openDetail(app.yuji.atlas.ui.Sheet.Person(p.key)); onClose()
                    }
                }
            }
            if (results.events.isNotEmpty()) {
                groupTitle(tr("大事"))
                results.events.forEach { ev ->
                    SearchRow(
                        state.eventHeadline(ev, short = true),
                        app.yuji.atlas.ui.components.EventGroups
                            .zhOf(ev.dynastyKey).takeIf { it != ev.dynastyKey },
                    ) {
                        state.openDetail(app.yuji.atlas.ui.Sheet.Event(ev.id)); onClose()
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(title: String, trailing: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
