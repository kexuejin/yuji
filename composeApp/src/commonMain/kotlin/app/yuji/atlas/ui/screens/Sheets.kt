package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.theme.bookProseStyle
import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.yearSpanLabel
import app.yuji.atlas.ui.yearSpanShort
import app.yuji.atlas.map.toSheet
import app.yuji.atlas.map.EraOwnership
import app.yuji.atlas.map.PolityHistory
import app.yuji.atlas.map.latestEraAt
import app.yuji.atlas.map.ownershipTransitions
import app.yuji.atlas.map.rowForAnswer
import app.yuji.atlas.ui.toSelection
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.data.NarrativeIndex
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.EventWhen
import app.yuji.atlas.ui.components.PlaySpeed
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.components.YearInput
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color

/** 时间轴抽屉：朝代视窗 chips（改窗口）+ 年份快选 chips（改年份）+ 年份滑动微调。区别于桌面端的横向长条。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineSheet(state: AppState) {
    val range = state.repo.yearRange()
    val stations = state.timeline.stations()
    val current = state.timeline.year()

    // 批次H11：本抽屉在批次H11 里长高了一行「朝代视窗」chips，纵向溢出后
    // 「朝代视窗」标题会被系统导航栏压住、chips 整个看不见（真机 1080×2400 实测）。
    // 与城市沿革同一个解法：整列 verticalScroll，内容短时按内容收高、长时才滚。
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(state.text("拖动时间轴"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        // 批次H16：滑轨是 2351 年压在约 900px 上，1 年 ≈ 0.4px，手指拖不出「公元 755 年」。
        // 心里有具体年份时最直接的路是写出来——所以给输入框，而不是再加一根更细的滑轨。
        var yearDialog by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(yearLabel(current),
                style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { yearDialog = true }) {
                Text(state.text("跳到某一年"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
        if (yearDialog) JumpToYearDialog(
            range = range,
            onDismiss = { yearDialog = false },
            onJump = { year ->
                // 目标落在当前视窗外时必须先放开视窗：书脊与滑轨都会把落点钳回窗外，
                // 否则会出现「跳到 755，却停在窗外某年」的错觉。
                if (year !in state.timelineRange) state.resetTimelineRange()
                state.timeline.seek(year)
                yearDialog = false
            },
        )

        // 批次4：时间视窗双手柄（迁回网页版可缩放时间轴）——两个手柄收窄年份窗口，
        // 下面的年份滑块精度随之提高。双击视窗行复位到全局。拖手柄只改视窗、不改当前年份。
        val viewRange = state.timelineRange
        val globalFloat = range.first.toFloat()..range.last.toFloat()
        Text(state.text("时间视窗 · 拖两端、滑轨捏合或选朝代 · 双击复位"), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 批次H16：原来两根独立 Slider 各管一端，用户要先把左手柄拖进画面再拖右手柄，
        // 而且拖过界时会互相打架。改一根双手柄 RangeSlider：两个柄同一条轨道，
        // 端点的相对位置一眼可见（这是「视窗」这个概念唯一需要表达的东西）。
        RangeSlider(
            value = viewRange.first.toFloat().coerceIn(globalFloat)..
                viewRange.last.toFloat().coerceIn(globalFloat),
            onValueChange = { r -> state.setTimelineRange(r.start.toInt(), r.endInclusive.toInt()) },
            valueRange = globalFloat,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { state.resetTimelineRange() })
        }, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(state.text("起点 ${viewRange.first}"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state.text("终点 ${viewRange.last}"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 年份滑块（批次4：收窄到视窗内，提高该段的拖动精度）
        Slider(
            value = current.toFloat().coerceIn(viewRange.first.toFloat(), viewRange.last.toFloat()),
            onValueChange = { state.timeline.seek(it.toInt().coerceIn(viewRange)) },
            valueRange = viewRange.first.toFloat()..viewRange.last.toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )

        // 批次H11：朝代视窗 chips——与首屏滑轨的「朝代」菜单同一口径（窗口设成该朝槽 + 跳锚点年）。
        // 和下面那排的区别：那个只换年份、不动窗口；这排换窗口。
        Text(state.text("朝代视窗"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimelineWindow.entries(range).forEach { entry ->
                AssistChip(
                    onClick = { state.zoomToWindow(entry.range, entry.anchor) },
                    label = { Text(entry.name) },
                )
            }
        }

        // 年份快选 chips（批次H11 由「朝代快选」改名：这排只是 seek 到某个快照年、不动时间窗，
        // 与上面那排「朝代视窗」并列时两个名字都带「朝代」，真机上要靠副标题才分得清是哪一种）。
        Text(state.text("年份快选"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            stations.forEach { year ->
                // UX L1：chip 显示朝代名 + 年份，不再是裸数字
                val snap = state.repo.snapshots().firstOrNull { it.fromYear == year }
                val dynasty = snap?.caption?.substringBefore("（")?.substringBefore("·")?.trim().orEmpty()
                FilterChip(
                    selected = kotlin.math.abs(year - current) < 5,
                    onClick = { state.timeline.seek(year) },
                    label = { Text(if (dynasty.isNotBlank() && dynasty.length <= 8) "$dynasty $year" else year.toString()) },
                )
            }
        }

        // M9（WP-28）：同期世界史轻量对照胶囊（离线可用，空区间自动隐藏）
        app.yuji.atlas.ui.components.WorldSyncCapsule(state = state, year = current, modifier = Modifier.fillMaxWidth())

        // 当前快照说明
        state.timeline.currentSnapshot()?.let { snap ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(snap.caption, style = MaterialTheme.typography.bodyMedium)
                    if (snap.note.isNotBlank()) Text(snap.note, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 当年大事（交互 M1：改 LazyColumn + weight，事件多的年份可滚动看到全部）
        // 批次 H12：757 条大事摊在 2351 年上，76% 的年份一条都没有。原来只写「这一年暂无
        // 记载的大事」，等于把「往哪边拖」这个唯一有用的信息也吞了。改成三态：有就列；
        // 没有就给此前/此后最近各一条并可跳；全库都没有更早更晚才真是空。
        val events = state.repo.eventsForYear(current)
        if (events.isNotEmpty()) {
            Text(state.text("当年大事（${events.size}）"), style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(events, key = { it.id }) { ev ->
                    Card(
                        Modifier.fillMaxWidth().clickable { state.openSheet(Sheet.Event(ev.id)) },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(state.eventHeadline(ev), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            // 标题不能还叫「当年大事」：内容是别年的事，那叫谎报。
            val before = state.repo.nearestEventBefore(current)
            val after = state.repo.nearestEventAfter(current)
            Text(state.text("本年无载"), style = MaterialTheme.typography.titleMedium)
            if (before == null && after == null) {
                Text(state.text("载籍里这一年之前与之后都没有事件记录。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                NearestEventRow(state, "此前最近", before, current)
                NearestEventRow(state, "此后最近", after, current)
            }
        }
    }
}

/**
 * 某一年的「同年片」答案（批次 H2）。
 *
 * [year] 是**答案对应的年份**：渲染前必须拿它和当前年份比对。滑轨/播放一年一跳，
 * 若只存「最近一次查到的行」，拖动过程中会把去年的答案连着今年的年份一起印出来——
 * 那种错看起来完全正常，比空白难查得多。
 *
 * 批次 H4：本文件私有 → 包内可见。长按卡的「历代」也接同年片，两处必须共用同一套
 * 年份戳与「无片 / 失败 / 无载」三态语义，否则同一年份在抽屉和卡片上会有两种口径。
 */
internal data class YearAnswer(
    val year: Int,
    /** null = 这一年载籍里没有疆域片。 */
    val row: EraOwnership?,
    /** 非空 = 读片失败，界面退回「最近一片」并注明。 */
    val error: String? = null,
)

/** 城池详情抽屉：沿革说明 + 历代归属 + 相关大事。 */
@Composable
fun CitySheet(state: AppState, modern: String, expanded: Boolean = false) {
    // UX H2：先查 cities，找不到再用 gazetteer 古地名兜底（如「黄州」只存在于 gazetteer）
    val city = state.repo.cities().firstOrNull { it.modern == modern }
    val place = if (city == null) state.repo.findPlace(modern) else null
    // 批次 G2：此地大事按年升序。上游按「政权/事件重要性」排，读起来年份忽前忽后；
    // 沿革页的读者是在拼一条时间线，顺序错了就得自己在脑子里重排。
    val events = remember(modern) { state.repo.eventsForCity(modern).sortedBy { it.year } }
    val coord = city?.coord ?: place?.coord
    val lon = coord?.getOrNull(0)
    val lat = coord?.getOrNull(1)

    // 批次 F2：历代归属并进沿革抽屉。此前只能在舆图上长按空地二级展开，
    // 而「这座城历代属谁」正是沿革页最该回答的问题——同页读完，不用先猜坐标再长按。
    // null = 还在翻检（与「翻完但一条都没有」区分开，不拿空状态冒充答案）。
    // 批次 G1：这里保留**未折叠**的 15 片，因为「当前年份落在哪一片」要连「无载」的片一起看
    // （折叠后的换手行会跳过无载，把北宋已不在疆域的城一路答成唐）。
    val history = remember(modern) { PolityHistory(state.repo) }
    var eras by remember(modern) { mutableStateOf<List<EraOwnership>?>(null) }
    LaunchedEffect(modern, lon, lat) {
        if (lon != null && lat != null) eras = history.at(lon, lat)
    }

    // 批次 H2：同年片。15 片代表年份只够答「换过几次主人」；用户拖到 950 年问「此刻归谁」，
    // 锚片里最近的是 679（唐），而 950 年其实是后周——近似值看不出是近似。
    // 这里补读**正好覆盖当年**的那一片（只 1 片），把「最近一片」升级成「同年片」。
    val cur = state.timeline.year()
    var answer by remember(modern) { mutableStateOf<YearAnswer?>(null) }
    LaunchedEffect(modern, cur, lon, lat) {
        if (lon == null || lat == null) return@LaunchedEffect
        // 220ms 防抖：年份一年一跳，每跳都解压一片 250KB 会把拖动和播放拖成幻灯片。
        // 延迟期间 key 变了协程即被取消，「停下才翻」不需要另写计时器。
        kotlinx.coroutines.delay(220)
        answer = history.atYear(lon, lat, cur).fold(
            onSuccess = { YearAnswer(cur, it) },
            onFailure = { YearAnswer(cur, null, it.message ?: "疆域片读取失败") },
        )
    }
    val nowAnswer = answer?.takeIf { it.year == cur }

    // 批次 H3：跳年之后手机只留一条回执（平板浮层不挡地图，见 AppState.jumpToYear）
    if (!expanded && state.cityPeek) {
        CityPeekBar(state, city, place, modern, cur, nowAnswer)
        return
    }

    if (expanded) {
        // 平板：右栏浮层只有 340dp 宽，「沿革 + 十几期归属 + 此地大事」一屏装不下。
        // 旧版用 weight(1f) 把大事按到剩余高度里，列表在卡底被硬切——切在一条大事中间，
        // 看着像排版坏了；抽屉又没有滚动条，用户以为内容就到这里为止（iPad 实测）。
        //
        // 现在分两段处置：
        //  1. 整段可滚：`Column + verticalScroll` 而不是 LazyColumn——它**内容短时按内容收高**，
        //     内容长时才滚。LazyColumn 会一直吃到父约束的最大高度，于是「折起来」以后
        //     卡片反而变成一张顶到屏底的空纸。
        //  2. 大事默认折成一行「此地大事 N 条 ▸」：沿革页最该先回答的是「这座城此刻归谁、
        //     换过几次主人」，而那十几条大事是第二个问题。要点开才铺开，铺开后仍可收起。
        //     批次 H9：折叠态改由 AppState 按城记（原先 remember(modern)，关掉抽屉就忘）。
        val eventsOpen = state.isCityEventsOpen(modern)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CityIntro(city, place, modern, cur, state::text, state::dataText)
            if (lon != null && lat != null) CityEraSection(state, eras, nowAnswer, cur)
            if (events.isNotEmpty()) {
                CityEventsFold(count = events.size, open = eventsOpen,
                    onToggle = { state.toggleCityEvents(modern) })
                if (eventsOpen) {
                    CityEventsHeader()
                    events.forEach { ev -> CityEventRow(state, ev) }
                }
            }
            app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                state = state,
                initialFocus = app.yuji.atlas.engine.GraphFocus.Place(modern),
                onPersonOpen = { state.openPerson(it) },
                onEventOpen = { openGraphEvent(state, it) },
            )
        }
    } else {
        // 手机抽屉：整页可滚。真机加进历代归属后，原来的固定 Column 把「三国」那一行
        // 直接裁在屏幕外——抽屉没有滚动条，用户以为内容就到这里为止。
        LazyColumn(Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { CityIntro(city, place, modern, cur, state::text, state::dataText) }
            if (lon != null && lat != null) item { CityEraSection(state, eras, nowAnswer, cur) }
            if (events.isNotEmpty()) {
                item { CityEventsHeader() }
                items(events, key = { it.id }) { ev -> CityEventRow(state, ev) }
            }
            item {
                app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                    state = state,
                    initialFocus = app.yuji.atlas.engine.GraphFocus.Place(modern),
                    onPersonOpen = { state.openPerson(it) },
                    onEventOpen = { openGraphEvent(state, it) },
                )
            }
        }
    }
}

/**
 * 批次 H3：跳年后的「城市回执」——一条贴着地图的城市抬头。
 *
 * 手机沿革页点「看版图」原本会把抽屉整个收掉：版图是露出来了，可「我在看哪座城、
 * 这一刻它归谁」也跟着没了，得重新点一遍城市列表。折成一条就两头都留着：
 * 版图露出大半，抬头写清此刻的答案，点一下展开回整页沿革。
 */
@Composable
private fun CityPeekBar(
    state: AppState,
    city: app.yuji.atlas.model.CityLore?,
    place: app.yuji.atlas.model.PlaceGazetteer?,
    modern: String,
    cur: Int,
    answer: YearAnswer?,
) {
    val name = city?.modern ?: place?.name ?: modern
    val tag = city?.tagZh?.takeIf { it.isNotBlank() }
    val ownership = when {
        answer == null -> "翻检这一年的疆域…"
        answer.error != null -> "同年片读取失败 · 可展开看历代归属"
        answer.row == null -> "这一年载籍里没有疆域图"
        answer.row.polityZh == null -> "同年片 ${yearSpanShort(answer.row.year, answer.row.toYear)}：无载"
        else -> buildString {
            append(answer.row.polityZh)
            answer.row.regionZh?.let { append(" · ").append(it) }
            append("（${yearSpanShort(answer.row.year, answer.row.toYear)} 年片）")
        }
    }
    Column(
        Modifier.fillMaxWidth()
            .clickable { state.exitCityPeek() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildString {
                    tag?.let { append(it).append(" · ") }
                    append(name).append(" · ").append(yearLabel(cur))
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(state.text("展开沿革 ▸"), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
        Text(ownership, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun CityIntro(
    city: app.yuji.atlas.model.CityLore?,
    place: app.yuji.atlas.model.PlaceGazetteer?,
    modern: String,
    cur: Int,
    translate: (String) -> String = { it },
    dataText: (String, String?) -> String = { zh, _ -> translate(zh) },
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 批次 H8：沿革页也能转给别人。复制的**是地名**，不是坐标——`?place=` 回来的是
        // 「同一座城」，而坐标只回到一个点：落在城里还是城外，取决于当初长按的是哪一像素。
        // 而且地名必须配年份一起走：这张卡最要紧的那一行（「当前 950 归谁」）是年份的函数，
        // 只复制地名，对方打开看到的是他此刻的年份配我这一页的城。
        //
        // 链接里写的是 [modern]（Sheet.City 的键、也是 ?place= 解析的目标），不是标题上的
        // 古名：标题写「长安」，可 cities 里存的是今名「西安」，拿古名拼链接会解析不回来。
        //
        // 位置在标题**下一行**右对齐，不挤进标题那一行：平板右栏只有约 296dp 可用宽，
        // 「复制链接」占掉 50dp 后，headlineSmall 的「关中四塞 · 汉唐帝都」会被折成
        // 「…汉唐帝 / 都」（iPad 基准实拍）——为了一个次要动作把城名挤断，是本末倒置。
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                city?.let { dataText(it.tagZh, it.tagEn) } ?: place?.name ?: "古城",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            // 名字为空就不给入口：`?place=` 空值的链接会被解析器判无效（年份与地名数量对不上），
            // 而按钮仍会说「已复制」——一条复制出去打不开的链接，比没有这个按钮更糟。
            // 现有数据 189 条 gazetteer / 87 座城都有 modern（已核），这道判断是给将来改数据留的。
            val linkName = modern.trim()
            if (linkName.isNotEmpty()) {
                CopyLinkText(
                    link = { DeepLinkParser.build(listOf(cur), listOf(linkName)) },
                    resetKey = linkName,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
        when {
            city != null -> Text(dataText(city.descZh, city.descEn), style = bookProseStyle(MaterialTheme.typography.bodyMedium))
            place != null -> {
                // 古地名：显示今名与坐标，给出路（在人物页看相关行迹）
                Text(tr("古地名 · 今${place.modern}（${place.coord.getOrNull(0) ?: "?"}, ${place.coord.getOrNull(1) ?: "?"}）"),
                    style = MaterialTheme.typography.bodyMedium)
                Text(tr("别名：${place.aliases.joinToString("、")}"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("在「人物」页搜苏轼，看他 1080 年贬谪黄州的行迹。"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            else -> Text(tr("暂无「$modern」的沿革资料"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 历代归属：每朝一片代表疆域，压成「换主人的那几期」。
 *
 * 批次 G1 补两件事：
 * 1. 每行带上这一片的**覆盖年份**（「唐 · 679—685」）。只写起始年时，读者会把它当断代结论；
 *    写清区间等于说明「这是从哪一段疆域图里看出来的」，不冒充史书。
 * 2. 顶部一行「当前年份是哪个政权」——沿革页是在跟时间轴对话，用户往往先拖到某年
 *    再点开这座城，此刻最想问的是「我现在看的这一年，它归谁」。
 *
 * 批次 H2：那一行不再用「最近的一片」近似，而是 [PolityHistory.atYear] 的**同年片**；
 * 清单（15 片）仍在，它答的是另一个问题：这块地换过几次主人。
 */
@Composable
private fun CityEraSection(
    state: AppState,
    eras: List<EraOwnership>?,
    answer: YearAnswer?,
    cur: Int,
) {
    BoxWithConstraints {
    // 平板右栏浮层只有约 284dp 可用宽（手机册页内是 323dp）：一行装不下
    // 「汉（郡国并行）+ 西汉 · 前 202—175 + 看版图 ▸」，政权名会被挤成四行或截成「汉（郡国…」。
    // 窄容器里把动作收成一个 ▸——段落说明已经写明
    // 「点一期跳到该年看版图」，这一列不必每行都重复一遍。
    val narrow = maxWidth < 300.dp
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(state.text("历代归属"), style = MaterialTheme.typography.titleMedium)
        Text(state.text("当前年份取那一片疆域图；下方每朝取一片代表疆域，点一期跳到该年看版图"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            eras == null -> Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(state.text("翻检历代疆域…"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            eras.isEmpty() -> Text(state.text("历代多不在载籍疆域内（海上 / 境外 / 羁縻之外）"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                val rows = remember(eras) { ownershipTransitions(eras) }
                // 同年片还没回来时，仍要能说点真话：最近的一片是哪个（并标明是近似）
                val nearest = remember(eras, cur) { latestEraAt(eras, cur) }
                val picked = remember(rows, answer) { rowForAnswer(rows, answer?.row) }
                CurrentEraLine(state, answer, nearest, cur)
                if (rows.isEmpty()) {
                    Text(state.text("已在载的这 ${eras.size} 片里，此地都不在疆域图内"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    if (rows.size == 1) {
                        Text(state.text("有载的历代皆属「${rows.first().polityZh}」· 无变迁"),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    rows.forEach { e ->
                        EraRow(state, e, current = e == picked, narrow = narrow)
                    }
                }
            }
        }
    }
    }
}

/**
 * 「当前这一年归谁」：优先同年片（H2），没有就说明为什么没有——绝不再拿更早的片冒充。
 * 只有读片失败时才退回最近一片，并把「这是退路」写在脸上。
 */
@Composable
private fun CurrentEraLine(state: AppState, answer: YearAnswer?, nearest: EraOwnership?, cur: Int) {
    val en = state.locale == app.yuji.atlas.ui.text.AppLocale.En
    val year = state.yearText(cur)
    val text = when {
        answer == null -> if (en) "Current $year · reading this year's map…" else "当前 $year · 翻检这一年的疆域图…"
        answer.error != null -> {
            val back = nearest?.let {
                val span = state.spanLine(it.year, it.toYear)
                "$span: ${it.polityZh ?: "—"}"
            }
            if (en) "Current $year · same-era map unreadable (${answer.error}); fell back to the nearest slice ${back ?: "none"}"
            else "当前 $year · 同年片读取失败（${answer.error}），退回最近一片 ${back ?: "无"}"
        }
        answer.row == null -> if (en) "Current $year · no map in the record covers this year" else "当前 $year · 载籍里没有覆盖这一年的疆域图"
        answer.row.polityZh == null -> if (en) {
            "Current $year · the ${state.spanLine(answer.row.year, answer.row.toYear)} slice is empty (offshore / beyond the frontier / outside the jimi system)"
        } else {
            "当前 $year · 同年片 ${yearSpanShort(answer.row.year, answer.row.toYear)} 无载（海上 / 境外 / 羁縻之外）"
        }
        else -> buildString {
            append(if (en) "Current " else "当前 ").append(year)
            append(if (en) " · same-era map " else " · 同年片 ")
            val span = state.spanLine(answer.row.year, answer.row.toYear)
            append(span).append(if (en) ": " else "：")
            append(answer.row.polityZh)
            answer.row.regionZh?.let { append(" · ").append(it) }
        }
    }
    Text(text, style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface)
}

/** 一行归属：政权 / 朝代 · 片覆盖年份 / 看版图。当前年所属的那一期垫一层朱砂淡底。 */
@Composable
private fun EraRow(state: AppState, e: EraOwnership, current: Boolean, narrow: Boolean) {
    Row(Modifier.fillMaxWidth()
        .background(
            if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            MaterialTheme.shapes.small,
        )
        // 左右内边距给所有行都留着：只在当前行加内边距会让文字在跳年时左右抖一下
        .clickable { jumpToYear(state, e.year) }
        .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(e.polityZh ?: "—", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        // 平板浮层只有 340dp：「汉（郡国并行）」这类长政权名宁可折成省略号，也不能挤成四行
        Text(state.eraLine(e.eraZh, e.year, e.toYear),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        Text(if (narrow) "▸" else "看版图 ▸", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

/**
 * 沿革页的两种跳年（归属行 / 大事行）走同一条路：跳年 + 让舆图露出来。
 * 批次 H3：处置交给 AppState——它知道自己在哪种容器里（平板浮层不挡地图，就地留着；
 * 手机折成一条城市回执）。此前这里一律清栈，点了「看版图」就连城市一起丢了。
 */
private fun jumpToYear(state: AppState, year: Int) = state.jumpToYear(year)

/**
 * 「此地大事」的折叠抬头（平板浮层用）。
 *
 * 为什么默认折起来：340dp 宽的侧卡装不下「十几期归属 + 全部大事」，旧版把大事按到
 * 剩余高度里，行被卡底切断（一条大事只露半行）。大事是继「此刻归谁 / 换过几次主人」
 * 之后的第二个问题，先给一行条数与出口，读者要读再展开——展开后仍可收起。
 */
@Composable
private fun CityEventsFold(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr("此地大事"), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(
            text = if (open) "收起 ▴" else "$count 条 · 展开 ▾",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

@Composable
private fun CityEventsHeader() {
    Column {
        Text(tr("此地大事"), style = MaterialTheme.typography.titleMedium)
        // UX M7：这些大事是跨时代的，与当前时间轴年份无关（不说会被当成「这一年的存档」）；
        // 批次 G2：再点明可以点——点一条直接跳到该年，与「历代归属」是同一只手。
        Text(tr("（此地跨时代的大事，按年排列；点一条跳到该年看舆图）"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 「本年无载」时的路标（批次 H12）：此前/此后最近各一条，点击跳到那一年。
 *
 * 为什么只给一条：它回答的是「往哪边拖」，不是「该读什么」。想看某一带的全部事件
 * 要走到「事件 · 大事」页——那里 757 条都在。给三条也还是不够，给三十条就把抽屉变成列表页。
 */
@Composable
private fun NearestEventRow(
    state: AppState,
    label: String,
    ev: app.yuji.atlas.model.LandmarkEvent?,
    current: Int,
) {
    if (ev == null) {
        Text(state.text("$label：没有更早的记载了"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val gap = if (ev.year < current) current - ev.year else ev.year - current
    Row(Modifier.fillMaxWidth()
        .clickable { state.jumpToYear(ev.year) }
        .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(state.text("$label · 相隔 $gap 年"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state.eventHeadline(ev, withMonth = true),
                style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Text(state.text("跳过去 ▸"), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun CityEventRow(state: AppState, ev: app.yuji.atlas.model.LandmarkEvent) {
    val sources = state.repo.sourcesFor(ev.id)
    Row(Modifier.fillMaxWidth()
        .clickable { jumpToYear(state, ev.year) }
        .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(state.eventHeadline(ev, short = true),
                style = MaterialTheme.typography.bodySmall)
            // 批次 H18：有出处才写。757 条里只有 199 条有，缺的就不写——
            // 补一句「出处不详」会把六成事件变成噪音。
            EventWhen.sourcesLine(sources, english = state.locale == app.yuji.atlas.ui.text.AppLocale.En)?.let { line ->
                Text(line, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(state.text("看该年 ▸"), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * 视窗被收窄时的说明条：事件沙盘与人物行迹共用（批次 F3 起人物也收窗）。
 * 收窄一定要说清楚「为什么滑块只剩这一段」并给一条退路——不说的话，用户会以为时间轴坏了。
 */
@Composable
private fun TimelineFocusNote(state: AppState) {
    state.eventRange?.let { r ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(state.text("⏱ 时间视窗聚焦 ${yearSpanLabel(r.first, r.last)}"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { state.releaseEventRange() },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text(state.text("恢复全域"), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** 人物行迹抽屉：底部控制条 + 站点列表。 */
@Composable
fun PersonSheet(
    state: AppState,
    key: String,
    expanded: Boolean = false,
    /**
     * 平板右栏的浮层（约 340dp）只列前几站，其余交给「人物」页整栏。
     * 0 = 照旧全列（手机抽屉 / 平板人物页）。
     */
    stopsPreview: Int = 0,
) {
    val loaded = remember(key) { state.journey.load(key) }
    val journey: app.yuji.atlas.model.Journey? = state.journey.current()
    // M8 之后人物卡变长（关系网 + 延伸书影音 + 相关史料），手机抽屉在不滚动时会被
    // ModalBottomSheet 的可用高度截断：横屏只剩关系图画布，竖屏顶到导航条，关系节点的
    // 名称/关系边说明根本点不到。与城市沿革同一个解法——整列可滚（见本文件上方说明）；
    // 平板整栏（expanded）仍交给内部的 weight 列表滚动，不能再套 verticalScroll，
    // 否则「无限高约束 + weight」会崩。
    val rootModifier = if (expanded) Modifier.fillMaxSize().padding(16.dp)
    else Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!loaded || journey == null) {
            // UX M6：无正式行迹不等于空页。事件里的出场人物（李斯、王翦等）大多走这里，
            // 他们仍有生平抬头与史料大事可看；只给一句「暂无行迹」会把联动做成死路。
            val profile = state.repo.findPerson(key)
            if (profile == null) {
                Text(state.text("「$key」暂无资料"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(profile.zh, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                if (profile.courtesyZh.isNotBlank()) {
                    Text(profile.courtesyZh, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // 无正式行迹的人物按生卒年收窗（F3），同样要给「恢复全域」出口
                TimelineFocusNote(state)
                if (profile.descZh.isNotBlank()) {
                    Text(state.text(profile.descZh), style = bookProseStyle(MaterialTheme.typography.bodyMedium))
                }
                // M8（WP-24）→ v2.1 多视角关系图谱与延伸书影音（离线/无 Key 全可用；显式+共现融合）
                app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                    state = state,
                    initialFocus = app.yuji.atlas.engine.GraphFocus.Person(profile.key),
                    onPersonOpen = { targetKey -> state.openPerson(targetKey) },
                    onEventOpen = { openGraphEvent(state, it) },
                )
                val media = remember(profile.key, profile.dynastyKey) {
                    app.yuji.atlas.data.NarrativeIndex.resourcesFor(dynastyKey = profile.dynastyKey, personKey = profile.key)
                }
                if (media.isNotEmpty()) {
                    app.yuji.atlas.ui.components.MediaResourcesCard(state = state, resources = media)
                }
                val related = state.repo.eventsForPerson(profile.key)
                if (profile.span.size >= 2) {
                    // 用 related.size 而不是 evCount：后者是上游总计数，含未打人物标签的事件，
                    // 会和下面实际列出的条数对不上（李斯 evCount=4，可列 3 条）。
                    Text(state.text("${state.spanLine(profile.span[0], profile.span[1])} · 相关史料 ${related.size} 条"),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (related.isEmpty()) "暂无正式行迹${if (profile.descZh.isBlank()) "，也没有关联的史料大事。" else "；以上为人物小传。"}"
                     else "暂无正式行迹；以下是史料中与他相关的大事（${related.size}）",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (related.isNotEmpty()) {
                    LazyColumn(if (expanded) Modifier.weight(1f) else Modifier.heightIn(max = 300.dp)) {
                        items(related, key = { "pe:${it.id}" }) { ev ->
                            ListItem(
                                headlineContent = { Text(state.eventHeadline(ev, short = true).substringBefore("：").substringBefore(": ")) },
                                supportingContent = { Text(state.eventBody(ev), maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                modifier = Modifier.clickable { state.openSheet(Sheet.Event(ev.id)) },
                            )
                        }
                    }
                }
            }
            // 平板有 PersonDetailPanel 统一给返回按钮，这里只处理手机抽屉
            if (state.eventReturnKey != null && !expanded) {
                // 手机是抽屉栈：事件抽屉还在下面，直接弹掉人物抽屉即可原样返回
                TextButton(onClick = { state.closeSheet() }) { Text(state.text("返回事件行迹")) }
            } else if (state.eventReturnKey == null) {
                TextButton(onClick = { state.clearDetail() }) { Text(state.text("返回列表，选「可播放行迹」分组的人物")) }
            }
            return@Column
        }
        Text(journey.titleZh, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(journey.spanZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TimelineFocusNote(state)

        // UX H3：自动播放定时推进（每 2.2 秒一站，年份同步给地图）
        LaunchedEffect(state.journey.isPlaying) {
            while (state.journey.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (state.journey.autoAdvance()) {
                    state.journey.currentStop()?.let { state.timeline.seek(it.year) }
                }
            }
        }
        // 交互 M4：抽屉关闭（切页签/划掉）时停止自动播放，避免后台继续推进年份
        DisposableEffect(Unit) {
            onDispose { state.journey.stopPlaying() }
        }
        fun syncYear() { state.journey.currentStop()?.let { state.timeline.seek(it.year) } }

        // 播放 / 上一站 / 当前站 / 下一站 控制条（触屏大按钮，≥48dp 热区）
        // 真机发现：三个按钮+中间信息挤在一行时，"1056 · 眉州" 被压成竖排单字。
        // 改为两行：信息独占宽裕的一行，按钮另起一行均分，文字不再逐字折行。
        state.journey.currentStop()?.let { stop ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${state.journey.index() + 1}/${state.journey.size()} · ${state.yearShort(stop.year)} · ${stop.ancientZh}",
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(stop.titleZh, style = MaterialTheme.typography.bodySmall)
            }
        }
        // 平板浮层只有 340dp：Button 默认左右各 24dp 内边距，三个按钮加起来会超宽，
        // 「下一站」被折断成「下一 / 站」（iPad 实测）。窄容器里收窄内边距，热区高度不变。
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 阈值与归属行同口径（300dp）：手机册页内约 323dp 保留默认内边距（既有基准不变），
            // 平板浮层 284dp 才收窄——「下一站」在那里才会被折成「下一 / 站」（iPad 实测）。
            val tight = maxWidth < 300.dp
            val pad = if (tight) PaddingValues(horizontal = 10.dp) else ButtonDefaults.ContentPadding
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { state.journey.togglePlaying() }, contentPadding = pad,
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (state.journey.isPlaying) "⏸ 暂停" else "▶ 播放")
                }
                SpeedChip()
                Button(onClick = { state.journey.prev(); syncYear() },
                    enabled = state.journey.hasPrev(), contentPadding = pad,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("上一站")) }
                Button(onClick = { state.journey.next(); syncYear() },
                    enabled = state.journey.hasNext(), contentPadding = pad,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("下一站")) }
            }
        }

        // UX H1：当前站的史料详情 + 诗词原文（上游数据原本被解析层丢弃）
        state.journey.currentStop()?.let { stop ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stop.descZh.isNotBlank()) {
                        Text(state.text(stop.descZh), style = bookProseStyle(MaterialTheme.typography.bodyMedium))
                    }
                    if (stop.quoteZh.isNotBlank()) {
                        Text(stop.quoteZh, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    if (stop.descZh.isBlank() && stop.quoteZh.isBlank()) {
                        Text(state.text("此站暂无图文记载"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // M8（WP-24）→ v2.1 + M7：有正式行迹的人物同样展示多视角关系图谱、延伸书影音与 AI 导游入口
        val personProfile = remember(key) { state.repo.findPerson(key) }
        val personZh = personProfile?.zh ?: journey.shortZh.ifBlank { journey.titleZh }
        app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
            state = state,
            initialFocus = app.yuji.atlas.engine.GraphFocus.Person(key),
            onPersonOpen = { targetKey -> state.openPerson(targetKey) },
            onEventOpen = { openGraphEvent(state, it) },
        )
        val journeyMedia = remember(key, journey.dynastyKey) {
            app.yuji.atlas.data.NarrativeIndex.resourcesFor(dynastyKey = journey.dynastyKey, personKey = key)
        }
        if (journeyMedia.isNotEmpty()) {
            app.yuji.atlas.ui.components.MediaResourcesCard(state = state, resources = journeyMedia)
        }
        OutlinedButton(
            onClick = {
                state.openAiGuide(
                    context = app.yuji.atlas.core.ai.GuideContext(
                        year = state.journey.currentStop()?.year ?: state.timeline.year(),
                        dynastyKey = journey.dynastyKey,
                        entityKind = app.yuji.atlas.core.ai.CitationKind.PERSON,
                        entityId = key,
                        entityLabel = personZh,
                    ),
                    initialQuestion = "讲讲「$personZh」的一生行迹、身边好友与时代背景",
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(state.text("用 AI 导游讲活「$personZh」")) }

        // 深链（分享这条行迹）：显示可复制的链接文本
        val stops = state.journey.allStops()
        val shareLink = app.yuji.atlas.engine.DeepLinkParser.build(
            stops.map { it.year },
            stops.map { it.ancientZh },
        )
        Text(state.text("分享此行迹（长按复制）："), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 交互 L4：长链接限 2 行省略，避免撑破抽屉布局
        Text(shareLink, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

        Text(state.text("全部站点（点击可跳转）"), style = MaterialTheme.typography.titleMedium)
        if (stopsPreview > 0) {
            // 浮层里不嵌可滚动列表：卡片边缘切在行中间会被读成「渲染坏了」，也没有滚动条提示。
            // 只列前几站，余下的给「人物」页整栏（同一份选中，切过去接着看）。
            Column {
                stops.take(stopsPreview).forEachIndexed { idx, stop -> JourneyStopRow(state, stop, idx) }
                if (stops.size > stopsPreview) {
                    TextButton(onClick = { state.screen = AtlasScreen.Persons },
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(state.text("在「人物」页看全部 ${stops.size} 站 ›"),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        } else {
            LazyColumn(if (expanded) Modifier.weight(1f) else Modifier.heightIn(max = 260.dp)) {
                items(stops) { stop ->
                    JourneyStopRow(state, stop, stops.indexOf(stop))
                }
            }
        }
    }
}

/** 行迹站点行：手机抽屉 / 平板浮层 / 人物页三处共用一份渲染。 */
@Composable
private fun JourneyStopRow(
    state: AppState,
    stop: app.yuji.atlas.model.JourneyStop,
    idx: Int,
) {
    ListItem(
        headlineContent = { Text("${idx + 1}. ${stop.ancientZh} · ${state.yearShort(stop.year)}") },
        supportingContent = { Text(stop.titleZh) },
        colors = ListItemDefaults.colors(
            containerColor = if (idx == state.journey.index())
                MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.clickable {
            state.journey.stopPlaying()
            state.journey.seek(idx)
            state.timeline.seek(stop.year)
        },
    )
}

/**
 * 多人并看 · 选人：可反复加减，人数不设上限。
 * 144 人里只有 6 条正式行迹，但 755 条事件带 persons 标签（90 人），
 * 所以候选来自事件标签而不是 journeyForPerson——否则杜甫/高适永远选不到。
 */
@Composable
fun MultiSelectSheet(state: AppState, expanded: Boolean = false) {
    val selected = state.multiPersons
    val candidates = remember {
        state.repo.personsWithEvents().mapNotNull { key ->
            state.repo.findPerson(key)?.let { p -> p to (state.repo.journeyForPerson(key) != null) }
        }.sortedWith(compareByDescending<Pair<app.yuji.atlas.model.PersonProfile, Boolean>> { it.second }
            .thenBy { it.first.zh })
    }
    val rootModifier = if (expanded) Modifier.fillMaxSize().padding(16.dp) else Modifier.fillMaxWidth().padding(16.dp)
    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.text("多人并看"), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary)
        Text(state.selectionLine(selected.size, selected.map { state.repo.findPerson(it)?.zh ?: it }.joinToString(if (state.locale == app.yuji.atlas.ui.text.AppLocale.En) ", " else "、")),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { if (state.startMultiJourney()) state.openMultiJourney() },
                enabled = selected.size >= 2, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(state.text("开始并看"))
            }
        }
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            items(candidates, key = { it.first.key }) { (p, hasJourney) ->
                val on = p.key in selected
                ListItem(
                    headlineContent = { Text(p.zh) },
                    supportingContent = { Text(if (hasJourney) "有可播放行迹" else "由史料事件合成站点") },
                    trailingContent = { Checkbox(checked = on, onCheckedChange = {
                        if (on) state.removeMultiPerson(p.key) else state.addMultiPerson(p.key)
                    }) },
                    colors = ListItemDefaults.colors(
                        containerColor = if (on) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface,
                    ),
                    modifier = Modifier.clickable {
                        if (on) state.removeMultiPerson(p.key) else state.addMultiPerson(p.key)
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

/** 多人并看抽屉：N 轨分色、交汇站点点亮、全 App 只有这一处并看定时器。 */
@Composable
fun MultiJourneySheet(
    state: AppState,
    expanded: Boolean = false,
    band: Boolean = false,
    /** 平板整栏没有抽屉可关，必须给一个显式出口；手机抽屉返回地图靠下滑/关闭，不传。 */
    onBackToMap: (() -> Unit)? = null,
) {
    val loaded = remember(state.multiPersons) { state.multiJourney.load(state.multiPersons) }
    val multi = state.multiJourney
    val tracks = multi.tracks()
    if (!loaded || tracks.size < 2) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(state.text("并看失败：至少需要 2 人，且每人都要有行迹或史料事件"),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { state.openMultiSelect() }) { Text(state.text("返回选人")) }
        }
        return
    }
    if (!band) {
        Column(
            if (expanded) Modifier.fillMaxSize().padding(16.dp) else Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { MultiJourneyBody(state, tracks, expanded, onBackToMap = onBackToMap) }
        return
    }
    // 竖屏图版：舆图按路线比例贴顶（底图自然盖满、不露纸底），余下高度全给读数与站点列表。
    // 换视口形状而不动取景参数——等比缩放下「全览」与「铺满」在 0.45:1 的整屏上无解。
    //
    // 折带版：一条 44°×13° 的路线铺满 411dp 只剩 124dp 高（8.9dp/°），站点糊成一根线；
    // 折成两折后每折翻倍到 1.5×/3.4×，代价是两折自然高合计 483dp。
    // 装不装得下由引擎护栏按**实测可用高度**判（≤68%），这里不再事后裁剪：
    // 之前用 58% 的 heightIn 硬裁，实测把 495dp 的带子切在站点圆点中间，看着像渲染 bug。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val avail = if (maxHeight.value.isFinite()) maxHeight.value else 0f
        Column(Modifier.fillMaxSize()) {
            JourneyBands(state, tracks, multi.steps(), multi.index(), viewportHeightDp = avail)
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { MultiJourneyBody(state, tracks, expanded = true, scrollable = true, onBackToMap = onBackToMap) }
        }
    }
}

/** 并看读数与控件（标题/同世/图例/播放/分享/站点列表），手机与平板共用。 */
@Composable
private fun MultiJourneyBody(
    state: AppState,
    tracks: List<app.yuji.atlas.engine.JourneyTrack>,
    expanded: Boolean,
    /** 折带版传 true：整页可滚，站点列表改成普通 Column。 */
    scrollable: Boolean = false,
    /** 仅平板整栏传入：标题行右侧给出「返回地图」，不再只能点左栏地标才能退出。 */
    onBackToMap: (() -> Unit)? = null,
) {
    val multi = state.multiJourney
    val palette = app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette
    // 折带把 483dp 给了地图，body 只剩约 370dp，装不下图例+播放+分享+22 行站点。
    // 真机截图实证：不滚的话分享链接/只看同途/站点列表直接被裁在导航栏外面。
    val rootModifier = if (scrollable) {
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    } else Modifier.fillMaxSize()
    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val epoch = multi.sharedEpoch()
        val title = tracks.joinToString(" × ") { it.nameZh }
        // 手机抽屉不传 onBackToMap，保持原来的单行标题，既有 golden 不因这次改动漂移。
        if (onBackToMap == null) {
            Text(title, style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = onBackToMap) { Text(state.text("返回地图")) }
            }
        }
        Text(
            if (epoch == null) "${tracks.size} 人不同世 · 同途 ${multi.sharedCount()} 站"
            else state.cohortLine(tracks.size, epoch.first, epoch.last, multi.sharedCount()),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 图例横排：折带吃掉 517dp 后 body 只剩约 300dp，竖排 4 行图例（80dp）把
        // 「▶ 并看 / 上一站 / 下一站」挤出了首屏——并看的主操作不该要滑一下才看得到。
        // 人数多时横向可滚，不换行（换行等于把省下的高度又还回去）。
        var showMultiGraph by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tracks.forEachIndexed { i, t -> MultiLegendDot(palette[i % palette.size], t.nameZh) }
            MultiLegendDot(app.yuji.atlas.ui.theme.AtlasColors.Gold, "同途交汇")
            FilterChip(
                selected = showMultiGraph,
                onClick = { showMultiGraph = !showMultiGraph },
                label = { Text(state.text("关系网"), style = MaterialTheme.typography.labelSmall) },
            )
        }
        if (showMultiGraph) {
            app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                state = state,
                initialFocus = app.yuji.atlas.engine.GraphFocus.Persons(state.multiPersons),
                onPersonOpen = { state.openPerson(it) },
                onEventOpen = { openGraphEvent(state, it) },
            )
        }

        // 与单人播放器完全独立的一处定时器；openSheet 会停播，两个抽屉不会同时推进年份。
        LaunchedEffect(multi.isPlaying) {
            while (multi.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (multi.autoAdvance()) multi.current()?.year?.let { state.timeline.seek(it) }
            }
        }
        DisposableEffect(Unit) { onDispose { multi.stopPlaying() } }

        multi.current()?.let { step ->
            val name = tracks.getOrNull(step.track)?.nameZh ?: ""
            Text("${multi.index() + 1}/${multi.size()} · $name · ${state.yearShort(step.year)} · ${step.stop.ancientZh}",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            if (step.shared) {
                val who = step.meeting.mapNotNull { k -> state.repo.findPerson(k)?.zh }.joinToString("、")
                Text(state.text("◈ 同途交汇 · $who 也在此站"),
                    style = MaterialTheme.typography.labelMedium,
                    color = app.yuji.atlas.ui.theme.AtlasColors.Gold)
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(step.stop.titleZh, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { multi.togglePlaying() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (multi.isPlaying) "⏸ 暂停" else "▶ 并看")
            }
            SpeedChip()
            Button(onClick = { multi.prev(); multi.current()?.year?.let { state.timeline.seek(it) } },
                enabled = multi.hasPrev(), modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("上一站")) }
            Button(onClick = { multi.next(); multi.current()?.year?.let { state.timeline.seek(it) } },
                enabled = multi.hasNext(), modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("下一站")) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = multi.sharedOnly, onClick = {
                multi.toggleSharedOnly()
                multi.current()?.year?.let { state.timeline.seek(it) }
            }, label = { Text(state.text("只看同途 ${multi.sharedCount()}")) })
            TextButton(onClick = { state.openMultiSelect() }) { Text(state.text("＋ 加人 / 减人")) }
        }

        val link = app.yuji.atlas.engine.DeepLinkParser.buildMulti(state.multiPersons)
        Text(state.text("分享并看（长按复制）："), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

        Text(state.text("全部站点（点击跳转）"), style = MaterialTheme.typography.titleMedium)
        if (scrollable) {
            // 22 步量级 = 一千多 dp，普通 Column 足够；LazyColumn 在这里既不能用 weight(1f)
            // （外层是 verticalScroll 的无限高度约束，会崩）也没有虚拟化的收益。
            Column {
                multi.visibleSteps().forEachIndexed { idx, step ->
                    MultiJourneyRow(state, multi, tracks, step, idx)
                }
            }
        } else {
            LazyColumn(if (expanded) Modifier.weight(1f) else Modifier.heightIn(max = 240.dp)) {
                items(multi.visibleSteps(), key = { it.key }) { step ->
                    MultiJourneyRow(state, multi, tracks, step, multi.visibleSteps().indexOf(step))
                }
            }
        }
    }
}

/** 站点行：折带版（普通 Column）与平板版（LazyColumn）共用同一份渲染。 */
@Composable
private fun MultiJourneyRow(
    state: AppState,
    multi: app.yuji.atlas.engine.MultiJourneyPlayer,
    tracks: List<app.yuji.atlas.engine.JourneyTrack>,
    step: app.yuji.atlas.engine.JourneyStep,
    idx: Int,
) {
    ListItem(
        headlineContent = { Text("${idx + 1}. ${step.stop.ancientZh} · ${state.yearShort(step.year)}") },
        supportingContent = {
            val who = step.meeting.mapNotNull { k -> state.repo.findPerson(k)?.zh }.joinToString("、")
            Text((tracks.getOrNull(step.track)?.nameZh ?: "") + if (who.isNotBlank()) " · 同途 $who" else "")
        },
        colors = ListItemDefaults.colors(
            containerColor = if (idx == multi.index()) MaterialTheme.colorScheme.primaryContainer
            else if (step.shared) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.clickable {
            multi.stopPlaying()
            multi.seek(idx)
            state.timeline.seek(step.year)
        },
    )
}

@Composable
private fun MultiLegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 事件行迹（点事溯局）：双阵营逐站推进。
 *
 * 与人物行迹分开，不塞进 PersonSheet：事件没有生卒/今名，主体是
 * 当前站的行军目的、双方阵营与史料原句；站点之间靠地图按 fromCoord/via 逐段画。
 */
@Composable
fun EventJourneySheet(state: AppState, key: String, expanded: Boolean = false) {
    // 只有「换了一条故事」才 load；从出场人物抽屉返回时同一 key 不能重置到第 1 站
    val loaded = remember(key) {
        if (state.eventJourney.story()?.key == key) true else state.eventJourney.load(key)
    }
    val story = state.eventJourney.story()
    // 半高抽屉装不下「标题 + 当前站 + 史料原句 + 控制条」：根列必须可滚，
    // 否则「上一站/下一站」被裁在屏幕外，用户只能把抽屉往上拖才找得到。
    val rootModifier = if (expanded) Modifier.fillMaxSize().padding(16.dp)
    else Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())
    if (!loaded || story == null) {
        Column(rootModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.text("「$key」暂无事件行迹"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 从事件总览进入时出栈回总览；深链直达时退回地图——不再一次清空整摞抽屉
            TextButton(onClick = { state.goBack() }) { Text(state.text("返回事件列表")) }
        }
        return
    }

    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(state.text(story.zh), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(story.courtesyZh, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 批次 E1：视窗被这条事件收窄了，得说清楚「为什么滑块只剩这一段」，并给一条退路。
        TimelineFocusNote(state)
        // 阵营图例：颜色只从主题色板取，上游 hex 只作地图端的补充
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            story.camps.forEachIndexed { i, camp ->
                val color = app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette[
                    i % app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette.size]
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.foundation.Canvas(Modifier.size(10.dp)) { drawCircle(color) }
                    Text(camp.zh, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 全 App 只有这一处事件播放定时器；与人物/并看播放器互斥（openSheet 会停播）。
        LaunchedEffect(state.eventJourney.isPlaying) {
            while (state.eventJourney.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (state.eventJourney.autoAdvance()) {
                    state.eventJourney.currentStop()?.let { state.timeline.seek(it.year) }
                }
            }
        }
        DisposableEffect(Unit) { onDispose { state.eventJourney.stopPlaying() } }

        state.eventJourney.currentStop()?.let { stop ->
            val campIndex = story.camps.indexOfFirst { it.key == stop.camp }.coerceAtLeast(0)
            val campColor = app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette[
                campIndex % app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette.size]
            if (stop.actZh.isNotBlank()) {
                Text(stop.actZh, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("${state.eventJourney.index() + 1}/${state.eventJourney.size()} · " +
                "${stop.subEraZh} · ${stop.ancientZh}（${stop.modernZh}）",
                style = MaterialTheme.typography.titleMedium, color = campColor)
            Text(stop.titleZh, style = MaterialTheme.typography.headlineSmall)
            if (stop.isMapChange) {
                Text(state.text("◈ 疆域易手"), style = MaterialTheme.typography.labelMedium,
                    color = app.yuji.atlas.ui.theme.AtlasColors.Gold)
            }
            // 主操作必须在首屏：半高抽屉里先看到「推进/上一站/下一站」，
            // 长史料原句放在下面滚，不然用户以为事件只能看不能走。
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { state.eventJourney.togglePlaying() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (state.eventJourney.isPlaying) "⏸ 暂停" else "▶ 推进")
                }
                SpeedChip()
                Button(onClick = {
                    state.eventJourney.prev(); state.eventJourney.currentStop()?.let { state.timeline.seek(it.year) }
                }, enabled = state.eventJourney.hasPrev(), modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("上一站")) }
                Button(onClick = {
                    state.eventJourney.next(); state.eventJourney.currentStop()?.let { state.timeline.seek(it.year) }
                }, enabled = state.eventJourney.hasNext(), modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("下一站")) }
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stop.descZh.isNotBlank()) Text(stop.descZh, style = bookProseStyle(MaterialTheme.typography.bodyMedium))
                    if (stop.quoteZh.isNotBlank()) {
                        Text(stop.quoteZh, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    if (stop.actors.isNotEmpty()) {
                        Text(state.text("出场人物（点击看行迹）"), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            stop.actors.forEach { actor ->
                                val person = if (actor.key.isBlank()) null else state.repo.findPerson(actor.key)
                                if (person != null && !person.isStory) {
                                    TextButton(
                                        onClick = { state.openEventActor(person.key, switchScreen = expanded) },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text(actor.zh) }
                                } else {
                                    Text(actor.zh, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        val link = app.yuji.atlas.engine.DeepLinkParser.buildEvent(story.key)
        Text(state.text("分享此事件行迹（长按复制）："), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

        Text(state.text("全部站点（点击跳转）"), style = MaterialTheme.typography.titleMedium)
        if (expanded) {
            LazyColumn(Modifier.weight(1f)) {
                items(story.stops) { stop -> StoryStopRow(state, story, stop, story.stops.indexOf(stop)) }
            }
        } else {
            // 外层已是 verticalScroll；同向嵌套 LazyColumn 会在无限高度约束下崩，
            // 10 站用普通 Column 足够。
            Column {
                story.stops.forEachIndexed { idx, stop -> StoryStopRow(state, story, stop, idx) }
            }
        }
    }
}

@Composable
private fun StoryStopRow(
    state: AppState,
    story: app.yuji.atlas.model.PersonProfile,
    stop: app.yuji.atlas.model.StoryStop,
    idx: Int,
) {
    val campIndex = story.camps.indexOfFirst { it.key == stop.camp }.coerceAtLeast(0)
    val color = app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette[
        campIndex % app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette.size]
    ListItem(
        headlineContent = { Text("${idx + 1}. ${stop.ancientZh} · ${state.yearShort(stop.year)}") },
        supportingContent = { Text(stop.titleZh) },
        leadingContent = {
            androidx.compose.foundation.Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (idx == state.eventJourney.index())
                MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.clickable {
            state.eventJourney.stopPlaying()
            state.eventJourney.seek(idx)
            state.timeline.seek(stop.year)
        },
    )
}

private fun openGraphEvent(state: AppState, evId: String) {
    state.repo.findEventById(evId)?.let { ev ->
        state.timeline.seek(ev.year)
        state.openSheet(Sheet.Event(ev.id))
    }
}

/** 事件详情抽屉。 */
@Composable
fun EventSheet(state: AppState, id: String) {
    val ev = state.repo.findEventById(id)
        ?: state.repo.bundleForMeta().lore.events.firstOrNull { it.id == id }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (ev == null) Text(state.text("事件不存在"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            // 批次 H12：原来直接印 "${ev.year}"，公元前的事件会显示成「-225」。
            Text("${yearLabel(ev.year)}${EventWhen.monthZh(ev.month)?.let { " · $it" } ?: ""} · ${state.eventSite(ev)}",
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text(state.eventBody(ev), style = MaterialTheme.typography.bodyMedium)
            val sources = state.repo.sourcesFor(ev.id)
            if (sources.isNotEmpty()) {
                Text(state.text("出处"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                sources.forEach { src ->
                    Text(
                        buildString {
                            append("《${src.book}》")
                            if (src.loc.isNotBlank()) append(src.loc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    src.url?.takeIf { it.isNotBlank() }?.let { u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(u, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            CopyLinkText(link = { u }, resetKey = u)
                        }
                    }
                }
            }
            // 数据里有 7 条 prc 事件（1956—2018）超出疆域全域（止于 1948）。
            // 位置照样显示，但「跳到这一年」必须禁用并说明，不能让 seek 静默钳到 1948。
            val maxYear = state.repo.yearRange().last
            if (ev.year > maxYear) {
                Text(state.text("疆域图止于 $maxYear 年，此条无对应版图。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // review P1-12：返回上级（当年大事列表）
                OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回")) }
                // review P1-6：跳年份必须同时关抽屉，否则用户看不到地图变化
                Button(onClick = { state.jumpToYear(ev.year) }, enabled = ev.year <= maxYear) {
                    Text(state.text("跳到这一年"))
                }
                OutlinedButton(onClick = {
                    state.openAiGuide(
                        context = app.yuji.atlas.core.ai.GuideContext(
                            year = ev.year,
                            dynastyKey = ev.dynastyKey,
                            entityKind = app.yuji.atlas.core.ai.CitationKind.EVENT,
                            entityId = ev.id,
                            entityLabel = state.eventBody(ev).take(24),
                        ),
                        initialQuestion = "讲讲公元 ${ev.year} 年「${state.eventBody(ev)}」的来龙去脉与关键人物",
                    )
                }) { Text(state.text("讲活这段")) }
            }
            app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                state = state,
                initialFocus = app.yuji.atlas.engine.GraphFocus.Event(ev.id),
                onPersonOpen = { state.openPerson(it) },
                onEventOpen = { openGraphEvent(state, it) },
            )
        }
    }
}

/**
 * 政权档案抽屉（批次 H12）。
 *
 * 112 份政权档案（古蜀国 −403 起，到 1948）的数据早就随 lore 进包了，
 * `summaryZh` 合计 11068 字，但 UI 此前零引用——模型只接了 5 个字段，
 * 11068 字在反序列化时就被 `ignoreUnknownKeys` 丢干净了。
 */
@Composable
fun PolitySheet(state: AppState, key: String) {
    val p = state.repo.bundleForMeta().lore.polities.firstOrNull { it.key == key }
    Column(Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p == null) {
            Text(state.text("政权档案不存在"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.zh.ifBlank { p.key }, style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            CopyLinkText(link = { DeepLinkParser.buildPolity(p.key) }, resetKey = p.key)
        }
        val span = if (p.from != 0 || p.to != 0) yearSpanLabel(p.from, p.to) else ""
        Text(listOfNotNull(span.ifBlank { null }, p.seatZh.ifBlank { null }?.let { "都城 $it" })
                .joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (p.rulersZh.isNotBlank()) {
            Text(state.text("国君：${p.rulersZh}"), style = MaterialTheme.typography.bodySmall)
        }
        if (p.keywords.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.keywords.take(8).forEach { k ->
                    AssistChip(onClick = {}, label = { Text(k, style = MaterialTheme.typography.labelSmall) })
                }
            }
        }
        // summaryZh 全文不截断：这一页存在的意义就是读它。
        if (p.summaryZh.isNotBlank()) {
            Text(p.summaryZh, style = bookProseStyle(MaterialTheme.typography.bodyMedium))
        }
        // M8（WP-24）：朝代兴衰四阶段与延伸书影音（离线可用）
        val arc = remember(p.key, p.zh) { app.yuji.atlas.data.NarrativeIndex.arcForPolity(p.key, p.zh) }
        if (arc.isNotEmpty()) {
            app.yuji.atlas.ui.components.RiseFallArcCard(state = state, stages = arc)
        }
        val media = remember(p.key) { app.yuji.atlas.data.NarrativeIndex.resourcesFor(dynastyKey = p.key) }
        if (media.isNotEmpty()) {
            app.yuji.atlas.ui.components.MediaResourcesCard(state = state, resources = media)
        }
        val focus = state.polityFocusYear(key)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回")) }
            if (focus != null) {
                val maxYear = state.repo.yearRange().last
                val minYear = state.repo.yearRange().first
                Button(onClick = { state.jumpToYear(focus) },
                    enabled = focus in minYear..maxYear) {
                    // 用短年份：长形「公元前 354 年」会把按钮撑到换行（真机基准里就是两行）
                    Text(state.text("定位（${yearShortLabel(focus)}）"), maxLines = 1)
                }
            }
            OutlinedButton(onClick = {
                state.openAiGuide(
                    context = app.yuji.atlas.core.ai.GuideContext(
                        year = focus,
                        dynastyKey = p.key,
                        entityKind = app.yuji.atlas.core.ai.CitationKind.POLITY,
                        entityId = p.key,
                        entityLabel = p.zh.ifBlank { p.key },
                    ),
                    initialQuestion = "讲讲「${p.zh.ifBlank { p.key }}」是如何走向鼎盛又如何衰落的",
                )
            }) { Text(state.text("讲兴衰")) }
        }
    }
}

/** 关隘列表抽屉（点项进详情）。 */
@Composable
fun PassesSheet(state: AppState) {
    val passes = state.repo.passes()
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        items(passes, key = { it.key }) { p ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { state.openSheet(Sheet.PassDetail(p.key)) },
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("${p.ancientZh}（${p.modernZh}）", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(p.chokepointZh, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 关隘详情抽屉。 */
@Composable
fun PassDetailSheet(state: AppState, key: String) {
    val p = state.repo.passes().firstOrNull { it.key == key }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p == null) {
            Text(state.text("未找到关隘「$key」"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        // 批次 H9：关隘卡也能转给别人（`?pass=hangu`）。走的仍是「标题 + 下一行右对齐」这套，
        // 与城市卡同一处（city intro）同一个组件——两处都往标题行里塞，平板右栏就把关名挤断。
        //
        // 链接里只有 key、没有 year：这张卡不看年份（古名/今名/扼要/区间都是静态的），
        // 落点年份由关隘自己的 focusYear 决定——带上 year 会暗示「换个年份这卡会变」，
        // 那是城市卡（沿革随年变）才成立的约定，不能照抄过来。
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.ancientZh, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            CopyLinkText(
                link = { DeepLinkParser.buildPass(p.key) },
                resetKey = p.key,
                modifier = Modifier.align(Alignment.End),
            )
        }
        Text(state.text("今 ${p.modernZh} · ${p.rangeZh}"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(p.chokepointZh, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // review P1-12：返回上级列表（抽屉栈出栈），而非整个消失
            OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回关隘列表")) }
            Button(onClick = {
                state.timeline.seek(p.focusYear)
                // 批次 H1：抽屉栈与选中已是一件事，clearDetail() 一次收干净
                // （此前要写 clearSheets() + select(None) 两条，漏一条右栏就留在原地）
                state.clearDetail()
            }) { Text(state.text("在舆图上定位（${p.focusYear} 年）")) }
        }
    }
}

/**
 * UX H8：地图地标的无障碍替代列表。
 * Canvas 里的圆点/方块读屏不可感知——这里按类别列出当前年份全部地标，点击即定位/打开详情。
 */
@Composable
fun MarkerListSheet(state: AppState) {
    val markers = remember(state.timeline.year()) {
        app.yuji.atlas.map.buildMarkers(state.repo, state.timeline.year())
    }
    val groups = mapOf(
        tr("城池") to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.CITY },
        "关隘" to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.PASS },
        "事件" to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.EVENT },
    )
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        groups.forEach { (groupName, list) ->
            if (list.isNotEmpty()) {
                item { Text("$groupName（${list.size}）", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp)) }
                items(list, key = { it.id }) { marker ->
                    ListItem(
                        headlineContent = { Text(marker.label) },
                        supportingContent = { if (marker.detail.isNotBlank()) Text(marker.detail) },
                        modifier = Modifier.clickable {
                            // 交互 S2：手机端 selection 不驱动 UI，必须走抽屉；否则点了没反应
                            state.openSheet(marker.toSheet())
                            state.select(marker.id.toSelection())
                        },
                    )
                }
            }
        }
        if (markers.isEmpty()) {
            item { Text(state.text("当前年份暂无地标，可拖动时间轴换一年"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/**
 * 批次4：原「专题」页的城市沿革列表并入年谱，改从年谱主视图入口打开。
 * 点城市 → 打开 CitySheet（与地图点选入口互补）。
 */
@Composable
fun CitiesSheet(state: AppState) {
    val cities = state.repo.cities()
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        item {
            Text(state.text("城市沿革（${cities.size}）"), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
        }
        items(cities, key = { it.modern }) { city ->
            ListItem(
                headlineContent = {
                    Text(tr("${city.tagZh.ifBlank { "古城" }} · ${city.modern}"))
                },
                supportingContent = {
                    if (city.descZh.isNotBlank()) Text(
                        city.descZh, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.clickable { state.openDetail(Sheet.City(city.modern)) },
            )
        }
    }
}

/**
 * 「跳到某一年」的输入框。
 *
 * 放在抽屉里而不是首屏：首屏已经有一条滑轨、一条书脊、一张年份卡，再加一个输入框就是噪音；
 * 而抽屉是用户「我就要去某一年」时才会打开的地方，正是它该出现的位置。
 */
@Composable
private fun JumpToYearDialog(range: IntRange, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val year = YearInput.parse(raw)
        if (year == null) {
            error = "没认出年份。${YearInput.HINT}"
            return
        }
        if (!YearInput.isValid(year, range)) {
            error = "舆图收的是 ${yearLabel(range.first)} — ${yearLabel(range.last)}"
            return
        }
        onJump(year)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("跳到某一年"), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it; error = null },
                    singleLine = true,
                    isError = error != null,
                    label = { Text(tr("年份")) },
                    placeholder = { Text("755") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(error ?: YearInput.HINT,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }) { Text(tr("跳过去")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    )
}

/**
 * 批次 H20：倍速小胶囊（1× / 2× / 4× / 0.5×）。
 *
 * 三个播放器共用 [PlaySpeed] 的一份状态：调过一次，行迹、并看、事件都跟着变。
 * 用 TextButton 而不是开关：这四档是循环的，点一下就换一档，不需要弹菜单。
 */
@Composable
private fun SpeedChip() {
    TextButton(
        onClick = { PlaySpeed.cycle() },
        modifier = Modifier.heightIn(min = 32.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
    ) {
        Text(PlaySpeed.label(), style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * 同期世界史抽屉（原型「同期世界 · 对照 ›」）。
 *
 * 胶囊常驻在编年尺上方，点开就是这一页：当前年份 ±50 年的世界史锚点，
 * 每条给时间、区域、事件与「中西反差」，末尾直接把 AI 导游拉进同一段上下文。
 */
@Composable
fun WorldSheet(state: AppState) {
    val year = state.timeline.year()
    val events = remember(year) { NarrativeIndex.worldSyncForYear(year, maxCount = 8) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                state.text("同期世界 · 对照"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "公元 ${state.yearText(year)} 前后 ±50 年",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (events.isEmpty()) {
            Text(
                state.text("这一时段暂无世界史锚点。拖动年份，或让 AI 导游做跨区域对照。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            events.forEach { ev ->
                val span = ev.endYear?.let { state.spanLine(ev.fromYear, it) } ?: state.yearText(ev.fromYear)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    ev.region.labelZh,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                span,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            state.dataText(ev.titleZh, ev.titleEn.ifBlank { null }),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (ev.summaryZh.isNotBlank()) {
                            Text(
                                state.dataText(ev.summaryZh, ev.summaryEn.ifBlank { null }),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (ev.contrastZh.isNotBlank()) {
                            Text(
                                "中西反差 · ${state.dataText(ev.contrastZh, ev.contrastEn.ifBlank { null })}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                state.openAiGuide(
                    GuideContext(
                        year = year,
                        entityLabel = events.firstOrNull()?.titleZh ?: state.yearText(year),
                        locale = state.locale.tag,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(state.text("用 AI 深度对比同期世界"))
        }
    }
}
