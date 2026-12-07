package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.Crosshair
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Search
import kotlinx.coroutines.launch
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.toSelection
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearSpanLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.roundToInt

/**
 * 平板 Expanded 布局的左列表面板：按当前页签显示可选项，点击设置 state.selection。
 * 左栏在手机端不存在（手机走抽屉），数据全部复用仓库层。
 */
@Composable
fun ListPane(state: AppState) {
    Column(Modifier.fillMaxSize()) {
        Text(
            state.text(
                when (state.screen) {
                    AtlasScreen.Chronicle -> "舆图 · 地标"
                    AtlasScreen.Persons -> "探索"
                    AtlasScreen.Quiz -> "寻址"
                    AtlasScreen.Audio -> "古琴曲目"
                    AtlasScreen.Settings -> "典藏"
                },
            ),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(16.dp),
        )
        when (state.screen) {
            AtlasScreen.Chronicle -> MapListPane(state)
            AtlasScreen.Persons -> PersonListPane(state)
            AtlasScreen.Quiz -> QuizListPane(state)
            AtlasScreen.Audio -> AudioListPane(state)
            AtlasScreen.Settings -> SettingsListPane(state)
        }
    }
}

/** 平板主视图区可承载的「列表类抽屉」标题；null 表示这不是本宿主管的内容。 */
internal fun tabletSheetTitle(sheet: Sheet): String? = when (sheet) {
    Sheet.Timeline -> "时间轴"
    Sheet.World -> "同期世界 · 对照"
    Sheet.Events -> "大事总览"
    Sheet.Cities -> "城市"
    Sheet.Passes -> "关隘"
    Sheet.MarkerList -> "地标"
    is Sheet.Polity -> "政权档案"
    else -> null
}

/**
 * 平板上的列表类抽屉宿主。
 *
 * 手机上这些内容走 ModalBottomSheet（MainShell 的 SheetContent）；平板分支没有抽屉宿主，
 * 于是「时间轴 ⋮」「同期世界胶囊」「AI 答案里的政权引用」都成了点了没反应的死入口
 * （1600×1000 模拟器实测前两个）。这里把它们就地渲染成主视图区的一页，并给明确的收起按钮。
 */
@Composable
private fun TabletSheetPane(state: AppState) {
    val sheet = state.sheet
    val title = tabletSheetTitle(sheet) ?: return
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.text(title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            // 收起按钮贴着标题放，不贴右缘：右侧浮动工作台会盖住主视图区右端，
            // 放在最右边时按钮虽在树里却点不到（1600×1000 模拟器实测）。
            TextButton(onClick = { state.closeSheet() }) { Text(state.text("收起 ✕")) }
            Spacer(Modifier.weight(1f))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Box(Modifier.weight(1f).widthIn(max = 640.dp).align(Alignment.CenterHorizontally)) {
            when (sheet) {
                // 这几个自带滚动 / 懒列：只需要一个有界高度。
                Sheet.Timeline -> TimelineSheet(state)
                Sheet.Events -> EventsOverview(state)
                Sheet.Cities -> CitiesSheet(state)
                Sheet.Passes -> PassesSheet(state)
                Sheet.MarkerList -> MarkerListSheet(state)
                Sheet.World -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    WorldSheet(state)
                }
                is Sheet.Polity -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    PolitySheet(state, sheet.key)
                }
                else -> {}
            }
        }
    }
}

/** 平板 Expanded 布局的右详情面板：观察 state.selection 渲染对应详情。 */
@Composable
fun DetailPane(
    state: AppState,
    explorePaneWidth: androidx.compose.ui.unit.Dp = app.yuji.atlas.ui.adaptive.AdaptiveSpec.ExplorePaneWidth,
) {
    // 列表类抽屉在平板上没有 ModalBottomSheet 宿主：此前点「时间轴设置」「同期世界」
    // 「政权引用」都是点了没反应（1600×1000 模拟器实测）。就地渲染成主视图区的一页。
    if (tabletSheetTitle(state.sheet) != null) {
        TabletSheetPane(state)
        return
    }
    // 事件行迹整栏上下分：地图在上、详情在下。
    // 不能再塞 400dp 浮层卡——右栏总宽约 527dp，卡片吃掉 400dp 后地图只剩一条 127dp 的竖缝，
    // 双色行军线全挤在缝里（iPad 真机截图实证）。
    if (state.selection is Selection.EventStory) {
        EventStoryPane(state, (state.selection as Selection.EventStory).key)
        return
    }
    // 并看时整栏换折带：右栏只有 400dp 宽，等比缩放下「碎叶→扬州」也只能给路线约 120dp 高，
    // 和手机是同一个病。浮层卡本来就盖满栏宽，改成一整栏并不更挤，却能两折放大到 1.5×/3.4×。
    // 出口：标题行的「返回地图」，或点左栏任一地标/人物改 selection。
    if (state.selection is Selection.MultiJourney) {
        MultiJourneySheet(state, expanded = true, band = true,
            onBackToMap = { state.screen = AtlasScreen.Chronicle; state.select(Selection.None) })
        return
    }
    // 舆图页：右栏主体始终是地图，选中地标以浮层叠加
    if (state.screen == AtlasScreen.Chronicle) {
        MapDetailWithOverlay(state, explorePaneWidth = explorePaneWidth)
        return
    }
    // 寻址页右栏始终是盲猜地图（题目/进度/计分在左栏）
    if (state.screen == AtlasScreen.Quiz) {
        QuizMapPane(state)
        return
    }
    when (val sel = state.selection) {
        Selection.None -> when (state.screen) {
            AtlasScreen.Settings -> SettingsScreen(state)
            // v0.4 平板「探索」态：主画布保持全屏实时舆图，配合右侧浮动探索工作台联动
            AtlasScreen.Persons -> MapDetailWithOverlay(state, explorePaneWidth = explorePaneWidth)
            else -> EmptyDetailHint(state.screen)
        }
        is Selection.City -> CityDetailPanel(state, sel.modern)
        is Selection.Person -> PersonDetailPanel(state, sel.key)
        is Selection.EventStory -> EventJourneySheet(state, sel.key, expanded = true)
        Selection.MultiSelect -> MultiSelectSheet(state, expanded = true)
        // 平板右栏也走折带：栏宽 400dp、高近整屏，两折自然高 165+325dp 装得下，不必带内滚动。
        Selection.MultiJourney -> MultiJourneySheet(state, expanded = true, band = true,
            onBackToMap = { state.screen = AtlasScreen.Chronicle; state.select(Selection.None) })
        is Selection.Event -> EventDetailPanel(state, sel.id)
        is Selection.Pass -> PassDetailPanel(state, sel.key)
        is Selection.Track -> AudioDetailPanel(state, sel.mp3)
        Selection.SettingsDeepLink, Selection.SettingsAbout -> SettingsScreen(state)
    }
}

/** 平板事件行迹：上半地图、下半详情，避免 400dp 浮层把地图挤成竖缝。 */
@Composable
private fun EventStoryPane(state: AppState, key: String) {
    val story = state.repo.story(key)
    if (story == null) {
        EmptyDetailHint(AtlasScreen.Persons)
        return
    }
    LaunchedEffect(key) {
        if (state.eventJourney.story()?.key != key) state.eventJourney.load(key)
        state.eventJourney.currentStop()?.let { state.timeline.seek(it.year) }
    }
    val year = state.timeline.year()
    var snapshot by remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    LaunchedEffect(year) {
        state.timeline.currentSnapshot()?.let { meta ->
            snapshot = state.repo.loadSnapshot(meta.name).getOrNull()
        }
    }
    LaunchedEffect(Unit) { state.loadExtraLayers() }
    val active = if (state.eventJourney.story()?.key == key) state.eventJourney.index() else -1

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(0.54f)) {
            app.yuji.atlas.map.AtlasMapView(
                snapshot = snapshot,
                ghost = null,
                markers = emptyList(),
                onMarkerClick = {},
                showMarkers = false,
                journeyTracks = emptyList(),
                journeySteps = emptyList(),
                eventStops = story.stops,
                eventCamps = story.camps,
                activeEventStop = active,
                year = year,
                layers = state.mapLayers.copy(markers = false),
                hydro = state.hydro,
                corridors = state.corridors,
                modifier = Modifier.fillMaxSize(),
            )
            TextButton(
                onClick = { state.select(Selection.None) },
                // 贴左而不是贴右：右侧浮动工作台会盖住 TopEnd 的按钮（review P2，静态定位）。
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            ) { Text(state.text("返回地图")) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Box(Modifier.fillMaxWidth().weight(0.46f)) {
            EventJourneySheet(state, key, expanded = true)
        }
    }
}

/** 舆图页右栏：全幅地图 + 选中地标详情浮层。 */
@Composable
private fun MapDetailWithOverlay(
    state: AppState,
    explorePaneWidth: androidx.compose.ui.unit.Dp,
) {
    val year = state.timeline.year()
    val loaded = remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    // 交互 M4（平板侧漏配）：手机端早就改成「失败给原因 + 重试」，平板还是一次性 getOrNull()——
    // 分片读失败就白纸，年份数字照跳，用户既不知道出了什么事也没出路。
    val loadError = remember { mutableStateOf<String?>(null) }
    val retryTrigger = remember { mutableIntStateOf(0) }
    LaunchedEffect(year, retryTrigger.intValue, state.packRevision) {
        val meta = state.timeline.currentSnapshot()
        if (meta == null) {
            loaded.value = null
            loadError.value = "这一年没有对应的疆域分片"
        } else {
            state.repo.loadSnapshot(meta.name)
                .onSuccess { loaded.value = it; loadError.value = null }
                .onFailure { loaded.value = null; loadError.value = it.message ?: "疆域分片读取失败" }
        }
    }
    // 批次3：增强图层只加载一次（repo 内有界 LRU 缓存）
    LaunchedEffect(Unit) { state.loadExtraLayers() }
    val snapshot = loaded.value
    val markers = remember(year, state.packRevision) { app.yuji.atlas.map.buildMarkers(state.repo, year) }
    // 交互 M2（平板侧漏配）：手机端高亮由抽屉派生，平板没有抽屉、状态在 state.selection 里。
    // 不传 selectedId 的话左栏点城市/关隘，右栏地图没有任何选中圈——"左选右览"的对应关系断掉。
    val selectedId = when (val sel = state.selection) {
        is Selection.City -> "city:${sel.modern}"
        is Selection.Pass -> "pass:${sel.key}"
        is Selection.Event -> "event:${sel.id}"
        else -> null
    }
    // 地名避让：手机侧踩过的坑（标签压在浮层上）在平板三栏同样成立——时间轴卡片宽 72%、
    // 编年带贯穿右栏左缘、选中详情卡贴右上，都是盖在地图上的浮层。矩形实测后交给地图，
    // 标签只能绕开或放弃；写死坐标会在不同分录宽度/大字体下失效。
    val chromeRects = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    // 批次 H5 横屏手机实测：右栏被左列表挤到只剩两百来 dp，340dp 的城市卡会整块溢出屏右缘
    // （连「看版图」这一列都切掉）。浮层宽度必须按**当前栏宽**封顶，不能写死。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val paneMaxWidth = maxWidth
        // v0.4 动态按 AdaptiveSpec 宽度避让浮动工作台（不再写死 372dp）
        val rightReserve = if (!state.bareMap && state.explorePaneOpen) explorePaneWidth + 24.dp else 16.dp
        // 原型平板长按探询微卡：命中地标给名字与沿革入口，空白处给经纬度。
        var tabletProbe by remember { mutableStateOf<app.yuji.atlas.map.MapLongPress?>(null) }
        app.yuji.atlas.map.AtlasMapView(
            snapshot = snapshot,
            ghost = null,
            markers = markers,
            selectedId = selectedId,
            onMarkerClick = { m -> state.select(m.id.toSelection()) },
            // 浮层没有「关闭」按钮：点地图空白处收起详情，和手机长按卡的处置一致。
            // 不传的话跟着深链进来的浮层只能靠点另一个地标才能换掉（iPad 实测）。
            onMapClick = { _, _ -> state.select(Selection.None) },
            // 多人并看：平板右栏也画 N 条分色轨道（此前单人行迹也没传，属漏配）
            journeyStops = if (state.selection is Selection.MultiJourney) emptyList() else state.journey.allStops(),
            activeStopIndex = if (state.selection is Selection.MultiJourney) -1 else state.journey.index(),
            journeyTracks = if (state.selection is Selection.MultiJourney) state.multiJourney.tracks() else emptyList(),
            journeySteps = if (state.selection is Selection.MultiJourney) state.multiJourney.steps() else emptyList(),
            activeJourneyStep = if (state.selection is Selection.MultiJourney) state.multiJourney.index() else -1,
            controlsBottom = if (state.bareMap) 16.dp else 152.dp,
            controlsEnd = rightReserve,
            // 底座右侧的缩放胶囊直接操作这份相机状态。
            camera = state.mapCamera,
            year = year,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            chromeObstacles = chromeRects.values.toList(),
            onLongPress = { tabletProbe = it },
            modifier = Modifier.fillMaxSize(),
        )

        // 原型平板长按探询微卡（不抢选中详情，点 ✕ 收起）。
        tabletProbe?.let { probe ->
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 150.dp)
                    .widthIn(max = 300.dp),
                shape = RoundedCornerShape(16.dp),
                elevation = 8.dp,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            probe.marker?.label?.takeIf { it.isNotBlank() } ?: state.text("地图坐标"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "✕",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { tabletProbe = null }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    val lon1 = (probe.lon * 10).roundToInt() / 10.0
                    val lat1 = (probe.lat * 10).roundToInt() / 10.0
                    Text(
                        "$lon1°E · $lat1°N",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val detail = probe.marker?.detail.orEmpty()
                    if (detail.isNotBlank()) {
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    probe.marker?.let { m ->
                        TextButton(
                            onClick = { state.select(m.id.toSelection()); tabletProbe = null },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) { Text(state.text("查看沿革 →"), style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        }

        // 原型平板把图层 chips 常驻在时空浮岛里，不再收进图标按钮。
        var showLayerPanel by remember { mutableStateOf(true) }
        var showSearchPanel by remember { mutableStateOf(false) }

        if (state.bareMap) {
            Surface(
                onClick = { state.toggleBareMap() },
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    state.text("退出净图"),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // v0.4 平板顶部紧凑时空浮岛（年份/年号/大势 + 图层开关 + 搜索，右侧浮动工作台展开时自动避让）
        val era = state.timeline.currentEra()
        if (!state.bareMap) Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 14.dp, end = rightReserve)
                .onGloballyPositioned { chromeRects["yearCard"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { state.openExploreTab(AppState.ExploreTab.Story) },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = state.yearText(year),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                            if (era != null && (era.emperorZh.isNotBlank() || era.era.isNotBlank())) {
                                val sub = when {
                                    era.emperorZh.isBlank() -> state.text(era.era)
                                    era.era.isBlank() || era.era == era.emperorZh -> state.text(era.emperorZh)
                                    else -> "${state.text(era.emperorZh)} · ${state.text(era.era)}"
                                }
                                Text(
                                    text = sub,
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

                    VerticalDivider(modifier = Modifier.height(26.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    // 原型 .t-search-box：搜索框常驻，点击展开检索面板。
                    Surface(
                        onClick = { showSearchPanel = !showSearchPanel },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                        modifier = Modifier.widthIn(min = 170.dp, max = 250.dp).height(34.dp),
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Lucide.Search, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                state.text("搜城池、古人、大事…"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showLayerPanel,
                enter = expandVertically(tween(160)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(120)) + fadeOut(tween(120)),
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
                app.yuji.atlas.ui.components.PaperIsland(shape = RoundedCornerShape(16.dp), elevation = 6.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(selected = L.relief, onClick = { toggle("relief") }, label = { Text(state.text("地形")) })
                        FilterChip(selected = L.hydro, onClick = { toggle("hydro") }, label = { Text(state.text("水系")) })
                        FilterChip(selected = L.corridors, onClick = { toggle("corridors") }, label = { Text(state.text("廊道")) })
                        FilterChip(selected = L.ghost, onClick = { toggle("ghost") }, label = { Text(state.text("残影")) })
                        FilterChip(selected = L.labels, onClick = { toggle("labels") }, label = { Text(state.text("地名")) })
                        FilterChip(selected = L.regions, onClick = { toggle("regions") }, label = { Text(state.text("政区")) })
                        FilterChip(selected = L.territory, onClick = { toggle("territory") }, label = { Text(state.text("疆域")) })
                        FilterChip(selected = L.markers, onClick = { toggle("markers") }, label = { Text(state.text("地标")) })
                    }
                }
            }

        }

        // 原型平板居中轻浮窗：搜索不再挤在顶部浮岛下方，而是盖在地图中央。
        if (showSearchPanel) {
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f))
                    .clickable { showSearchPanel = false },
                contentAlignment = Alignment.Center,
            ) {
                app.yuji.atlas.ui.components.PaperIsland(
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.62f)
                        .clickable(enabled = false) {},
                    shape = RoundedCornerShape(20.dp),
                    elevation = 10.dp,
                ) {
                    Box(Modifier.padding(14.dp)) { SearchPanel(state) }
                }
            }
        }

        // v0.4 平板底部时空底座：沙盘推演激活时切为 SandboxDock，否则展示同期世界史 + 编年尺
        val sandboxActive = state.eventJourney.story() != null || state.journey.current() != null
        if (!state.bareMap) Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 8.dp, end = rightReserve, bottom = 8.dp)
                .onGloballyPositioned { chromeRects["timeline"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (sandboxActive) {
                app.yuji.atlas.ui.components.SandboxDock(state = state)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    app.yuji.atlas.ui.components.WorldSyncCapsule(
                        state = state,
                        year = year,
                        modifier = Modifier.weight(1f),
                    )
                    // 原型平板底座右侧的缩放小胶囊（＋ / － / 复位）
                    app.yuji.atlas.ui.components.PaperIsland(
                        shape = RoundedCornerShape(12.dp),
                        elevation = 4.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { state.mapCamera.zoomBy(1.14f) }, modifier = Modifier.size(28.dp)) {
                                Icon(Lucide.Plus, contentDescription = state.text("放大"), modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { state.mapCamera.zoomBy(1f / 1.14f) }, modifier = Modifier.size(28.dp)) {
                                Icon(Lucide.Minus, contentDescription = state.text("缩小"), modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { state.mapCamera.reset() }, modifier = Modifier.size(28.dp)) {
                                Icon(Lucide.Crosshair, contentDescription = state.text("复位全图"), modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                MapScrubber(
                    state = state,
                    showDynastyRail = true,
                )
            }
        }

        // 交互 M4：加载失败不再白纸——给原因 + 重试。不放「换一年」按钮，平板年份滑杆就在下方。
        loadError.value?.let { err ->
            Card(
                Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 360.dp)
                    .onGloballyPositioned { chromeRects["errorCard"] = it.boundsInRoot() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(state.text("这一年的疆域图未能展开"), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error)
                    Text(err, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Button(onClick = { retryTrigger.intValue++ }) { Text(state.text("重试")) }
                    Text(state.text("或用下方时间轴换一年"), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 选中地标的详情浮层（半透明卡片，贴右侧，不遮住整张地图）
        val sel = state.selection
        val activeAiSheet = state.sheet as? app.yuji.atlas.ui.Sheet.AiGuide
        val panelWidth = when {
            activeAiSheet != null -> 380.dp
            sel is Selection.MultiJourney || sel == Selection.MultiSelect -> 400.dp
            sel is Selection.Person || sel is Selection.City -> 340.dp
            else -> 280.dp
        }.coerceAtMost((paneMaxWidth - 24.dp).coerceAtLeast(160.dp))
        if (!state.bareMap && (activeAiSheet != null || sel != Selection.None)) {
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 14.dp, end = rightReserve)
                    .width(panelWidth)
                    .onGloballyPositioned { chromeRects["detail"] = it.boundsInRoot() },
                elevation = 6.dp,
            ) {
                Box(Modifier.padding(12.dp)) {
                    if (activeAiSheet != null) {
                        AiGuideSheet(
                            state, activeAiSheet.context, activeAiSheet.initialQuestion,
                            onClose = { state.closeSheet() },
                        )
                    } else when (sel) {
                        // 批次 H5：城市卡与其它详情不同——它有三段（沿革 / 十几期归属 / 大事），
                        // 340dp 宽的浮层一屏装不下。走 expanded 分支（可滚 + 大事默认折成一行），
                        // 手机那种整页 LazyColumn 在这里只会被卡底硬切，看不出还能滚。
                        is Selection.City -> CitySheet(state, sel.modern, expanded = true)
                        is Selection.Pass -> PassDetailSheet(state, sel.key)
                        is Selection.Event -> EventSheet(state, sel.id)
                        // 年谱页的主角是地图：人物行迹的线早已画在地图上（journeyStops），
                        // 这里此前落到「此地标暂无详情」——平板跟 ?person= 深链进来只看到一张
                        // 空卡，行迹线在右边画着却没有读数和播放条（iPad 实测）。
                        is Selection.Person -> PersonSheet(state, sel.key, stopsPreview = 3)
                        // 年谱页右栏原先对并看没有任何分支：深链进来只画了 N 条轨道、没有面板，
                        // 平板上看起来「点了链接什么都没发生」。这里把面板补进浮层。
                        Selection.MultiJourney -> MultiJourneySheet(state, expanded = false)
                        Selection.MultiSelect -> MultiSelectSheet(state, expanded = false)
                        else -> Text(state.text("此地标暂无详情"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDetailHint(screen: AtlasScreen) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("◈", style = MaterialTheme.typography.displayLarge, color = AtlasColors.Gold)
            Text(
                when (screen) {
                    AtlasScreen.Chronicle -> "从左侧选一个城池或关隘，在图上定位"
                    AtlasScreen.Persons -> "从左侧选一个人物，看他的行迹"
                    AtlasScreen.Quiz -> "开始挑战后，在右侧地图盲猜扎针"
                    AtlasScreen.Audio -> "从左侧选一支曲子"
                    AtlasScreen.Settings -> "从左侧选一项设置"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }
    }
}

// ---------- 各页签左列表 ----------

/**
 * 人物搜索口径（批次 H12）：与手机 `PersonsScreen` 同一套 —— 中文名 / 英文名 / 别名，
 * 一律忽略大小写。此前平板只做 `it.zh.contains(query)`（大小写敏感、不搜别名与英文），
 * 同一台设备上「手机搜得到、平板搜不到」。
 */
private fun matchesPersonQuery(
    p: app.yuji.atlas.model.PersonProfile,
    query: String,
): Boolean {
    if (query.isBlank()) return true
    val q = query.trim()
    return p.zh.contains(q, ignoreCase = true) ||
        p.en.contains(q, ignoreCase = true) ||
        p.aliases.any { a -> a.contains(q, ignoreCase = true) }
}

@Composable
private fun MapListPane(state: AppState) {
    val passes = state.repo.passes()
    val cities = state.repo.cities()
    var query by remember { mutableStateOf("") }
    // 批次 H12：与手机同一套查询（repo.searchAll + 归一化），只换渲染。
    // 原来这里是 `it.modern.contains(query)`：搜「长安」搜不到西安、搜「洛阳」倒是能中
    // （因为城池 modern 就是「洛阳」），两端口径不一致到读者会以为是两台设备。
    val results = remember(query) {
        if (query.isBlank()) null else state.repo.searchAll(query)
    }
    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(state.text("搜索")) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true)
    LazyColumn {
        item { SectionLabel(tr("城池（${cities.size}）")) }
        // 有归一化命中时先把它们排在前面（「长安（今西安）」），再把裸名包含的补上。
        val hitCities = results?.cities?.map { it.modern }?.toSet() ?: emptySet()
        val cityOrder = cities.sortedBy { c ->
            when {
                results == null -> 0
                c.modern in hitCities -> -1
                else -> 0
            }
        }
        items(
            cityOrder.filter { c ->
                query.isBlank() || results == null || c.modern in hitCities ||
                    c.modern.contains(query) || c.tagZh.contains(query)
            },
            key = { "c:${it.modern}" },
        ) { c ->
            val via = results?.cities?.firstOrNull { it.modern == c.modern }?.viaZh
            SelectableRow(
                if (via != null) "◉ ${c.modern}（${query.trim()}）" else "◉ ${c.modern}",
                onClick = { state.select(Selection.City(c.modern)) },
                selected = state.selection is Selection.City && (state.selection as Selection.City).modern == c.modern,
            )
        }
        item { SectionLabel(tr("关隘（${passes.size}）")) }
        items(
            passes.filter { p ->
                query.isBlank() || p.ancientZh.contains(query) ||
                    p.modernZh.contains(query) || p.key.contains(query, ignoreCase = true)
            },
            key = { "p:${it.key}" },
        ) { p ->
            SelectableRow("◆ ${p.ancientZh}（${p.modernZh}）", onClick = {
                state.select(Selection.Pass(p.key))
                state.timeline.seek(p.focusYear)
            })
        }
        // 大事：平板这台设备上没有「大事」页（列表类抽屉在右栏没有位子），
        // 所以左栏搜索必须能出事件，否则平板读者一条都到不了。
        if (results != null && results.events.isNotEmpty()) {
            item { SectionLabel(tr("大事（${results.events.size}）")) }
            items(results.events, key = { "e:${it.id}" }) { ev ->
                SelectableRow("✎ ${yearShortLabel(ev.year)} ${state.eventBody(ev)}", onClick = {
                    state.select(Selection.Event(ev.id))
                    state.timeline.seek(ev.year)
                })
            }
        }
    }
}

@Composable
private fun PersonListPane(state: AppState) {
    val persons = state.repo.persons()
    val withJourney = persons.filter { state.repo.journeyForPerson(it.key) != null }
    val profileOnly = persons.filter { state.repo.journeyForPerson(it.key) == null }
    var query by remember { mutableStateOf("") }
    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(state.text("搜古人")) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true)
    LazyColumn {
        item {
            Button(onClick = { state.openMultiSelect() }, modifier = Modifier.fillMaxWidth().padding(12.dp)
                .heightIn(min = 48.dp)) { Text(state.text("多人并看（选 2 人及以上）")) }
        }
        item { SectionLabel(tr("历史事件（${state.repo.stories().size}）")) }
        items(state.repo.stories().filter { matchesPersonQuery(it, query) }, key = { "s:${it.key}" }) { s ->
            SelectableRow("◈ ${s.zh}", onClick = {
                state.screen = AtlasScreen.Chronicle
                state.openEventStory(s.key)
            }, selected = state.selection is Selection.EventStory &&
                (state.selection as Selection.EventStory).key == s.key)
        }
        item { SectionLabel(tr("可播放行迹（${withJourney.size}）")) }
        items(withJourney.filter { matchesPersonQuery(it, query) }, key = { "j:${it.key}" }) { p ->
            SelectableRow(p.zh, onClick = { state.select(Selection.Person(p.key)) },
                selected = state.selection is Selection.Person && (state.selection as Selection.Person).key == p.key)
        }
        item { SectionLabel(tr("人物档案（${profileOnly.size}）")) }
        items(profileOnly.filter { matchesPersonQuery(it, query) }, key = { "a:${it.key}" }) { p ->
            SelectableRow(p.zh, onClick = { state.select(Selection.Person(p.key)) },
                selected = state.selection is Selection.Person && (state.selection as Selection.Person).key == p.key)
        }
    }
}

@Composable
private fun QuizListPane(state: AppState) {
    val quiz = state.quiz
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.text("舆图寻址"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(state.text("隐去地名，凭山川直觉在右侧地图扎针，按距离算分。"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!quiz.isFinished() && quiz.totalQuestions() > 0) {
            Text(state.text("第 ${quiz.questionNumber()} / ${quiz.totalQuestions()} 题"),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(quiz.current()?.prompt ?: "", style = MaterialTheme.typography.titleMedium)
        } else if (quiz.isFinished() && quiz.totalQuestions() > 0) {
            Text(state.text("封官：${quiz.rank()}"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(state.text("总分 ${quiz.score()} / 100"))
        }
        // 交互 M8：按状态切换按钮文案，答题中禁用重开（避免旧答案卡残留/进度丢失）
        val inProgress = quiz.totalQuestions() > 0 && !quiz.isFinished()
        Button(
            onClick = { quiz.start() },
            enabled = !inProgress,
        ) {
            Text(when {
                inProgress -> "答题中…"
                quiz.isFinished() && quiz.totalQuestions() > 0 -> "再来一局"
                else -> "开始挑战（10 题）"
            })
        }
    }
}

@Composable
private fun AudioListPane(state: AppState) {
    val tracks = state.repo.guqin()
    val audio = app.yuji.atlas.ui.LocalAudioState.current
    val scope = rememberCoroutineScope()
    LazyColumn {
        items(tracks, key = { it.mp3 }) { t ->
            SelectableRow(
                text = if (audio.current?.mp3 == t.mp3 && audio.isPlaying) "♪ ${t.zh}（正在播放）" else "♪ ${t.zh}",
                onClick = {
                    state.select(Selection.Track(t.mp3))
                    scope.launch { audio.playTrack(t) }
                },
            )
        }
    }
}

@Composable
private fun SettingsListPane(state: AppState) {
    Column(Modifier.fillMaxWidth()) {
        SelectableRow(tr("🔗 打开深链"), onClick = { state.select(Selection.SettingsDeepLink) })
        SelectableRow(tr("📄 数据归属与许可"), onClick = { state.select(Selection.SettingsAbout) })
    }
}

// ---------- 各页签右详情 ----------

/** 寻址页右栏：盲猜地图（showMarkers=false），点选交 QuizEngine。 */
@Composable
private fun QuizMapPane(state: AppState) {
    val quiz = state.quiz
    var answer by remember { mutableStateOf<app.yuji.atlas.engine.QuizEngine.Answer?>(null) }
    var answeredReveal by remember { mutableStateOf<String?>(null) }  // 扎针后才揭晓今名
    // 重开新局清旧答案/揭晓卡，避免上一题今名残留
    LaunchedEffect(quiz.round) { if (quiz.round > 0) { answer = null; answeredReveal = null } }
    val loaded = remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    LaunchedEffect(Unit) {
        state.repo.snapshots().firstOrNull()?.let { loaded.value = state.repo.loadSnapshot(it.name).getOrNull() }
    }
    val snapshot = loaded.value
    Box(Modifier.fillMaxSize()) {
        app.yuji.atlas.map.AtlasMapView(
            snapshot = snapshot,
            ghost = null,
            markers = emptyList(),
            onMarkerClick = {},
            // UX H4：答题后禁用地图点击，防止静默吃掉下一题答案
            onMapClick = if (answer == null) {{ lon, lat ->
                answeredReveal = quiz.current()?.reveal  // answer 会推进 idx，先存
                answer = quiz.answer(listOf(lon, lat))
            }} else null,
            showMarkers = false,
            modifier = Modifier.fillMaxSize(),
        )
        // 原型平板寻址顶部浮条：题号 · 年号 / 题面 / 提示行。
        if (!quiz.isFinished()) {
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                    .widthIn(max = 640.dp).fillMaxWidth(0.9f),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val era = state.timeline.currentEra()
                        val eraSuffix = era?.era?.takeIf { it.isNotBlank() }
                            ?.let { " · ${state.text(it)} (${state.timeline.year()})" }.orEmpty()
                        Text(
                            state.text("舆图寻址 · 第 ${quiz.questionNumber()} / ${quiz.totalQuestions()} 题") + eraSuffix,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            state.text("退出寻址"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { state.screen = AtlasScreen.Chronicle }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    val prompt = quiz.current()?.prompt.orEmpty()
                    val promptTitle = prompt.lineSequence().firstOrNull().orEmpty()
                    val promptClue = prompt.lineSequence().drop(1).joinToString(" ")
                    Text(
                        state.text("请扎针定址：") + "「$promptTitle」",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (promptClue.isNotBlank()) {
                        Text(
                            promptClue,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        answer?.let {
                            state.text("落针距目标约 ${it.distanceKm.toInt()} km · 本题 +${it.points} 分 · 点「下一题」继续")
                        } ?: state.text("地名已隐藏 · 凭山河线索，在地图上轻点落针"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        answer?.let {
            Card(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(state.text("距目标 ${it.distanceKm.toInt()} km · 得 ${it.points} 分"),
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    // 题干不剧透今名，扎针后才揭晓
                    if (answeredReveal != null) {
                        Text(answeredReveal!!, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    // UX H4：明确下一题按钮（最后一题看封官）
                    Button(onClick = { answer = null; answeredReveal = null }) {
                        Text(if (quiz.isFinished()) "看封官" else "下一题 →")
                    }
                }
            }
        }
    }
}

@Composable
private fun CityDetailPanel(state: AppState, modern: String) {
    // 复用 CitySheet 内容，expanded=true 让它在平板右栏占满（移除抽屉的高度约束）
    CitySheet(state, modern, expanded = true)
}

@Composable
private fun PersonDetailPanel(state: AppState, key: String) {
    // 平板没有抽屉栈：从事件出场人物跳过来时，必须给一条回事件的路，
    // 否则右栏换成人物后事件上下文就丢了。
    val returnKey = state.eventReturnKey
    Column(Modifier.fillMaxSize()) {
        if (returnKey != null) {
            TextButton(onClick = { state.openEventStory(returnKey, reset = false) },
                modifier = Modifier.padding(horizontal = 8.dp)) { Text(state.text("返回事件行迹")) }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) { PersonSheet(state, key, expanded = true) }
    }
}

@Composable
private fun EventDetailPanel(state: AppState, id: String) = EventSheet(state, id)

@Composable
private fun PassDetailPanel(state: AppState, key: String) = PassDetailSheet(state, key)

@Composable
private fun AudioDetailPanel(state: AppState, mp3: String) {
    AudioScreen(state)
}

// ---------- 辅助 ----------

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
private fun SelectableRow(text: String, onClick: () -> Unit, selected: Boolean = false) {
    // UX M2：选中项高亮背景，让用户看清「我选的就是右栏这个」
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer
                        else androidx.compose.ui.graphics.Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}


