package app.yuji.atlas.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yuji.atlas.engine.GraphEdge
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.engine.GraphNodeKind
import app.yuji.atlas.engine.LayoutPoint
import app.yuji.atlas.engine.RelationGraphBuilder
import app.yuji.atlas.engine.RelationGraphModel
import app.yuji.atlas.model.RelationType
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.X

internal enum class GraphViewMode(val labelZh: String) {
    NETWORK(labelZh = "关系网"),
    STORYLINE(labelZh = "交汇轨"),
}

internal enum class RichTabMode(val labelZh: String) {
    FOCUS(labelZh = "当前批注"),
    PROSE(labelZh = "全圈史略"),
}

private data class FocusCrumb(val focus: GraphFocus, val label: String)

internal fun relationColor(type: RelationType, isDerived: Boolean): Color =
    if (isDerived) AtlasColors.InkMuted
    else when (type) {
        RelationType.KIN -> AtlasColors.Cinnabar
        RelationType.MONARCH -> AtlasColors.Gold
        RelationType.MENTOR -> AtlasColors.Jade
        RelationType.ALLY -> AtlasColors.Water
        RelationType.RIVAL -> AtlasColors.InkSoft
    }

/**
 * 融合版多视角人物/事件/城池关系图谱卡片（v2.1）：
 * - 顶部：视角面包屑（支持一键换轴与回退）+「关系网 | 交汇轨」双视图切换 + 全屏放大；
 * - 中部：真实多边曲线与防碰撞节点（支持拖拽、聚焦降噪、共现虚线开关、连线直达事件）；
 * - 底部：交互式富文本批注与全圈史略（行内可点人名与事件，支持一键换轴与跳回地图）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InteractiveRelationGraphCard(
    state: AppState,
    initialFocus: GraphFocus,
    onPersonOpen: (String) -> Unit,
    onEventOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val narrativeRev = state.repo.narrative.revision
    var focusStack by remember(initialFocus) {
        mutableStateOf(listOf(FocusCrumb(initialFocus, "")))
    }
    var viewMode by remember { mutableStateOf(GraphViewMode.NETWORK) }
    var richTab by remember { mutableStateOf(RichTabMode.FOCUS) }
    var showDerived by remember { mutableStateOf(true) }
    var activeTypeFilter by remember { mutableStateOf<RelationType?>(null) }
    var fullscreenOpen by remember { mutableStateOf(false) }

    val activeFocus = focusStack.last().focus
    val model = remember(activeFocus, showDerived, narrativeRev, state.packRevision) {
        RelationGraphBuilder.build(state.repo, activeFocus, includeDerived = showDerived)
    }
    if (focusStack.lastOrNull()?.label.isNullOrEmpty() && !model.isEmpty) {
        focusStack = focusStack.dropLast(1) + FocusCrumb(activeFocus, model.title)
    }
    if (model.isEmpty) return

    var selectedNodeKey by remember(activeFocus) {
        mutableStateOf(model.nodes.firstOrNull { it.isCore }?.key ?: model.nodes.firstOrNull()?.key)
    }
    var selectedEdgeId by remember(activeFocus) {
        mutableStateOf(model.edges.firstOrNull()?.id)
    }
    var selectedEventId by remember(activeFocus) {
        mutableStateOf(model.edges.firstOrNull()?.eventId ?: model.intersections.firstOrNull()?.eventId)
    }
    val dragOverrides = remember(activeFocus) { mutableStateMapOf<String, LayoutPoint>() }

    fun pivotTo(nextFocus: GraphFocus, label: String) {
        activeTypeFilter = null
        focusStack = focusStack + FocusCrumb(nextFocus, label)
    }

    fun selectEdge(edge: GraphEdge) {
        selectedEdgeId = edge.id
        if (edge.eventId != null) selectedEventId = edge.eventId
        richTab = RichTabMode.FOCUS
    }

    JacketFrame(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 面包屑与视角徽标
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    val focusBadge = when (activeFocus) {
                        is GraphFocus.Person -> state.text("人物视角")
                        is GraphFocus.Persons -> state.text("多人对照")
                        is GraphFocus.Event -> state.text("事件视角")
                        is GraphFocus.Place -> state.text("城池视角")
                        is GraphFocus.Era -> state.text("时代切片")
                    }
                    Text(
                        focusBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                focusStack.forEachIndexed { idx, crumb ->
                    val isLast = idx == focusStack.lastIndex
                    if (idx > 0) {
                        Text("›", style = MaterialTheme.typography.labelSmall, color = AtlasColors.InkFaint,
                            modifier = Modifier.align(Alignment.CenterVertically))
                    }
                    Text(
                        crumb.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                        color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .then(
                                if (!isLast) Modifier.clickable { focusStack = focusStack.take(idx + 1) } else Modifier,
                            )
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            // 标题 + 双视图切换 + 全屏放大
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(
                        model.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (model.subtitle.isNotBlank()) {
                        Text(
                            model.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            GraphViewMode.entries.forEach { mode ->
                                val active = viewMode == mode
                                Surface(
                                    color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = MaterialTheme.shapes.extraSmall,
                                    modifier = Modifier.clickable { viewMode = mode },
                                ) {
                                    Text(
                                        state.text(mode.labelZh),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = { fullscreenOpen = true },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Lucide.Maximize2,
                            contentDescription = state.text("全屏查看关系图谱"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // 关系类型图例 + 共现派生线开关 + 重置排布
            if (viewMode == GraphViewMode.NETWORK) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val presentTypes = model.edges.filter { !it.isDerived }.map { it.type }.distinct()
                    presentTypes.forEach { type ->
                        val isSelected = activeTypeFilter == type
                        FilterChip(
                            selected = isSelected,
                            onClick = { activeTypeFilter = if (isSelected) null else type },
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(7.dp).background(relationColor(type, false), RoundedCornerShape(4.dp)))
                                    Text(state.text(type.labelZh), style = MaterialTheme.typography.labelSmall)
                                }
                            },
                        )
                    }
                    FilterChip(
                        selected = showDerived,
                        onClick = { showDerived = !showDerived },
                        label = { Text(state.text("共现派生"), style = MaterialTheme.typography.labelSmall) },
                    )
                    if (dragOverrides.isNotEmpty()) {
                        TextButton(
                            onClick = { dragOverrides.clear() },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text(state.text("重置布局"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // 主画布区
            if (viewMode == GraphViewMode.NETWORK) {
                RelationGraphNetworkCanvas(
                    state = state,
                    model = model,
                    selectedNodeKey = selectedNodeKey,
                    selectedEdgeId = selectedEdgeId,
                    activeTypeFilter = activeTypeFilter,
                    dragOverrides = dragOverrides,
                    canvasHeightDp = 280,
                    onNodeClick = { node ->
                        when (node.kind) {
                            GraphNodeKind.EVENT_HUB -> node.eventId?.let(onEventOpen)
                            GraphNodeKind.PLACE_HUB -> selectedNodeKey = node.key
                            GraphNodeKind.PERSON -> {
                                if (selectedNodeKey == node.key) {
                                    onPersonOpen(node.key)
                                } else {
                                    selectedNodeKey = node.key
                                    model.edges.firstOrNull { it.fromKey == node.key || it.toKey == node.key }
                                        ?.let(::selectEdge)
                                }
                            }
                        }
                    },
                    onEdgeClick = ::selectEdge,
                    onEventBadgeClick = { edge ->
                        selectEdge(edge)
                        edge.eventId?.let(onEventOpen)
                    },
                    onNodeDragged = { key, pt -> dragOverrides[key] = pt },
                )
            } else {
                RelationGraphStorylineCanvas(
                    state = state,
                    model = model,
                    selectedNodeKey = selectedNodeKey,
                    selectedEventId = selectedEventId,
                    onPersonClick = { key ->
                        if (selectedNodeKey == key) onPersonOpen(key)
                        else selectedNodeKey = key
                    },
                    onHubClick = { hub ->
                        selectedEventId = hub.eventId
                        model.edges.firstOrNull { it.eventId == hub.eventId }?.let { selectedEdgeId = it.id }
                    },
                )
            }

            // 底部交互富文本批注与史略双向联动
            RelationRichTextPanel(
                state = state,
                model = model,
                richTab = richTab,
                onTabChange = { richTab = it },
                selectedNodeKey = selectedNodeKey,
                selectedEdgeId = selectedEdgeId,
                selectedEventId = selectedEventId,
                onSelectPerson = { key ->
                    selectedNodeKey = key
                    model.edges.firstOrNull { it.fromKey == key || it.toKey == key }?.let { selectedEdgeId = it.id }
                },
                onOpenPerson = onPersonOpen,
                onOpenEvent = onEventOpen,
                onPivotPerson = { key, label -> pivotTo(GraphFocus.Person(key), label) },
                onPivotEvent = { evId, label -> pivotTo(GraphFocus.Event(evId), label) },
            )
        }
    }

    if (fullscreenOpen) {
        Dialog(
            onDismissRequest = { fullscreenOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(model.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small,
                            ) {
                                Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    GraphViewMode.entries.forEach { mode ->
                                        val active = viewMode == mode
                                        Surface(
                                            color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            shape = MaterialTheme.shapes.extraSmall,
                                            modifier = Modifier.clickable { viewMode = mode },
                                        ) {
                                            Text(
                                                state.text(mode.labelZh),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            IconButton(onClick = { dragOverrides.clear() }) {
                                Icon(Lucide.RotateCcw, contentDescription = state.text("重置布局"))
                            }
                            IconButton(onClick = { fullscreenOpen = false }) {
                                Icon(Lucide.X, contentDescription = state.text("关闭全屏图谱"))
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (viewMode == GraphViewMode.NETWORK) {
                            RelationGraphNetworkCanvas(
                                state = state,
                                model = model,
                                selectedNodeKey = selectedNodeKey,
                                selectedEdgeId = selectedEdgeId,
                                activeTypeFilter = activeTypeFilter,
                                dragOverrides = dragOverrides,
                                canvasHeightDp = null,
                                onNodeClick = { node ->
                                    when (node.kind) {
                                        GraphNodeKind.EVENT_HUB -> {
                                            fullscreenOpen = false
                                            node.eventId?.let(onEventOpen)
                                        }
                                        GraphNodeKind.PLACE_HUB -> selectedNodeKey = node.key
                                        GraphNodeKind.PERSON -> {
                                            if (selectedNodeKey == node.key) {
                                                fullscreenOpen = false
                                                onPersonOpen(node.key)
                                            } else {
                                                selectedNodeKey = node.key
                                                model.edges.firstOrNull { it.fromKey == node.key || it.toKey == node.key }
                                                    ?.let(::selectEdge)
                                            }
                                        }
                                    }
                                },
                                onEdgeClick = ::selectEdge,
                                onEventBadgeClick = { edge ->
                                    fullscreenOpen = false
                                    edge.eventId?.let(onEventOpen)
                                },
                                onNodeDragged = { key, pt -> dragOverrides[key] = pt },
                            )
                        } else {
                            RelationGraphStorylineCanvas(
                                state = state,
                                model = model,
                                selectedNodeKey = selectedNodeKey,
                                selectedEventId = selectedEventId,
                                onPersonClick = { key ->
                                    if (selectedNodeKey == key) {
                                        fullscreenOpen = false
                                        onPersonOpen(key)
                                    } else {
                                        selectedNodeKey = key
                                        model.edges.firstOrNull { it.fromKey == key || it.toKey == key }
                                            ?.let(::selectEdge)
                                    }
                                },
                                onHubClick = { hub ->
                                    selectedEventId = hub.eventId
                                    model.edges.firstOrNull { it.eventId == hub.eventId }?.let(::selectEdge)
                                },
                            )
                        }
                    }
                    RelationRichTextPanel(
                        state = state,
                        model = model,
                        richTab = richTab,
                        onTabChange = { richTab = it },
                        selectedNodeKey = selectedNodeKey,
                        selectedEdgeId = selectedEdgeId,
                        selectedEventId = selectedEventId,
                        onSelectPerson = { key ->
                            selectedNodeKey = key
                            model.edges.firstOrNull { it.fromKey == key || it.toKey == key }?.let(::selectEdge)
                        },
                        onOpenPerson = { key -> fullscreenOpen = false; onPersonOpen(key) },
                        onOpenEvent = { eid -> fullscreenOpen = false; onEventOpen(eid) },
                        onPivotPerson = { key, label -> pivotTo(GraphFocus.Person(key), label) },
                        onPivotEvent = { evId, label -> pivotTo(GraphFocus.Event(evId), label) },
                    )
                }
            }
        }
    }
}
