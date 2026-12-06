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
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.components.ChronicleBand
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.ShareLink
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
        MapScreenContent(state, showIntro, { state.introShown = true }, isLandscape)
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
            // 横屏滑轨卡片多一行朝代横带（30dp），缩放轨要跟着让开，否则「全图」被卡片压住
            controlsBottom = if (isLandscape) 136.dp else 104.dp,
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
            // 长按卡片是浮层：点到地图别处应当收起，而不是只能等 4 秒自然消散
            onMapClick = { _, _ -> longPress = null },
        )

        // 书衣年谱 · 编年带（签名物件）：左缘竖带，段高=在位年数，当前朝朱砂点亮。
        // 点段跳年、带内拖动 scrub 年份；与年份卡/时间轴胶囊共享 state.timeline。
        if (!isLandscape) {
            ChronicleBand(
                timeline = state.timeline,
                yearRange = state.repo.yearRange(),
                // 顶部留白必须让开年份卡：卡实际占到约 110dp，原先 top=60dp 时
                // 「战国」这一当前段被卡片压掉一半——签名物件的**当前段**恰好看不见。
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight()
                    .padding(start = 4.dp, top = 116.dp, bottom = 84.dp)
                    // 编年带是实心竖带，地图地名不能画到它底下（真机实测「阿剌干」压在带右缘，
                    // 元字与「阿」叠在一起）。登记成障碍物让标签避让统一排掉。
                    .onGloballyPositioned { chromeRects["band"] = it.boundsInRoot() },
                compact = true,
                width = 26.dp,
                // 批次H11：竖带跟着时间视窗缩放，缩到某朝时整条带子就是那一朝
                viewRange = state.timelineRange,
                    translate = state::text,
                onDynastyPick = { state.enterDynastySlot(it) },
            )
        }

        // 批次B3：长按结果小卡。位置跟随按压点，但不许出屏（右侧/底部会压边就翻到左侧/上方）。
        // 用「出现即淡入 + 轻微上浮」而不是弹窗——长按是探询动作，不该打断地图浏览。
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
            // 展开「历代归属」后不再自动消散：用户正在读/点年份，卡自己跑掉就是抢操作。
            // 收起状态下仍 4s 自散（长按是探询动作，不该长期占屏）。
            LaunchedEffect(lp, histOpen) {
                if (histOpen) return@LaunchedEffect
                kotlinx.coroutines.delay(4000)
                longPress = null
            }
            // 展开历代时卡片放宽到接近整屏：232dp 的窄卡里三枚 chip 就被切掉半枚，
            // 看着像布局坏了；宽卡能并排 3–4 期，剩下的仍可横滑。
            val cardWidth = if (histOpen) (maxWidth - 24.dp).coerceAtMost(420.dp) else 232.dp
            // 批次 H7：把「此处」变成一条可以转给别人的链接。坐标本来就只由按压点决定，
            // 而 H5 加的 ?probe= 已经能把这张卡原样打开——用户拿得到，它才算真的有用。
            // 批次 H8：动作本体（写剪贴板 + 1.6s 复原）抽进 CopyLinkText，城市卡共用同一套口径；
            // 这里只剩「复制什么」——buildProbe(经度, 纬度, 当前年)，年份必须跟着走。
            val density = LocalDensity.current
            val offsetX = with(density) {
                val px = lp.x.toDp()
                val maxX = maxWidth - cardWidth - 12.dp
                // 展开态改成居中：宽度已接近整屏，跟着手指走会一侧贴边一侧留白
                if (histOpen) ((maxWidth - cardWidth) / 2).coerceAtLeast(12.dp)
                else px.coerceIn(12.dp, maxX.coerceAtLeast(12.dp))
            }
            val offsetY = with(density) {
                val px = lp.y.toDp()
                // 卡片行数：题名 / 归属 / 就近 / 大事（收起时约 168dp）；
                // 展开历代后多一行标题 + 一行 chip，按 232dp 让位，否则卡片底部会出屏
                val maxY = maxHeight - (if (histOpen) 232.dp else 168.dp)
                (px - 96.dp).coerceIn(120.dp, maxY.coerceAtLeast(120.dp))
            }
            // 局部展开可空结果：when 里的 null 判断不会给 probe 本身做智能转换
            val nearest = probe?.nearest
            val firstEvent = probe?.nearbyEvents?.firstOrNull()
            val evCount = probe?.nearbyEventCount ?: 0
            Surface(
                modifier = Modifier
                    .offset(x = offsetX, y = offsetY)
                    .width(cardWidth)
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
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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

        // 批次 H19：缩进某一朝时，滑轨上方补一条「都城 + 一句大势」，点开政权档案。
        // 放在这里而不是图例行：它是年份的注解，紧贴时间轴才读得顺；全域时不出现。
        if (!isLandscape) {
            app.yuji.atlas.ui.components.DynastyBriefBar(
                state,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 34.dp, end = 12.dp, bottom = 96.dp),
            )
        }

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

        // 图例 + 搜地名 + 关隘/地标入口（UX H2/H7/H8）
        // 真机发现：年份卡压住左上角，整块下移到年份卡下方（top=130dp），避免图例不可点
        var showLayerPanel by remember { mutableStateOf(false) }
        if (!state.bareMap) Column(
            // 书衣年谱：左侧给编年带让出 34dp，避免图例/搜索框压在带上
            Modifier.align(Alignment.TopStart).padding(start = if (isLandscape) 12.dp else 36.dp, top = 130.dp).widthIn(max = 260.dp)
                .onGloballyPositioned { chromeRects["legend"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 真机：图例点与 4 个入口混在一行，260dp 里「城市」被竖排换行；
            // 拆成语义不同的两行——第一行只解释符号，第二行才是入口，且都收成小字按钮。
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendDot(AtlasColors.Ink, state.text("城"))
                LegendDot(AtlasColors.Gold, state.text("关"))
                LegendDot(AtlasColors.Cinnabar, state.text("事"))
                // 批次 D1：事件是主线内容，此前只能从人物页第二屏进入。图例行末尾放「事件」入口——
                // 图例本来就在解释「事」这个符号，紧接着通往全部事件最自然，也不挤占下面四个列表入口。
                MiniAction(state.text("事件")) { state.openEvents() }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                // 批次4：原「专题」城市沿革列表并入年谱，从主视图入口打开
                MiniAction(state.text("城市")) { state.openSheet(Sheet.Cities) }
                MiniAction(state.text("关隘")) { state.openSheet(Sheet.Passes) }
                MiniAction(state.text("地标")) { state.openSheet(Sheet.MarkerList) }
                // 批次3：图层开关入口（晕渲/水系/廊道等叠加层可逐层关闭）
                MiniAction(state.text("图层")) { showLayerPanel = !showLayerPanel }
                // 批次 H20：净图模式（只留舆图）。与网页版全屏看图同一诉求：先把图看清。
                MiniAction(state.text("净图")) { state.toggleBareMap() }
            }
            // 批次3：图层开关面板——每个叠加层一个 FilterChip，默认全开
            AnimatedVisibility(
                visible = showLayerPanel,
                enter = expandVertically(tween(200)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(150)) + fadeOut(tween(150)),
            ) {
                val L = state.mapLayers
                fun toggle(which: String) {
                    state.mapLayers = when (which) {
                        "relief" -> L.copy(relief = !L.relief)
                        "ghost" -> L.copy(ghost = !L.ghost)
                        "hydro" -> L.copy(hydro = !L.hydro)
                        "corridors" -> L.copy(corridors = !L.corridors)
                        "labels" -> L.copy(labels = !L.labels)
                        // 走查补漏：MapLayers 里 territory/markers 早就在用（AtlasMapView:243/323），
                        // 面板却没给开关——"已实现却关不掉"的交互缺口，这里补齐。
                        "territory" -> L.copy(territory = !L.territory)
                        "markers" -> L.copy(markers = !L.markers)
                        // H17：州道政区界线（郡/州/道/路/府）
                        "regions" -> L.copy(regions = !L.regions)
                        else -> L
                    }
                }
                // 5 个 chip 挤在 260dp 里会折行；一次全开/全关省得逐个点（走查 P3-1）
                fun setAll(on: Boolean) {
                    state.mapLayers = L.copy(
                        relief = on, territory = on, ghost = on,
                        hydro = on, corridors = on, markers = on, labels = on, regions = on,
                    )
                }
                // 三行 chip 必须显式包 Column：AnimatedVisibility 的内容是一个「多子项叠放」
                // 的布局，直接并列三个 Row 会全部画在同一个原点——真机上只看得到最后一行
                // （地标/全开/全关），地形·水系·廊道·残影·地名·疆域 六个开关压在底下点不到。
                // 批次 H17 加「政区」时又踩了同一个坑的一半：替换掉「疆域」而不是并列，
                // 结果疆域开关凭空消失——所以这里是三行十项，加层时只许「加」不许「换」。
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = L.relief, onClick = { toggle("relief") }, label = { Text(state.text("地形")) })
                        FilterChip(selected = L.hydro, onClick = { toggle("hydro") }, label = { Text(state.text("水系")) })
                        FilterChip(selected = L.corridors, onClick = { toggle("corridors") }, label = { Text(state.text("廊道")) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = L.ghost, onClick = { toggle("ghost") }, label = { Text(state.text("残影")) })
                        FilterChip(selected = L.labels, onClick = { toggle("labels") }, label = { Text(state.text("地名")) })
                        // H17：政区线是「这一年怎么划分」的那一层，和疆域并列而不是从属
                        FilterChip(selected = L.regions, onClick = { toggle("regions") }, label = { Text(state.text("政区")) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = L.territory, onClick = { toggle("territory") }, label = { Text(state.text("疆域")) })
                        FilterChip(selected = L.markers, onClick = { toggle("markers") }, label = { Text(state.text("地标")) })
                        val allOn = L.relief && L.territory && L.ghost && L.hydro &&
                            L.corridors && L.markers && L.labels && L.regions
                        val allOff = !(L.relief || L.territory || L.ghost || L.hydro ||
                            L.corridors || L.markers || L.labels || L.regions)
                        TextButton(onClick = { setAll(true) }, enabled = !allOn) { Text(state.text("全开")) }
                        TextButton(onClick = { setAll(false) }, enabled = !allOff) { Text(state.text("全关")) }
                    }
                }
            }
            // 批次 H14：整块搜索（胶囊 → 输入框 → 结果浮层 → 未找到）搬进
            // `SearchPanel`，好让它能被同屏验一次（见该文件 kdoc）。这里只剩一行，
            // 顺序不变——它下面紧跟年份卡，位置由外层 Column 的间距决定。
            SearchPanel(state)
        }

        // 顶部：当前年份 + 帝王年号（实时）
        val era = state.timeline.currentEra()
        if (!state.bareMap) Card(
            Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 12.dp)
                .onGloballyPositioned { chromeRects["yearCard"] = it.boundsInRoot() },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)),
            shape = MaterialTheme.shapes.medium,  // 宣纸卡片 8dp
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // 视觉精修第3节：朱砂细线 + 小印章点，年份作为第一视觉焦点
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.width(48.dp).height(1.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = state.yearText(state.timeline.year()),
                    style = MaterialTheme.typography.displaySmall,  // 34sp 文楷（第一焦点）
                    color = MaterialTheme.colorScheme.primary,
                )
                if (era != null && (era.emperorZh.isNotBlank() || era.era.isNotBlank())) {
                    // UX H0-c：早期周王无年号，数据里 era 与 emperorZh 同值——去重避免「周威烈王 · 周威烈王」
                    val subtitle = when {
                        era.emperorZh.isBlank() -> state.text(era.era)
                        era.era.isBlank() || era.era == era.emperorZh -> state.text(era.emperorZh)
                        else -> "${state.text(era.emperorZh)} · ${state.text(era.era)}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                snapshot?.caption?.let {
                    // maxLines=1 不给 overflow 时 Compose 默认 Clip——真机实测副标题被**硬切**在
                    // 「驱逐吐蕃，收」这种半句上（右侧齐刷刷断掉，比省略号更像坏了）。必须显式 Ellipsis。
                    Text(state.text(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }

        // 底部：首屏常驻年份滑轨（可拖、刻度=疆域变化年、松手吸附）。
        // 原先是底部一个胶囊按钮，点开才在抽屉里调年份——
        // 产品最核心的那个动作在手机上根本做不了，这一条是「交互不如网页」最直接的证据。
        if (!state.bareMap) MapScrubber(
            state = state,
            modifier = Modifier.align(Alignment.BottomCenter)
                .onGloballyPositioned { chromeRects["timeline"] = it.boundsInRoot() },
            // 竖屏的朝代入口在左缘书脊上；横屏没有书脊，改由滑轨上方的横带承担。
            showDynastyRail = isLandscape,
        )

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
 * 左缘图例那一列本身是 `Column(verticalArrangement = spacedBy(4.dp))`，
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
