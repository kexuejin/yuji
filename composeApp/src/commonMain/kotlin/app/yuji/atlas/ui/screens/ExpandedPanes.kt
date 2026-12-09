package app.yuji.atlas.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.adaptive.AdaptiveSpec
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 平板 Expanded 布局的左列表与右详情路由壳。
 * 地图浮层实现位于 [ExpandedMapPane.kt]，各页签左列表与寻址地图位于 [ExpandedListPanes.kt]。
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
            TextButton(onClick = { state.closeSheet() }) { Text(state.text("收起 ✕")) }
            Spacer(Modifier.weight(1f))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Box(Modifier.weight(1f).widthIn(max = 640.dp).align(Alignment.CenterHorizontally)) {
            when (sheet) {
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
    explorePaneWidth: Dp = AdaptiveSpec.ExplorePaneWidth,
) {
    if (tabletSheetTitle(state.sheet) != null) {
        TabletSheetPane(state)
        return
    }
    if (state.selection is Selection.EventStory) {
        EventStoryPane(state, (state.selection as Selection.EventStory).key)
        return
    }
    if (state.selection is Selection.MultiJourney) {
        MultiJourneySheet(
            state,
            expanded = true,
            band = true,
            onBackToMap = { state.screen = AtlasScreen.Chronicle; state.select(Selection.None) },
        )
        return
    }
    if (state.screen == AtlasScreen.Chronicle) {
        MapDetailWithOverlay(state, explorePaneWidth = explorePaneWidth)
        return
    }
    if (state.screen == AtlasScreen.Quiz) {
        QuizMapPane(state)
        return
    }
    when (val sel = state.selection) {
        Selection.None -> when (state.screen) {
            AtlasScreen.Settings -> SettingsScreen(state)
            AtlasScreen.Persons -> MapDetailWithOverlay(state, explorePaneWidth = explorePaneWidth)
            else -> EmptyDetailHint(state.screen)
        }
        is Selection.City -> CityDetailPanel(state, sel.modern)
        is Selection.Person -> PersonDetailPanel(state, sel.key)
        is Selection.EventStory -> EventJourneySheet(state, sel.key, expanded = true)
        Selection.MultiSelect -> MultiSelectSheet(state, expanded = true)
        Selection.MultiJourney -> MultiJourneySheet(
            state,
            expanded = true,
            band = true,
            onBackToMap = { state.screen = AtlasScreen.Chronicle; state.select(Selection.None) },
        )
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
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            ) { Text(state.text("返回地图")) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Box(Modifier.fillMaxWidth().weight(0.46f)) {
            EventJourneySheet(state, key, expanded = true)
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

@Composable
private fun CityDetailPanel(state: AppState, modern: String) {
    CitySheet(state, modern, expanded = true)
}

@Composable
private fun PersonDetailPanel(state: AppState, key: String) {
    val returnKey = state.eventReturnKey
    Column(Modifier.fillMaxSize()) {
        if (returnKey != null) {
            TextButton(
                onClick = { state.openEventStory(returnKey, reset = false) },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text(state.text("返回事件行迹")) }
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
