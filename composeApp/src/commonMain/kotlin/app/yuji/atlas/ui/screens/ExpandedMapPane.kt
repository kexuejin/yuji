package app.yuji.atlas.ui.screens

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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.toSelection
import com.composables.icons.lucide.Crosshair
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.X
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 舆图页右栏：全幅地图 + 选中地标详情浮层（平板 Expanded 布局）。 */
@Composable
internal fun MapDetailWithOverlay(
    state: AppState,
    explorePaneWidth: Dp,
) {
    val year = state.timeline.year()
    val snapState = rememberMapSnapshotState(state, includeGhost = false)
    val snapshot = snapState.snapshot
    val markers = remember(year, state.packRevision) { app.yuji.atlas.map.buildMarkers(state.repo, year) }
    val selectedId = when (val sel = state.selection) {
        is Selection.City -> "city:${sel.modern}"
        is Selection.Pass -> "pass:${sel.key}"
        is Selection.Event -> "event:${sel.id}"
        else -> null
    }
    val chromeRects = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val paneMaxWidth = maxWidth
        val rightReserve = if (!state.bareMap && state.explorePaneOpen) explorePaneWidth + 24.dp else 16.dp
        var tabletProbe by remember { mutableStateOf<app.yuji.atlas.map.MapLongPress?>(null) }
        val highlightedPolity = rememberHighlightedPolity(state, snapshot)
        app.yuji.atlas.map.AtlasMapView(
            snapshot = snapshot,
            ghost = null,
            markers = markers,
            selectedId = selectedId,
            highlightedPolity = highlightedPolity,
            onMarkerClick = { m -> state.select(m.id.toSelection()) },
            onMapClick = { _, _ ->
                state.clearPinnedPolity()
                state.select(Selection.None)
            },
            journeyStops = if (state.selection is Selection.MultiJourney) emptyList() else state.journey.allStops(),
            activeStopIndex = if (state.selection is Selection.MultiJourney) -1 else state.journey.index(),
            journeyTracks = if (state.selection is Selection.MultiJourney) state.multiJourney.tracks() else emptyList(),
            journeySteps = if (state.selection is Selection.MultiJourney) state.multiJourney.steps() else emptyList(),
            activeJourneyStep = if (state.selection is Selection.MultiJourney) state.multiJourney.index() else -1,
            controlsBottom = if (state.bareMap) 16.dp else 182.dp,
            controlsEnd = rightReserve,
            showControls = state.bareMap,
            camera = state.mapCamera,
            year = year,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            chromeObstacles = chromeRects.values.toList(),
            onLongPress = { tabletProbe = it },
            modifier = Modifier.fillMaxSize(),
        )

        // 把右侧浮动「探索工作台」占位区登记进避让障碍表，防止地名标注（如明州）被工作台边缘切半。
        if (!state.bareMap && state.explorePaneOpen) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(rightReserve)
                    .fillMaxHeight()
                    .onGloballyPositioned { chromeRects["explorePane"] = it.boundsInRoot() },
            )
        } else {
            SideEffect { chromeRects.remove("explorePane") }
        }

        // 平板长按探询微卡（不抢选中详情，点 ✕ 收起）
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

        var showLayerPanel by remember { mutableStateOf(false) }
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

                    IconButton(onClick = { showLayerPanel = !showLayerPanel }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Lucide.Layers,
                            contentDescription = state.text("图层"),
                            modifier = Modifier.size(16.dp),
                            tint = if (showLayerPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(onClick = { state.openPoster() }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Lucide.Share2,
                            contentDescription = state.text("导出舆图海报"),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showLayerPanel,
                enter = expandVertically(tween(160)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(120)) + fadeOut(tween(120)),
            ) {
                val L = state.mapLayers
                app.yuji.atlas.ui.components.PaperIsland(shape = RoundedCornerShape(16.dp), elevation = 6.dp) {
                    val geoPacks = remember(year, state.packs, state.packRevision) { state.geometryPacksForYear(year) }
                    val geoScope = rememberCoroutineScope()
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(selected = L.relief, onClick = { state.toggleMapLayer("relief") }, label = { Text(state.text("地形")) })
                        FilterChip(selected = L.hydro, onClick = { state.toggleMapLayer("hydro") }, label = { Text(state.text("水系")) })
                        FilterChip(selected = L.corridors, onClick = { state.toggleMapLayer("corridors") }, label = { Text(state.text("廊道")) })
                        FilterChip(selected = L.ghost, onClick = { state.toggleMapLayer("ghost") }, label = { Text(state.text("残影")) })
                        FilterChip(selected = L.labels, onClick = { state.toggleMapLayer("labels") }, label = { Text(state.text("地名")) })
                        FilterChip(selected = L.regions, onClick = { state.toggleMapLayer("regions") }, label = { Text(state.text("政区")) })
                        FilterChip(selected = L.territory, onClick = { state.toggleMapLayer("territory") }, label = { Text(state.text("疆域")) })
                        FilterChip(selected = L.markers, onClick = { state.toggleMapLayer("markers") }, label = { Text(state.text("地标")) })
                        geoPacks.forEach { pack ->
                            val enabled = pack.id !in state.disabledPackIds
                            FilterChip(
                                selected = enabled,
                                onClick = {
                                    state.togglePackEnabled(pack.id, !enabled)
                                    geoScope.launch { state.loadPacks() }
                                },
                                label = {
                                    Text(
                                        pack.title.ifBlank { pack.id },
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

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
                    Box(Modifier.padding(14.dp)) {
                        SearchPanel(
                            state = state,
                            initialExpanded = true,
                            onDismiss = { showSearchPanel = false },
                        )
                    }
                }
            }
        }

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

        snapState.error?.let { err ->
            Card(
                Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 360.dp)
                    .onGloballyPositioned { chromeRects["errorCard"] = it.boundsInRoot() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        state.text("这一年的疆域图未能展开"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = snapState.retry) { Text(state.text("重试")) }
                    Text(
                        state.text("或用下方时间轴换一年"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        val sel = state.selection
        val activeAiSheet = state.sheet as? app.yuji.atlas.ui.Sheet.AiGuide
        val panelWidth = when {
            activeAiSheet != null -> 380.dp
            sel is Selection.MultiJourney || sel == Selection.MultiSelect -> 400.dp
            sel is Selection.Person || sel is Selection.City -> 340.dp
            else -> 280.dp
        }.coerceAtMost((paneMaxWidth - 24.dp).coerceAtLeast(160.dp))
        if (!state.bareMap && (activeAiSheet != null || sel != Selection.None)) {
            val detailTop = if (showLayerPanel) 142.dp else 88.dp
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = detailTop, end = rightReserve, bottom = 176.dp)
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
                    } else {
                        Box {
                            when (sel) {
                                is Selection.City -> CitySheet(state, sel.modern, expanded = true)
                                is Selection.Pass -> PassDetailSheet(state, sel.key)
                                is Selection.Event -> EventSheet(state, sel.id)
                                is Selection.Person -> PersonSheet(state, sel.key, stopsPreview = 3)
                                Selection.MultiJourney -> MultiJourneySheet(state, expanded = false)
                                Selection.MultiSelect -> MultiSelectSheet(state, expanded = false)
                                else -> Text(
                                    state.text("此地标暂无详情"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    state.clearPinnedPolity()
                                    state.select(Selection.None)
                                },
                                modifier = Modifier.align(Alignment.TopEnd).size(28.dp),
                            ) {
                                Icon(
                                    Lucide.X,
                                    contentDescription = state.text("关闭"),
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
