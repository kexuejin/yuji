package app.yuji.atlas.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.PaperIsland
import app.yuji.atlas.ui.text.LocalTranslate
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.theme.AtlasColors
import com.composables.icons.lucide.Crosshair
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.List
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Music2
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Sparkles
import kotlinx.coroutines.launch

/** 顶部一体化时空浮岛（年份/年号/大势 + 检索 + AI 导游）。 */
@Composable
internal fun MapTopIsland(
    state: AppState,
    year: Int,
    snapshot: Snapshot?,
    showSearchPanel: Boolean,
    onToggleSearch: () -> Unit,
    onDismissSearch: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val era = state.timeline.currentEra()
    Column(
        modifier = modifier,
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

                Surface(
                    onClick = onToggleSearch,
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
            SearchPanel(
                state = state,
                initialExpanded = true,
                onDismiss = onDismissSearch,
            )
        }
    }
}

/** 右侧极简浮动工具列（图层 / 名录 / 古琴伴读 / 净图 + 缩放栈）。 */
@Composable
internal fun MapRightToolbar(
    state: AppState,
    year: Int,
    showLayerPanel: Boolean,
    showCatalogPanel: Boolean,
    onToggleLayerPanel: () -> Unit,
    onToggleCatalogPanel: () -> Unit,
    onCloseCatalogPanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AnimatedVisibility(
            visible = showLayerPanel,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(120)),
        ) {
            val L = state.mapLayers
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
                        FilterChip(selected = L.relief, onClick = { state.toggleMapLayer("relief") }, label = { Text(state.text("地形")) })
                        FilterChip(selected = L.hydro, onClick = { state.toggleMapLayer("hydro") }, label = { Text(state.text("水系")) })
                        FilterChip(selected = L.corridors, onClick = { state.toggleMapLayer("corridors") }, label = { Text(state.text("廊道")) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = L.ghost, onClick = { state.toggleMapLayer("ghost") }, label = { Text(state.text("残影")) })
                        FilterChip(selected = L.labels, onClick = { state.toggleMapLayer("labels") }, label = { Text(state.text("地名")) })
                        FilterChip(selected = L.regions, onClick = { state.toggleMapLayer("regions") }, label = { Text(state.text("政区")) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = L.territory, onClick = { state.toggleMapLayer("territory") }, label = { Text(state.text("疆域")) })
                        FilterChip(selected = L.markers, onClick = { state.toggleMapLayer("markers") }, label = { Text(state.text("地标")) })
                        val allOn = L.relief && L.territory && L.ghost && L.hydro &&
                            L.corridors && L.markers && L.labels && L.regions
                        val allOff = !(L.relief || L.territory || L.ghost || L.hydro ||
                            L.corridors || L.markers || L.labels || L.regions)
                        TextButton(onClick = { state.setAllMapLayers(true) }, enabled = !allOn, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(state.text("全开")) }
                        TextButton(onClick = { state.setAllMapLayers(false) }, enabled = !allOff, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(state.text("全关")) }
                    }
                    val geoPacks = remember(year, state.packs, state.packRevision) { state.geometryPacksForYear(year) }
                    if (geoPacks.isNotEmpty()) {
                        val geoScope = rememberCoroutineScope()
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Text(
                            state.text("细化政区包"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                    MiniAction(state.text("城市")) { onCloseCatalogPanel(); state.openSheet(Sheet.Cities) }
                    MiniAction(state.text("关隘")) { onCloseCatalogPanel(); state.openSheet(Sheet.Passes) }
                    MiniAction(state.text("地标")) { onCloseCatalogPanel(); state.openSheet(Sheet.MarkerList) }
                    MiniAction(state.text("事件")) { onCloseCatalogPanel(); state.openEvents() }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperIsland(shape = RoundedCornerShape(14.dp), elevation = 4.dp) {
                Column(
                    modifier = Modifier.padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = onToggleLayerPanel, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Lucide.Layers,
                            contentDescription = state.text("图层"),
                            tint = if (showLayerPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onToggleCatalogPanel, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Lucide.List,
                            contentDescription = state.text("地标"),
                            tint = if (showCatalogPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = { state.toggleGuqinBar() }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Lucide.Music2,
                            contentDescription = state.text("古琴"),
                            tint = if (state.guqinBarVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = { state.openPoster() }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Lucide.Share2,
                            contentDescription = state.text("导出舆图海报"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = { state.toggleBareMap() }, modifier = Modifier.size(40.dp)) {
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
}

@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
        modifier = Modifier.heightIn(min = 30.dp),
    ) {
        Text(
            LocalTranslate.current(text),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(
            LocalTranslate.current(label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
