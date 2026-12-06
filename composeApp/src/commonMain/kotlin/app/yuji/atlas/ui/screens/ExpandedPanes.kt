package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.toSelection
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearSpanLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 平板 Expanded 布局的左列表面板：按当前页签显示可选项，点击设置 state.selection。
 * 左栏在手机端不存在（手机走抽屉），数据全部复用仓库层。
 */
@Composable
fun ListPane(state: AppState) {
    Column(Modifier.fillMaxSize()) {
        Text(
            when (state.screen) {
                AtlasScreen.Chronicle -> "年谱 · 地标"
                AtlasScreen.Persons -> "人物"
                AtlasScreen.Quiz -> "寻址"
                AtlasScreen.Audio -> "古琴曲目"
                AtlasScreen.Settings -> "设置"
            },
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

/** 平板 Expanded 布局的右详情面板：观察 state.selection 渲染对应详情。 */
@Composable
fun DetailPane(state: AppState) {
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
    // 年谱页：右栏主体始终是地图，选中地标以浮层叠加（设计第 3 节）
    if (state.screen == AtlasScreen.Chronicle) {
        MapDetailWithOverlay(state)
        return
    }
    // 寻址页右栏始终是盲猜地图（题目/进度/计分在左栏）
    if (state.screen == AtlasScreen.Quiz) {
        QuizMapPane(state)
        return
    }
    when (val sel = state.selection) {
        Selection.None -> if (state.screen == AtlasScreen.Settings) SettingsScreen(state) else EmptyDetailHint(state.screen)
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
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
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
private fun MapDetailWithOverlay(state: AppState) {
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
            year = year,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            chromeObstacles = chromeRects.values.toList(),
            modifier = Modifier.fillMaxSize(),
        )

        // 书衣年谱批次4：平板疆域左缘同样贯穿编年带，点段跳年/拖动 scrub 与手机同一只手。
        // 展开态显示朝代全名（compact=false），签名物件在宽屏上也成立。
        app.yuji.atlas.ui.components.ChronicleBand(
            timeline = state.timeline,
            yearRange = state.repo.yearRange(),
            modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight().padding(vertical = 8.dp)
                .onGloballyPositioned { chromeRects["band"] = it.boundsInRoot() },
            compact = false,
            width = 44.dp,
            // 批次H11：竖带跟着时间视窗缩放
            viewRange = state.timelineRange,
                onDynastyPick = { state.enterDynastySlot(it) },
        )

        // 交互 S5：平板/横屏右栏补时间轴——核心「拖年份看疆域」功能在宽屏上补齐
        // 批次4：年份滑块收窄到时间视窗内（视窗由手机抽屉的双手柄设置，跨页保留）
        val viewRange = state.timelineRange
        val globalRange = state.repo.yearRange()
        Card(
            Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth(0.72f)
                .onGloballyPositioned { chromeRects["timeline"] = it.boundsInRoot() },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = yearLabel(year),
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    // 视窗区间只在**缩小后**才写：全域时它与左边那个年份重复
                    // （「公元前 403 年　公元前 403 年 – 公元 1948 年」），而恰恰是全域时
                    // 最没有歧义——右栏只有一条滑轨，两端就是全域两端。
                    if (!TimelineWindow.isFull(viewRange, globalRange)) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = yearSpanLabel(viewRange.first, viewRange.last),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // 批次H11：平板没有滑轨可捏，缩放只能靠这个菜单
                    var tabletMenu by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { tabletMenu = true }) {
                            Text(
                                text = if (TimelineWindow.isFull(viewRange, globalRange)) "朝代" else "带回全域",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        DropdownMenu(expanded = tabletMenu, onDismissRequest = { tabletMenu = false }) {
                            for (e in TimelineWindow.entries(globalRange)) {
                                DropdownMenuItem(
                                    text = { Text(e.name) },
                                    onClick = { tabletMenu = false; state.zoomToWindow(e.range, e.anchor) },
                                )
                            }
                        }
                    }
                }
                Slider(
                    value = year.toFloat().coerceIn(viewRange.first.toFloat(), viewRange.last.toFloat()),
                    onValueChange = { state.timeline.seek(it.toInt().coerceIn(viewRange)) },
                    valueRange = viewRange.first.toFloat()..viewRange.last.toFloat(),
                )
                // 横向滚动条，与手机「年份快选」同一只手：站点有几十个（快照起始年 + 大事年），
                // 试过 FlowRow 自动换行——卡片会被撑到半屏高，地图被压没，已回退。
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.timeline.stations().filter { it in viewRange }.forEach { stationYear ->
                        // UX L1：与手机「年份快选」同口径——显示「朝代 年份」，不再是裸数字（-403/-330 看不出是哪朝）
                        val snap = state.repo.snapshots().firstOrNull { it.fromYear == stationYear }
                        val dynasty = snap?.caption?.substringBefore("（")?.substringBefore("·")?.trim().orEmpty()
                        val chipLabel = if (dynasty.isNotBlank() && dynasty.length <= 8) "$dynasty $stationYear" else stationYear.toString()
                        FilterChip(
                            selected = kotlin.math.abs(stationYear - year) < 5,
                            onClick = { state.timeline.seek(stationYear) },
                            label = { Text(chipLabel) },
                        )
                    }
                }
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
        if (activeAiSheet != null || sel != Selection.None) {
            Card(
                Modifier.align(Alignment.TopEnd).width(panelWidth).padding(12.dp)
                    .onGloballyPositioned { chromeRects["detail"] = it.boundsInRoot() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
            ) {
                Box(Modifier.padding(12.dp)) {
                    if (activeAiSheet != null) {
                        AiGuideSheet(state, activeAiSheet.context, activeAiSheet.initialQuestion)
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
    LazyColumn {
        items(tracks, key = { it.mp3 }) { t ->
            SelectableRow(
                text = if (audio.current?.mp3 == t.mp3) "♪ ${t.zh}（正在播放）" else "♪ ${t.zh}",
                onClick = {
                    state.select(Selection.Track(t.mp3))
                    audio.current = t
                    audio.error = null
                    // 播放失败要有明确原因（不静默吞异常）
                    runCatching { audio.live.player.play(audioUriOf(t)) }
                        .onFailure { audio.error = "播放失败：${it.message ?: "未知错误"}" }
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

/** 音频 URI 构造（与 AudioScreen 内部一致）。 */
internal fun audioUriOf(track: app.yuji.atlas.model.GuqinTrack): String {
    val name = track.mp3.substringAfterLast("/")
    return app.yuji.atlas.generated.resources.Res.getUri("files/atlas/audio/$name")
}
