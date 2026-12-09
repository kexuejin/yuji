package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.GraphEdge
import app.yuji.atlas.engine.GraphNode
import app.yuji.atlas.engine.GraphNodeKind
import app.yuji.atlas.engine.LayoutPoint
import app.yuji.atlas.engine.RelationGraphLayout
import app.yuji.atlas.engine.RelationGraphModel
import app.yuji.atlas.model.RelationType
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.roundToInt

@Composable
internal fun RelationGraphNetworkCanvas(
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
                        if (edge.eventId != null && evYear != null) {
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
