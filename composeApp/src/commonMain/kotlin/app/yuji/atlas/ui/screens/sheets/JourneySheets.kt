package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.theme.bookProseStyle
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.PlaySpeed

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
    val rootModifier = if (expanded) Modifier.fillMaxSize().padding(16.dp)
    else Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!loaded || journey == null) {
            val profile = state.repo.findPerson(key)
            if (profile == null) {
                Text(state.text("「{0}」暂无资料", key), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(profile.zh, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                state.repo.packForPerson(profile.key)?.let { pack ->
                    PackProvenanceTag(state, pack)
                }
                if (profile.courtesyZh.isNotBlank()) {
                    Text(profile.courtesyZh, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TimelineFocusNote(state)
                if (profile.descZh.isNotBlank()) {
                    app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                        state = state,
                        text = state.text(profile.descZh),
                        style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                        focusKey = profile.key,
                    )
                }
                IdiomChips(state, "与他相关的成语", state.repo.idiomsForPerson(profile.key))
                app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                    state = state,
                    initialFocus = app.yuji.atlas.engine.GraphFocus.Person(profile.key),
                    onPersonOpen = { targetKey -> state.openPerson(targetKey) },
                    onEventOpen = { openGraphEvent(state, it) },
                )
                val media = remember(profile.key, profile.dynastyKey, state.packRevision) {
                    state.repo.narrative.resourcesFor(dynastyKey = profile.dynastyKey, personKey = profile.key)
                }
                if (media.isNotEmpty()) {
                    app.yuji.atlas.ui.components.MediaResourcesCard(state = state, resources = media)
                }
                val related = state.repo.eventsForPerson(profile.key)
                if (profile.span.size >= 2) {
                    Text(state.text("{0} · 相关史料 {1} 条", state.spanLine(profile.span[0], profile.span[1]), related.size),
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
            if (state.eventReturnKey != null && !expanded) {
                TextButton(onClick = { state.closeSheet() }) { Text(state.text("返回事件行迹")) }
            } else if (state.eventReturnKey == null) {
                TextButton(onClick = { state.clearDetail() }) { Text(state.text("返回列表，选「可播放行迹」分组的人物")) }
            }
            return@Column
        }
        Text(state.journeyTitle(journey), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        state.repo.packForPerson(key)?.let { pack ->
            PackProvenanceTag(state, pack)
        }
        IdiomChips(state, "与他相关的成语", state.repo.idiomsForPerson(key))
        Text(state.journeySpan(journey), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TimelineFocusNote(state)

        LaunchedEffect(state.journey.isPlaying) {
            while (state.journey.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (state.journey.autoAdvance()) {
                    state.journey.currentStop()?.let {
                        state.timeline.seek(it.year)
                        state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                    }
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose { state.journey.stopPlaying() }
        }
        fun syncYear() {
            state.journey.currentStop()?.let {
                state.timeline.seek(it.year)
                state.focusMapOnCoord(it.coord, minZoom = 2.0f)
            }
        }

        state.journey.currentStop()?.let { stop ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${state.journey.index() + 1}/${state.journey.size()} · ${state.yearShort(stop.year)} · ${state.stopAncient(stop)}",
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(state.stopTitle(stop), style = MaterialTheme.typography.bodySmall)
            }
        }
        val pad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = {
                val wasAtEnd = !state.journey.isPlaying && !state.journey.hasNext()
                state.journey.togglePlaying()
                if (wasAtEnd) syncYear()
            }, contentPadding = pad,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(state.text(if (state.journey.isPlaying) "⏸ 暂停" else "▶ 播放"), maxLines = 1, softWrap = false)
            }
            SpeedChip()
            Button(onClick = { state.journey.prev(); syncYear() },
                enabled = state.journey.hasPrev(), contentPadding = pad,
                modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("上一站"), maxLines = 1, softWrap = false) }
            Button(onClick = { state.journey.next(); syncYear() },
                enabled = state.journey.hasNext(), contentPadding = pad,
                modifier = Modifier.heightIn(min = 48.dp)) { Text(state.text("下一站"), maxLines = 1, softWrap = false) }
        }

        state.journey.currentStop()?.let { stop ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val stopDesc = state.stopDesc(stop)
                    val stopQuote = state.stopQuote(stop)
                    if (stopDesc.isNotBlank()) {
                        app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                            state = state,
                            text = stopDesc,
                            style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                            focusKey = key,
                            dynastyKey = journey.dynastyKey,
                        )
                    }
                    if (stopQuote.isNotBlank()) {
                        app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                            state = state,
                            text = stopQuote,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.primary,
                            ),
                            focusKey = key,
                            dynastyKey = journey.dynastyKey,
                        )
                    }
                    if (stopDesc.isBlank() && stopQuote.isBlank()) {
                        Text(state.text("此站暂无图文记载"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        val personProfile = remember(key, state.packRevision) { state.repo.findPerson(key) }
        val personZh = personProfile?.zh ?: journey.shortZh.ifBlank { journey.titleZh }
        app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
            state = state,
            initialFocus = app.yuji.atlas.engine.GraphFocus.Person(key),
            onPersonOpen = { targetKey -> state.openPerson(targetKey) },
            onEventOpen = { openGraphEvent(state, it) },
        )
        val journeyMedia = remember(key, journey.dynastyKey, state.packRevision) {
            state.repo.narrative.resourcesFor(dynastyKey = journey.dynastyKey, personKey = key)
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
        ) { Text(state.text("用 AI 导游讲活「{0}」", personZh)) }

        val stops = state.journey.allStops()
        val shareLink = app.yuji.atlas.engine.DeepLinkParser.build(
            stops.map { it.year },
            stops.map { it.ancientZh },
        )
        OutlinedButton(
            onClick = { state.openPoster() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(state.text("导出行迹舆图海报")) }
        Text(state.text("分享此行迹（长按复制）："), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(shareLink, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

        Text(state.text("全部站点（点击可跳转）"), style = MaterialTheme.typography.titleMedium)
        if (stopsPreview > 0) {
            Column {
                stops.take(stopsPreview).forEachIndexed { idx, stop -> JourneyStopRow(state, stop, idx) }
                if (stops.size > stopsPreview) {
                    TextButton(onClick = { state.screen = AtlasScreen.Persons },
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(state.text("在「人物」页看全部 {0} 站 ›", stops.size),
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
        headlineContent = { Text("${idx + 1}. ${state.stopAncient(stop)} · ${state.yearShort(stop.year)}") },
        supportingContent = { Text(state.stopTitle(stop)) },
        colors = ListItemDefaults.colors(
            containerColor = if (idx == state.journey.index())
                MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.clickable {
            state.journey.stopPlaying()
            state.journey.seek(idx)
            state.timeline.seek(stop.year)
            state.focusMapOnCoord(stop.coord, minZoom = 2.0f)
        },
    )
}

/**
 * 多人并看 · 选人：可反复加减，人数不设上限。
 */
@Composable
fun MultiSelectSheet(state: AppState, expanded: Boolean = false) {
    val selected = state.multiPersons
    val candidates = remember(state.packRevision) {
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
    scrollable: Boolean = false,
    onBackToMap: (() -> Unit)? = null,
) {
    val multi = state.multiJourney
    val palette = app.yuji.atlas.ui.theme.AtlasColors.MultiTrackPalette
    val rootModifier = if (scrollable) {
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    } else Modifier.fillMaxSize()
    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val epoch = multi.sharedEpoch()
        val title = tracks.joinToString(" × ") { it.nameZh }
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

        LaunchedEffect(multi.isPlaying) {
            while (multi.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (multi.autoAdvance()) multi.current()?.year?.let { state.timeline.seek(it) }
            }
        }
        DisposableEffect(Unit) { onDispose { multi.stopPlaying() } }

        multi.current()?.let { step ->
            val name = tracks.getOrNull(step.track)?.nameZh ?: ""
            Text("${multi.index() + 1}/${multi.size()} · $name · ${state.yearShort(step.year)} · ${state.stopAncient(step.stop)}",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            if (step.shared) {
                val who = step.meeting.mapNotNull { k -> state.repo.findPerson(k)?.zh }.joinToString("、")
                Text(state.text("◈ 同途交汇 · {0} 也在此站", who),
                    style = MaterialTheme.typography.labelMedium,
                    color = app.yuji.atlas.ui.theme.AtlasColors.Gold)
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(state.stopTitle(step.stop), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp))
            }
        }

        val multiPad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = {
                val wasAtEnd = !multi.isPlaying && !multi.hasNext()
                multi.togglePlaying()
                if (wasAtEnd) multi.current()?.year?.let { state.timeline.seek(it) }
            }, contentPadding = multiPad, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(state.text(if (multi.isPlaying) "⏸ 暂停" else "▶ 并看"), maxLines = 1, softWrap = false)
            }
            SpeedChip()
            Button(onClick = { multi.prev(); multi.current()?.year?.let { state.timeline.seek(it) } },
                enabled = multi.hasPrev(), contentPadding = multiPad, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(state.text("上一站"), maxLines = 1, softWrap = false)
            }
            Button(onClick = { multi.next(); multi.current()?.year?.let { state.timeline.seek(it) } },
                enabled = multi.hasNext(), contentPadding = multiPad, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(state.text("下一站"), maxLines = 1, softWrap = false)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = multi.sharedOnly, onClick = {
                multi.toggleSharedOnly()
                multi.current()?.year?.let { state.timeline.seek(it) }
            }, label = { Text(state.text("只看同途 {0}", multi.sharedCount())) })
            TextButton(onClick = { state.openMultiSelect() }) { Text(state.text("＋ 加人 / 减人")) }
        }

        val link = app.yuji.atlas.engine.DeepLinkParser.buildMulti(state.multiPersons)
        OutlinedButton(
            onClick = { state.openPoster() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(state.text("导出并看舆图海报")) }
        Text(state.text("分享并看（长按复制）："), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

        Text(state.text("全部站点（点击跳转）"), style = MaterialTheme.typography.titleMedium)
        if (scrollable) {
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
        headlineContent = { Text("${idx + 1}. ${state.stopAncient(step.stop)} · ${state.yearShort(step.year)}") },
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
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 事件行迹（点事溯局）：双阵营逐站推进。
 */
@Composable
fun EventJourneySheet(state: AppState, key: String, expanded: Boolean = false) {
    val loaded = remember(key) {
        if (state.eventJourney.story()?.key == key) true else state.eventJourney.load(key)
    }
    val story = state.eventJourney.story()
    val rootModifier = if (expanded) Modifier.fillMaxSize().padding(16.dp)
    else Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())
    if (!loaded || story == null) {
        Column(rootModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.text("「{0}」暂无事件行迹", key), color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { state.goBack() }) { Text(state.text("返回事件列表")) }
        }
        return
    }

    Column(rootModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(state.text(story.zh), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(story.courtesyZh, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TimelineFocusNote(state)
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

        LaunchedEffect(state.eventJourney.isPlaying) {
            while (state.eventJourney.isPlaying) {
                kotlinx.coroutines.delay(PlaySpeed.delayMs())
                if (state.eventJourney.autoAdvance()) {
                    state.eventJourney.currentStop()?.let {
                        state.timeline.seek(it.year)
                        state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                    }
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
            val eventPad = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = {
                    val wasAtEnd = !state.eventJourney.isPlaying && !state.eventJourney.hasNext()
                    state.eventJourney.togglePlaying()
                    if (wasAtEnd) {
                        state.eventJourney.currentStop()?.let {
                            state.timeline.seek(it.year)
                            state.focusMapOnCoord(it.coord)
                        }
                    }
                }, contentPadding = eventPad, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(state.text(if (state.eventJourney.isPlaying) "⏸ 暂停" else "▶ 推进"), maxLines = 1, softWrap = false)
                }
                SpeedChip()
                Button(onClick = {
                    state.eventJourney.prev()
                    state.eventJourney.currentStop()?.let {
                        state.timeline.seek(it.year)
                        state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                    }
                }, enabled = state.eventJourney.hasPrev(), contentPadding = eventPad, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(state.text("上一站"), maxLines = 1, softWrap = false)
                }
                Button(onClick = {
                    state.eventJourney.next()
                    state.eventJourney.currentStop()?.let {
                        state.timeline.seek(it.year)
                        state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                    }
                }, enabled = state.eventJourney.hasNext(), contentPadding = eventPad, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(state.text("下一站"), maxLines = 1, softWrap = false)
                }
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stop.descZh.isNotBlank()) {
                        app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                            state = state,
                            text = stop.descZh,
                            style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                            dynastyKey = story.dynastyKey,
                        )
                    }
                    if (stop.quoteZh.isNotBlank()) {
                        app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                            state = state,
                            text = stop.quoteZh,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.primary,
                            ),
                            dynastyKey = story.dynastyKey,
                        )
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
        OutlinedButton(
            onClick = { state.openPoster() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(state.text("导出事件沙盘海报")) }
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
            state.focusMapOnCoord(stop.coord, minZoom = 2.0f)
        },
    )
}
