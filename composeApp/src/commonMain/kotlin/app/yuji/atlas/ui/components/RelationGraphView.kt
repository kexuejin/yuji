package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yuji.atlas.data.NarrativeIndex
import app.yuji.atlas.engine.GraphEdge
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.engine.GraphNode
import app.yuji.atlas.engine.GraphNodeKind
import app.yuji.atlas.engine.LayoutPoint
import app.yuji.atlas.engine.RelationGraphBuilder
import app.yuji.atlas.engine.RelationGraphLayout
import app.yuji.atlas.engine.RelationGraphModel
import app.yuji.atlas.engine.RichSegment
import app.yuji.atlas.model.RelationType
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.X
import kotlin.math.roundToInt

private enum class GraphViewMode(val labelZh: String) {
    NETWORK(labelZh = "关系网"),
    STORYLINE(labelZh = "交汇轨"),
}

private enum class RichTabMode(val labelZh: String) {
    FOCUS(labelZh = "当前批注"),
    PROSE(labelZh = "全圈史略"),
}

private data class FocusCrumb(val focus: GraphFocus, val label: String)

private fun relationColor(type: RelationType, isDerived: Boolean): Color =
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
    val narrativeRev = NarrativeIndex.revision
    var focusStack by remember(initialFocus) {
        val initModel = RelationGraphBuilder.build(state.repo, initialFocus, includeDerived = true)
        mutableStateOf(listOf(FocusCrumb(initialFocus, initModel.title)))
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

@Composable
private fun RelationGraphNetworkCanvas(
    state: AppState,
    model: RelationGraphModel,
    selectedNodeKey: String?,
    selectedEdgeId: String?,
    activeTypeFilter: RelationType?,
    dragOverrides: Map<String, LayoutPoint>,
    canvasHeightDp: Int?,
    onNodeClick: (GraphNode) -> Unit,
    onEdgeClick: (GraphEdge) -> Unit,
    onEventBadgeClick: (GraphEdge) -> Unit,
    onNodeDragged: (String, LayoutPoint) -> Unit,
) {
    val density = LocalDensity.current
    var canvasPx by remember { mutableStateOf(IntSize.Zero) }
    val gridColor = AtlasColors.InkFaint.copy(alpha = 0.28f)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    val sizeModifier = if (canvasHeightDp != null) {
        Modifier.fillMaxWidth().height(canvasHeightDp.dp)
    } else {
        Modifier.fillMaxSize()
    }

    val activeEdges = remember(model, selectedNodeKey, selectedEdgeId, activeTypeFilter) {
        model.edges.filter { edge ->
            (activeTypeFilter == null || edge.type == activeTypeFilter) &&
                (selectedNodeKey == null ||
                    edge.fromKey == selectedNodeKey ||
                    edge.toKey == selectedNodeKey ||
                    edge.id == selectedEdgeId)
        }.map { it.id }.toSet()
    }
    val activeNodes = remember(model, selectedNodeKey, activeEdges) {
        buildSet {
            if (selectedNodeKey != null) add(selectedNodeKey)
            model.edges.forEach { e ->
                if (e.id in activeEdges) {
                    add(e.fromKey)
                    add(e.toKey)
                }
            }
        }
    }

    Surface(
        color = bgColor,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, borderColor),
        modifier = sizeModifier,
    ) {
        Box(
            Modifier.fillMaxSize().onSizeChanged { canvasPx = it },
        ) {
            val w = canvasPx.width.toFloat()
            val h = canvasPx.height.toFloat()
            val layout = remember(model, w, h, dragOverrides.toMap()) {
                RelationGraphLayout.computeNetworkLayout(model, w, h, dragOverrides)
            }

            // 背景「计里画方」微格 + 二次贝塞尔真实连线
            Canvas(Modifier.fillMaxSize()) {
                val step = 28.dp.toPx()
                var gx = step
                while (gx < size.width) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                    gx += step
                }
                var gy = step
                while (gy < size.height) {
                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                    gy += step
                }

                model.edges.forEach { edge ->
                    val p1 = layout.nodePositions[edge.fromKey] ?: return@forEach
                    val p2 = layout.nodePositions[edge.toKey] ?: return@forEach
                    val ctrl = layout.edgeControlPoints[edge.id] ?: return@forEach
                    val isSel = edge.id == selectedEdgeId
                    val isVis = (activeTypeFilter == null || edge.type == activeTypeFilter) &&
                        (isSel || edge.id in activeEdges)
                    val color = relationColor(edge.type, edge.isDerived)
                    val alpha = when {
                        isSel -> 1f
                        isVis -> if (edge.isDerived) 0.72f else 0.92f
                        else -> 0.14f
                    }
                    val path = Path().apply {
                        moveTo(p1.x, p1.y)
                        quadraticTo(ctrl.x, ctrl.y, p2.x, p2.y)
                    }
                    val dash = when {
                        edge.isDerived -> PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                        edge.type == RelationType.RIVAL -> PathEffect.dashPathEffect(floatArrayOf(12f, 6f))
                        else -> null
                    }
                    drawPath(
                        path = path,
                        color = color.copy(alpha = alpha),
                        style = Stroke(
                            width = if (isSel) 5f else if (edge.isDerived) 2.5f else 3.2f,
                            cap = StrokeCap.Round,
                            pathEffect = dash,
                        ),
                    )
                }
            }

            // 连线中点胶囊（聚焦降噪：窄屏仅展示焦点/主关系胶囊防重叠；去除「690 ◆690」重复年份前缀）
            val isNarrowCanvas = w > 0f && w < with(density) { 420.dp.toPx() }
            val visibleEdges = model.edges.filter { edge ->
                val isSel = edge.id == selectedEdgeId
                (activeTypeFilter == null || edge.type == activeTypeFilter) &&
                    (isSel || edge.id in activeEdges)
            }
            val pillEdgeIds = remember(visibleEdges, selectedEdgeId, isNarrowCanvas) {
                if (!isNarrowCanvas) {
                    visibleEdges.map { it.id }.toSet()
                } else {
                    val picked = linkedSetOf<String>()
                    selectedEdgeId?.let { sel -> if (visibleEdges.any { it.id == sel }) picked += sel }
                    val nonDerived = visibleEdges.filter { !it.isDerived && it.id !in picked }
                    if (nonDerived.isNotEmpty()) {
                        nonDerived.take(3).forEach { picked += it.id }
                    } else {
                        visibleEdges.filter { it.isDerived && it.id !in picked }.take(2).forEach { picked += it.id }
                    }
                    picked
                }
            }
            model.edges.forEach { edge ->
                if (edge.id !in pillEdgeIds) return@forEach
                val isSel = edge.id == selectedEdgeId
                val pt = layout.edgeLabelPoints[edge.id] ?: return@forEach
                val edgeColor = relationColor(edge.type, edge.isDerived)
                val pillHalfW = with(density) { 38.dp.toPx() }
                val pillHalfH = with(density) { 12.dp.toPx() }
                val pillX = (pt.x - pillHalfW).coerceIn(4f, (w - pillHalfW * 2f - 4f).coerceAtLeast(4f))
                val pillY = (pt.y - pillHalfH).coerceIn(4f, (h - pillHalfH * 2f - 4f).coerceAtLeast(4f))
                Surface(
                    color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(99.dp),
                    border = BorderStroke(1.dp, if (isSel) MaterialTheme.colorScheme.primary else edgeColor),
                    modifier = Modifier
                        .offset {
                            IntOffset(pillX.roundToInt(), pillY.roundToInt())
                        }
                        .clickable { onEdgeClick(edge) },
                ) {
                    Row(
                        Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val evYear = edge.eventYear
                        val hasEvent = edge.eventId != null && evYear != null
                        val redundantYear = hasEvent && edge.label == "$evYear"
                        if (!redundantYear && edge.label.isNotBlank()) {
                            Text(
                                edge.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                        if (hasEvent && evYear != null) {
                            Text(
                                "◆${state.yearShort(evYear)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else AtlasColors.Jade,
                                modifier = Modifier.clickable { onEventBadgeClick(edge) },
                            )
                        }
                    }
                }
            }

            // 真实可点击可拖拽节点铭牌
            model.nodes.forEach { node ->
                val pt = layout.nodePositions[node.key] ?: return@forEach
                val isSel = node.key == selectedNodeKey
                val isDim = activeNodes.isNotEmpty() && node.key !in activeNodes
                val nodeBg = when (node.kind) {
                    GraphNodeKind.EVENT_HUB -> AtlasColors.Highlight
                    GraphNodeKind.PLACE_HUB -> MaterialTheme.colorScheme.surfaceContainerLowest
                    GraphNodeKind.PERSON -> if (node.isCore) AtlasColors.Highlight else MaterialTheme.colorScheme.surface
                }
                val nodeBorder = when {
                    isSel -> MaterialTheme.colorScheme.primary
                    node.kind == GraphNodeKind.EVENT_HUB -> AtlasColors.Jade
                    node.kind == GraphNodeKind.PLACE_HUB -> AtlasColors.Gold
                    node.isCore -> AtlasColors.Cinnabar
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
                val halfW = with(density) { 42.dp.toPx() }
                val halfH = with(density) { 20.dp.toPx() }

                Surface(
                    color = nodeBg.copy(alpha = if (isDim) 0.45f else 1f),
                    shape = if (node.kind == GraphNodeKind.EVENT_HUB) RoundedCornerShape(99.dp) else MaterialTheme.shapes.small,
                    border = BorderStroke(if (node.isCore || isSel) 2.dp else 1.dp, nodeBorder),
                    shadowElevation = if (isSel) 4.dp else 1.dp,
                    modifier = Modifier
                        .offset { IntOffset((pt.x - halfW).roundToInt(), (pt.y - halfH).roundToInt()) }
                        .widthIn(min = 72.dp, max = 104.dp)
                        .pointerInput(node.key, w, h) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val cur = layout.nodePositions[node.key] ?: pt
                                val padX = 44f
                                val padY = 24f
                                onNodeDragged(
                                    node.key,
                                    LayoutPoint(
                                        (cur.x + dragAmount.x).coerceIn(padX, (w - padX).coerceAtLeast(padX)),
                                        (cur.y + dragAmount.y).coerceIn(padY, (h - padY).coerceAtLeast(padY)),
                                    ),
                                )
                            }
                        }
                        .clickable { onNodeClick(node) }
                        .semantics { contentDescription = "${node.label} ${node.subtitle}" },
                ) {
                    Column(
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val prefix = when (node.kind) {
                            GraphNodeKind.EVENT_HUB -> "◆ "
                            GraphNodeKind.PLACE_HUB -> "⌖ "
                            GraphNodeKind.PERSON -> ""
                        }
                        Text(
                            "$prefix${node.label}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDim) 0.45f else 1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (node.subtitle.isNotBlank()) {
                            Text(
                                node.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDim) 0.45f else 1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Text(
                state.text("拖拽节点 · 点人切换 · 点◆看事件"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun RelationGraphStorylineCanvas(
    state: AppState,
    model: RelationGraphModel,
    selectedNodeKey: String?,
    selectedEventId: String?,
    onPersonClick: (String) -> Unit,
    onHubClick: (app.yuji.atlas.engine.StoryIntersection) -> Unit,
) {
    val palette = AtlasColors.MultiTrackPalette
    val density = LocalDensity.current
    val tickColor = AtlasColors.InkFaint.copy(alpha = 0.55f)
    val personCount = model.nodes.count { it.kind == GraphNodeKind.PERSON }.coerceAtLeast(1)
    val canvasHeight = maxOf(250.dp, (personCount * 32 + 52).dp)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().height(canvasHeight),
    ) {
        // BoxWithConstraints 必须拿外层有限视口 maxWidth；horizontalScroll 放在内层，否则 maxWidth 会变成 Infinity。
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val contentW = maxOf(maxWidth, (model.intersections.size * 68 + 130).dp)
            val widthPx = with(density) { contentW.toPx() }
            val heightPx = with(density) { canvasHeight.toPx() }
            val padLPx = with(density) { 86.dp.toPx() }
            val padRPx = with(density) { 32.dp.toPx() }
            val padTPx = with(density) { 30.dp.toPx() }
            val padBPx = with(density) { 22.dp.toPx() }
            val layout = remember(model, widthPx, heightPx, padLPx, padRPx, padTPx, padBPx) {
                RelationGraphLayout.computeStorylineLayout(
                    model = model,
                    width = widthPx,
                    height = heightPx,
                    padL = padLPx,
                    padR = padRPx,
                    padT = padTPx,
                    padB = padBPx,
                )
            }

            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                Box(Modifier.width(contentW).fillMaxHeight()) {
                    Canvas(Modifier.fillMaxSize()) {
                        layout.tickPositions.forEach { (_, x) ->
                            drawLine(
                                tickColor,
                                Offset(x, padTPx * 0.65f),
                                Offset(x, size.height - 8f),
                                strokeWidth = 1.5f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
                            )
                        }
                        layout.tracks.forEachIndexed { idx, track ->
                            if (track.points.size < 2) return@forEachIndexed
                            val color = palette[idx % palette.size]
                            val isSel = selectedNodeKey == null || selectedNodeKey.startsWith("__") || selectedNodeKey == track.personKey
                            val path = Path().apply {
                                moveTo(track.points.first().x, track.points.first().y)
                                for (i in 1 until track.points.size) {
                                    val prev = track.points[i - 1]
                                    val cur = track.points[i]
                                    val midX = (prev.x + cur.x) / 2f
                                    cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
                                }
                            }
                            drawPath(
                                path = path,
                                color = color.copy(alpha = if (isSel) 0.92f else 0.20f),
                                style = Stroke(width = if (selectedNodeKey == track.personKey) 5.5f else 3.2f, cap = StrokeCap.Round),
                            )
                        }
                    }

                    // 年份刻度
                    layout.tickPositions.forEach { (year, x) ->
                        val tickX = x.coerceIn(padLPx, (widthPx - padRPx - with(density) { 40.dp.toPx() }).coerceAtLeast(padLPx))
                        Text(
                            state.yearShort(year),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.offset { IntOffset((tickX + 4f).roundToInt(), 4) },
                        )
                    }

                    // 左侧人物标签
                    layout.tracks.forEachIndexed { idx, track ->
                        val color = palette[idx % palette.size]
                        val isSel = selectedNodeKey == track.personKey
                        Surface(
                            color = if (isSel) color else MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.extraSmall,
                            border = BorderStroke(1.dp, color),
                            modifier = Modifier
                                .offset {
                                    IntOffset(6, (track.baseY - with(density) { 11.dp.toPx() }).roundToInt())
                                }
                                .clickable { onPersonClick(track.personKey) },
                        ) {
                            Text(
                                track.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else color,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    // 交汇事件站
                    layout.hubs.forEach { hubPt ->
                        val isSel = hubPt.intersection.eventId == selectedEventId
                        val halfW = with(density) { 36.dp.toPx() }
                        val hubX = (hubPt.center.x - halfW).coerceIn(padLPx, (widthPx - halfW * 2f - 4f).coerceAtLeast(padLPx))
                        val hubY = (hubPt.center.y - with(density) { 11.dp.toPx() }).coerceIn(padTPx, (heightPx - with(density) { 26.dp.toPx() }).coerceAtLeast(padTPx))
                        Surface(
                            color = if (isSel) AtlasColors.Jade else AtlasColors.Highlight,
                            shape = RoundedCornerShape(99.dp),
                            border = BorderStroke(1.5.dp, AtlasColors.Jade),
                            modifier = Modifier
                                .offset {
                                    IntOffset(hubX.roundToInt(), hubY.roundToInt())
                                }
                                .clickable { onHubClick(hubPt.intersection) },
                        ) {
                            Text(
                                "◆ ${hubPt.intersection.title.take(6)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else AtlasColors.Jade,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelationRichTextPanel(
    state: AppState,
    model: RelationGraphModel,
    richTab: RichTabMode,
    onTabChange: (RichTabMode) -> Unit,
    selectedNodeKey: String?,
    selectedEdgeId: String?,
    selectedEventId: String?,
    onSelectPerson: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenEvent: (String) -> Unit,
    onPivotPerson: (String, String) -> Unit,
    onPivotEvent: (String, String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RichTabMode.entries.forEach { tab ->
                    val active = richTab == tab
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.clickable { onTabChange(tab) },
                    ) {
                        Text(
                            state.text(tab.labelZh),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (richTab == RichTabMode.PROSE) {
                val prose = buildAnnotatedString {
                    model.summarySegments.forEach { seg ->
                        when (seg) {
                            is RichSegment.Plain -> append(seg.text)
                            is RichSegment.PersonLink -> {
                                withLink(
                                    LinkAnnotation.Clickable(
                                        tag = "person:${seg.key}",
                                        styles = TextLinkStyles(
                                            SpanStyle(
                                                color = AtlasColors.Cinnabar,
                                                fontWeight = FontWeight.Bold,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                        linkInteractionListener = {
                                            onSelectPerson(seg.key)
                                            onOpenPerson(seg.key)
                                        },
                                    ),
                                ) { append(seg.label) }
                            }
                            is RichSegment.EventLink -> {
                                withLink(
                                    LinkAnnotation.Clickable(
                                        tag = "event:${seg.eventId}",
                                        styles = TextLinkStyles(
                                            SpanStyle(
                                                color = AtlasColors.Jade,
                                                fontWeight = FontWeight.Bold,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                        linkInteractionListener = { onOpenEvent(seg.eventId) },
                                    ),
                                ) { append("◆ ${seg.label}") }
                            }
                        }
                    }
                }
                Text(prose, style = MaterialTheme.typography.bodySmall)
                return@Column
            }

            val activeEdge = model.edges.firstOrNull { it.id == selectedEdgeId }
                ?: model.edges.firstOrNull { it.fromKey == selectedNodeKey || it.toKey == selectedNodeKey }
                ?: model.edges.firstOrNull()
                ?: return@Column
            val fromNode = model.nodes.firstOrNull { it.key == activeEdge.fromKey }
            val toNode = model.nodes.firstOrNull { it.key == activeEdge.toKey }
            val focusPersonNode = model.nodes.firstOrNull { it.key == selectedNodeKey && it.kind == GraphNodeKind.PERSON }
                ?: model.nodes.firstOrNull { it.key == activeEdge.toKey && it.kind == GraphNodeKind.PERSON }
                ?: model.nodes.firstOrNull { it.kind == GraphNodeKind.PERSON }
            val evId = activeEdge.eventId ?: selectedEventId
            val evObj = evId?.let { state.repo.findEventById(it) }

            val richEdgeText = buildAnnotatedString {
                if (fromNode != null && fromNode.kind == GraphNodeKind.PERSON) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "from:${fromNode.key}",
                            styles = TextLinkStyles(SpanStyle(color = AtlasColors.Cinnabar, fontWeight = FontWeight.Bold)),
                            linkInteractionListener = { onSelectPerson(fromNode.key) },
                        ),
                    ) { append(fromNode.label) }
                } else {
                    append(fromNode?.label ?: activeEdge.fromKey)
                }
                append(" ──【${activeEdge.label}】── ")
                if (toNode != null && toNode.kind == GraphNodeKind.PERSON) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "to:${toNode.key}",
                            styles = TextLinkStyles(SpanStyle(color = AtlasColors.Cinnabar, fontWeight = FontWeight.Bold)),
                            linkInteractionListener = { onSelectPerson(toNode.key) },
                        ),
                    ) { append(toNode.label) }
                } else {
                    append(toNode?.label ?: activeEdge.toKey)
                }
                if (evObj != null) {
                    append(" · ")
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "ev:${evObj.id}",
                            styles = TextLinkStyles(
                                SpanStyle(
                                    color = AtlasColors.Jade,
                                    fontWeight = FontWeight.Bold,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ),
                            linkInteractionListener = { onOpenEvent(evObj.id) },
                        ),
                    ) { append("◆ ${state.yearShort(evObj.year)}") }
                }
            }
            Text(richEdgeText, style = MaterialTheme.typography.labelMedium)

            if (activeEdge.note.isNotBlank()) {
                Text(
                    state.text(activeEdge.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (focusPersonNode != null) {
                    OutlinedButton(
                        onClick = { onOpenPerson(focusPersonNode.key) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${focusPersonNode.label} · ${state.text("档案")}", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { onPivotPerson(focusPersonNode.key, focusPersonNode.label) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${state.text("换轴")}：${focusPersonNode.label}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (evObj != null) {
                    OutlinedButton(
                        onClick = { onOpenEvent(evObj.id) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${state.text("事件")}：${state.yearShort(evObj.year)}", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { onPivotEvent(evObj.id, activeEdge.eventTitle ?: state.eventSite(evObj)) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(state.text("以事件展开"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
