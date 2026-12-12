package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.theme.bookProseStyle
import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.map.EraOwnership
import app.yuji.atlas.map.PolityHistory
import app.yuji.atlas.map.latestEraAt
import app.yuji.atlas.map.ownershipTransitions
import app.yuji.atlas.map.rowForAnswer
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.EventWhen
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearSpanShort

/** 城池详情抽屉：沿革说明 + 历代归属 + 相关大事。 */
@Composable
fun CitySheet(state: AppState, modern: String, expanded: Boolean = false) {
    // UX H2：先查 cities，找不到再用 gazetteer 古地名兜底（如「黄州」只存在于 gazetteer）
    val city = state.repo.cities().firstOrNull { it.modern == modern }
    val place = if (city == null) state.repo.findPlace(modern) else null
    // 批次 G2：此地大事按年升序。上游按「政权/事件重要性」排，读起来年份忽前忽后；
    // 沿革页的读者是在拼一条时间线，顺序错了就得自己在脑子里重排。
    val events = remember(modern, state.packRevision) { state.repo.eventsForCity(modern).sortedBy { it.year } }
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
            CityIntro(city, place, modern, cur, state::text, state::dataText,
                narrative = { body ->
                    app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                        state = state,
                        text = body,
                        style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                        focusKey = city?.modern,
                    )
                })
            if (lon != null && lat != null) CityEraSection(state, eras, nowAnswer, cur)
            IdiomChips(state, "此地典故", state.repo.idiomsForPlace(modern))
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
            item { CityIntro(city, place, modern, cur, state::text, state::dataText,
                narrative = { body ->
                    app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                        state = state,
                        text = body,
                        style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                        focusKey = city?.modern,
                    )
                }) }
            if (lon != null && lat != null) item { CityEraSection(state, eras, nowAnswer, cur) }
            item { IdiomChips(state, "此地典故", state.repo.idiomsForPlace(modern)) }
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
    narrative: @Composable (String) -> Unit = { Text(it, style = bookProseStyle(MaterialTheme.typography.bodyMedium)) },
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                city?.let { dataText(it.tagZh, it.tagEn) } ?: place?.name ?: "古城",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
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
            city != null -> narrative(dataText(city.descZh, city.descEn))
            place != null -> {
                // 古地名：显示今名与坐标，给出路（在人物页看相关行迹）
                Text(tr("古地名 · 今{0}（{1}, {2}）", place.modern, place.coord.getOrNull(0) ?: "?", place.coord.getOrNull(1) ?: "?"),
                    style = MaterialTheme.typography.bodyMedium)
                Text(tr("别名：{0}", place.aliases.joinToString("、")), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("在「人物」页搜苏轼，看他 1080 年贬谪黄州的行迹。"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            else -> Text(tr("暂无「{0}」的沿革资料", modern), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 历代归属：每朝一片代表疆域，压成「换主人的那几期」。
 */
@Composable
private fun CityEraSection(
    state: AppState,
    eras: List<EraOwnership>?,
    answer: YearAnswer?,
    cur: Int,
) {
    BoxWithConstraints {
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
                    Text(state.text("已在载的这 {0} 片里，此地都不在疆域图内", eras.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    if (rows.size == 1) {
                        Text(state.text("有载的历代皆属「{0}」· 无变迁", rows.first().polityZh),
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
