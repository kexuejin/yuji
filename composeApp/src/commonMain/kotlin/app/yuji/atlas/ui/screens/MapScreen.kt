package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yuji.atlas.map.AtlasMapView
import app.yuji.atlas.map.EraOwnership
import app.yuji.atlas.map.MapLongPress
import app.yuji.atlas.map.PlaceProbeCache
import app.yuji.atlas.map.PolityHistory
import app.yuji.atlas.map.buildMarkers
import app.yuji.atlas.map.ownershipTransitions
import app.yuji.atlas.map.toSheet
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.DynastyBriefBar
import app.yuji.atlas.ui.components.SandboxDock
import app.yuji.atlas.ui.components.WorldSyncCapsule
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.voice.NarrationPlan
import kotlinx.coroutines.delay

/**
 * 地图主屏：全屏自绘舆图 + 悬浮控件。
 * 点地溯源卡位于 [MapProbeCard.kt]，顶部浮岛与右侧工具列位于 [MapControlsOverlay.kt]，
 * 搜索浮层位于 [MapSearchOverlay.kt]。
 */
@Composable
fun MapScreen(state: AppState) {
    val showIntro = !state.introShown
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val isLandscape = maxWidth > maxHeight
        MapScreenContent(state, showIntro, { state.dismissIntro() }, isLandscape)
    }
}

@Composable
private fun MapScreenContent(
    state: AppState,
    showIntro: Boolean,
    onIntroDismiss: () -> Unit,
    isLandscape: Boolean,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val year = state.timeline.year()
        val snapState = rememberMapSnapshotState(state, includeGhost = true)
        val snapshot = snapState.snapshot
        val ghost = snapState.ghost

        LaunchedEffect(year, state.voice.enabled) {
            if (!state.voice.enabled) return@LaunchedEffect
            state.voice.speakOnce(
                NarrationPlan.line(
                    NarrationPlan.segments(
                        year = year,
                        era = state.timeline.currentEra(),
                        event = state.repo.eventsForYear(year).firstOrNull(),
                    ),
                ),
            )
        }

        val markers = remember(year, state.packRevision) { buildMarkers(state.repo, year) }
        val selectedId = (state.sheet as? Sheet.City)?.modern?.let { "city:$it" }
            ?: (state.sheet as? Sheet.Event)?.id?.let { "event:$it" }
            ?: (state.sheet as? Sheet.PassDetail)?.key?.let { "pass:$it" }
        val chromeRects = remember { mutableStateMapOf<String, Rect>() }

        var longPress by remember { mutableStateOf<MapLongPress?>(null) }
        val probeCache = remember { PlaceProbeCache() }
        val allCities = remember(state.packRevision) { state.repo.cities() }
        val allEvents = remember(state.packRevision) { state.repo.allEvents() }
        val probe = remember(longPress, snapshot?.name) {
            longPress?.takeIf { it.marker == null }?.let {
                probeCache.probe(snapshot, allCities, allEvents, it.lon, it.lat)
            }
        }
        val probeHistory = remember { PolityHistory(state.repo) }
        var histOpen by remember { mutableStateOf(false) }
        var histLoading by remember { mutableStateOf(false) }
        var histRows by remember { mutableStateOf(listOf<EraOwnership>()) }
        var eraAnswer by remember { mutableStateOf<YearAnswer?>(null) }

        LaunchedEffect(state.pendingProbe) {
            val p = state.pendingProbe ?: return@LaunchedEffect
            state.pendingProbe = null
            longPress = p
        }
        LaunchedEffect(longPress) {
            histOpen = longPress?.openEra == true
            histLoading = false
            histRows = emptyList()
            eraAnswer = null
        }
        LaunchedEffect(longPress, histOpen) {
            val lp = longPress
            if (!histOpen || lp == null || lp.marker != null) return@LaunchedEffect
            histLoading = true
            histRows = ownershipTransitions(probeHistory.at(lp.lon, lp.lat))
            histLoading = false
        }
        LaunchedEffect(longPress, histOpen, year) {
            val lp = longPress
            if (!histOpen || lp == null || lp.marker != null) return@LaunchedEffect
            delay(220)
            eraAnswer = probeHistory.atYear(lp.lon, lp.lat, year).fold(
                onSuccess = { YearAnswer(year, it) },
                onFailure = { YearAnswer(year, null, it.message ?: "疆域片读取失败") },
            )
        }

        val nowEra = eraAnswer?.takeIf { it.year == year }
        val eventStory = (state.sheet as? Sheet.EventStory)?.let { state.repo.story(it.key) }
        val eventActive = if (eventStory != null && state.eventJourney.story()?.key == eventStory.key) {
            state.eventJourney.index()
        } else {
            -1
        }
        val highlightedPolity = rememberHighlightedPolity(state, snapshot)

        AtlasMapView(
            snapshot = snapshot,
            ghost = ghost,
            markers = markers,
            selectedId = selectedId,
            highlightedPolity = highlightedPolity,
            onMarkerClick = { marker ->
                longPress = null
                state.clearPinnedPolity()
                state.openSheet(marker.toSheet())
            },
            showMarkers = state.mapLayers.markers,
            controlsBottom = if (isLandscape) 118.dp else 226.dp,
            showControls = false,
            showScale = !state.bareMap,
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
            camera = state.mapCamera,
            year = year,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            modifier = Modifier.fillMaxSize(),
            chromeObstacles = chromeRects.values.toList(),
            onLongPress = { longPress = it },
            onMapClick = { lon, lat ->
                state.clearPinnedPolity()
                longPress = MapLongPress(x = 0f, y = 0f, marker = null, lon = lon, lat = lat)
            },
        )

        longPress?.let { lp ->
            MapProbeCard(
                state = state,
                lp = lp,
                year = year,
                probe = probe,
                histOpen = histOpen,
                histLoading = histLoading,
                histRows = histRows,
                nowEra = nowEra,
                onHistOpenChange = { histOpen = it },
                onDismiss = { longPress = null },
            )
        }

        if (snapState.loading && snapState.error == null) {
            Row(
                Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    state.text("展开舆图…"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        state.deepLinkNotice?.let { notice ->
            Card(
                Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { state.deepLinkNotice = null }) { Text(state.text("知道了")) }
                }
            }
        }

        snapState.error?.let { err ->
            Card(
                Modifier.align(Alignment.Center).padding(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        state.text("这一年的疆域图未能展开"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = snapState.retry) { Text(state.text("重试")) }
                    TextButton(onClick = { state.openSheet(Sheet.Timeline) }) { Text(state.text("换一个年份")) }
                }
            }
        }

        var showLayerPanel by remember { mutableStateOf(false) }
        var showCatalogPanel by remember { mutableStateOf(false) }
        var showSearchPanel by remember { mutableStateOf(false) }

        if (!state.bareMap) {
            MapTopIsland(
                state = state,
                year = year,
                snapshot = snapshot,
                showSearchPanel = showSearchPanel,
                onToggleSearch = {
                    showSearchPanel = !showSearchPanel
                    if (showSearchPanel) {
                        showLayerPanel = false
                        showCatalogPanel = false
                    }
                },
                onDismissSearch = { showSearchPanel = false },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .onGloballyPositioned { chromeRects["yearCard"] = it.boundsInRoot() },
            )

            MapRightToolbar(
                state = state,
                year = year,
                showLayerPanel = showLayerPanel,
                showCatalogPanel = showCatalogPanel,
                onToggleLayerPanel = {
                    showLayerPanel = !showLayerPanel
                    if (showLayerPanel) showCatalogPanel = false
                },
                onToggleCatalogPanel = {
                    showCatalogPanel = !showCatalogPanel
                    if (showCatalogPanel) showLayerPanel = false
                },
                onCloseCatalogPanel = { showCatalogPanel = false },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 92.dp, end = 12.dp)
                    .onGloballyPositioned { chromeRects["legend"] = it.boundsInRoot() },
            )
        }

        val sandboxActive = state.eventJourney.story() != null || state.journey.current() != null
        if (!state.bareMap) Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = if (isLandscape) 0.dp else 76.dp)
                .onGloballyPositioned { chromeRects["timeline"] = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (sandboxActive) {
                SandboxDock(state = state)
            } else {
                if (!isLandscape) {
                    WorldSyncCapsule(
                        state = state,
                        year = year,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                    DynastyBriefBar(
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

        if (state.bareMap) {
            Surface(
                onClick = { state.toggleBareMap() },
                Modifier.align(Alignment.TopEnd).padding(12.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    state.text("退出净图"),
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (showIntro && !isLandscape) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                    .clickable(onClick = onIntroDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Card(Modifier.padding(32.dp)) {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            state.text("禹迹"),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            state.text("拖时间轴，看两千四百年疆域涨落；\n点城池，读它的一生；\n搜古人，跟着他走一遍山河。"),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Button(onClick = onIntroDismiss) { Text(state.text("从这里开始")) }
                    }
                }
            }
        }
    }
}
