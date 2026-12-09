package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.GraphNodeKind
import app.yuji.atlas.engine.RelationGraphLayout
import app.yuji.atlas.engine.RelationGraphModel
import app.yuji.atlas.engine.StoryIntersection
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.roundToInt

@Composable
internal fun RelationGraphStorylineCanvas(
    state: AppState,
    model: RelationGraphModel,
    selectedNodeKey: String?,
    selectedEventId: String?,
    onPersonClick: (String) -> Unit,
    onHubClick: (StoryIntersection) -> Unit,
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
