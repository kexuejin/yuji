package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.ChronicleData
import app.yuji.atlas.ui.components.PaperIsland
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.theme.AtlasColors
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import kotlin.math.roundToInt

/**
 * v0.4 真实比例朝代编年尺（Proportional Chronicle Ribbon）：
 *
 * 1. 滑轨本体直接按真实国祚年数切分 14 朝色带（汉 422 年、唐 289 年如长河，秦 15 年、隋 37 年如刻痕），
 *    在移除压住比例尺的左侧竖带后，完整保留「段长 = 国祚年数」的历史尺度直觉；
 * 2. 左上角「当前朝代 · XX年 ▾」弹出历代国祚长度条形图快选，秦/隋/五代等短朝一键直达并自动聚焦视窗；
 * 3. 右上角「－ / 全史 / ＋」提供单手无级缩放，与双指捏合、双击放大/复位并行不冲突；
 * 4. 视窗缩到 160 年以内自动浮出十年/五年细刻度线，保持 44dp 隐形触控热区与「年份滑轨」语义锚点。
 */
@Composable
fun MapScrubber(
    state: AppState,
    modifier: Modifier = Modifier,
    showDynastyRail: Boolean = false,
) {
    val year = state.timeline.year()
    val global = state.repo.yearRange()
    val range = state.timelineRange
    val lo = range.first
    val hi = range.last
    val span = (hi - lo).coerceAtLeast(1)
    val stations = remember(range, state.packRevision) { state.timeline.stations() }
    val curDyn = remember(year) { ChronicleData.dynastyForYear(year) }
    val isFull = TimelineWindow.isFull(range, global)

    var dragging by remember { mutableStateOf(false) }
    var showDynastyDialog by remember { mutableStateOf(false) }
    // 原型编年尺行首的播放键：逐年自动推进，到视窗右端自动停；拖动/点按滑轨即暂停。
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(playing, year, hi) {
        if (!playing) return@LaunchedEffect
        kotlinx.coroutines.delay(650)
        if (year < hi) state.timeline.seek(year + 1) else playing = false
    }

    val cursorWidth by animateFloatAsState(
        targetValue = if (dragging) 4f else 2.5f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "scrubberCursor",
    )

    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val secondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val goldColor = AtlasColors.Gold
    val inkSoft = AtlasColors.InkSoft

    val dynasties = ChronicleData.dynasties
    val slots = remember(global) {
        dynasties.indices.map { i -> TimelineWindow.slotOf(i, global) }
    }

    PaperIsland(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        elevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            // 顶行：当前朝代国祚快选胶囊 + 视窗区间 + 单手缩放胶囊（－ / 全史 / ＋）+ 精细面板入口
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = {
                        if (!playing && year >= hi) state.timeline.seek(lo)
                        playing = !playing
                    },
                    shape = CircleShape,
                    color = secondaryContainer,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (playing) Lucide.Pause else Lucide.Play,
                            contentDescription = state.text(if (playing) "暂停时间轴" else "播放时间轴"),
                            tint = primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Surface(
                    onClick = { playing = false; showDynastyDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    color = secondaryContainer,
                    border = BorderStroke(1.dp, primary.copy(alpha = 0.28f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = state.text("{0} · {1}年 ▾", state.text(curDyn.name), curDyn.years),
                            style = MaterialTheme.typography.labelMedium,
                            color = primary,
                            maxLines = 1,
                        )
                    }
                }

                Text(
                    text = state.spanLine(lo, hi),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                // 单手缩放胶囊：－ / 全史(或跨度) / ＋（扩大触控热区并补齐读屏描述）
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, onSurface.copy(alpha = 0.12f)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clickable { playing = false; state.zoomTimelineBy(0.55f, year) }
                                .semantics { contentDescription = state.text("缩小时间轴") }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "−",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clickable {
                                    playing = false
                                    if (isFull) {
                                        val idx = dynasties.indexOf(curDyn).coerceAtLeast(0)
                                        state.enterDynastySlot(idx)
                                    } else {
                                        state.resetTimelineRange()
                                    }
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (isFull) state.text("全史") else state.text("{0}年", span),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isFull) MaterialTheme.colorScheme.onSurfaceVariant else primary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clickable { playing = false; state.zoomTimelineBy(1.8f, year) }
                                .semantics { contentDescription = state.text("放大时间轴") }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "+",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                IconButton(
                    onClick = { state.openSheet(Sheet.Timeline) },
                    modifier = Modifier
                        .size(40.dp)
                        .semantics { contentDescription = state.text("时间轴设置") },
                ) {
                    Text("⋮", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(4.dp))

            // 比例朝代编年尺本体（44dp 隐形触控热区，内含 24dp 可视比例色带 + 朝代字标 + 游标）
            val thumb = ((year - lo).toFloat() / span).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .semantics {
                        contentDescription = "年份滑轨"
                        stateDescription = "${state.yearText(year)} (${state.spanLine(lo, hi)})"
                    }
                    .pointerInput(lo, hi, stations) {
                        detectDragGestures(
                            onDragStart = { off ->
                                dragging = true
                                playing = false
                                state.timeline.seek(yearAt(off.x, size.width.toFloat(), lo, span))
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                state.timeline.seek(yearAt(change.position.x, size.width.toFloat(), lo, span))
                            },
                            onDragEnd = { dragging = false; snapToNearestStation(state, stations, lo, span) },
                            onDragCancel = { dragging = false },
                        )
                    }
                    // 不把 lo/hi 放入 key：捏合每帧都会通过 previewWindow 修改 timelineRange，
                    // 若以 lo/hi 为 key 会立即取消当前协程并中断双指缩放。
                    .pointerInput(global) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var pinched = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.count { it.pressed }
                                    if (pressed < 2 && !pinched && pressed == 1) {
                                        val moved = (event.changes.first().position - down.position).getDistance()
                                        if (moved > viewConfiguration.touchSlop) break
                                    }
                                    if (event.changes.size >= 2) {
                                        val zoom = event.calculateZoom()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        if (zoom != 1f && size.width > 0) {
                                            pinched = true
                                            val view = state.timelineRange
                                            val focus = yearAt(
                                                centroid.x,
                                                size.width.toFloat(),
                                                view.first,
                                                (view.last - view.first).coerceAtLeast(1),
                                            )
                                            val next = TimelineWindow.zoom(view.first, view.last, focus, zoom, global)
                                            state.previewWindow(next.first, next.last)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    if (event.changes.none { it.pressed }) break
                                }
                            } finally {
                                if (pinched) {
                                    val view = state.timelineRange
                                    state.setTimelineRange(view.first, view.last)
                                }
                            }
                        }
                    }
                    .pointerInput(lo, hi, stations) {
                        detectTapGestures(
                            onDoubleTap = { off ->
                                val v = state.timelineRange
                                if (v.last - v.first <= TimelineWindow.MIN_SPAN * 2) {
                                    state.resetTimelineRange()
                                } else {
                                    val focus = yearAt(
                                        off.x,
                                        size.width.toFloat(),
                                        v.first,
                                        (v.last - v.first).coerceAtLeast(1),
                                    )
                                    val next = TimelineWindow.zoom(v.first, v.last, focus, 2.2f, global)
                                    state.zoomToWindow(next, focus)
                                }
                            },
                            onTap = { off ->
                                playing = false
                                state.timeline.seek(yearAt(off.x, size.width.toFloat(), lo, span))
                                snapToNearestStation(state, stations, lo, span)
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                // 底层比例色带 + 细刻度 + 朱砂游标
                Canvas(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(7.dp))) {
                    val h = size.height
                    val w = size.width
                    drawRoundRect(
                        color = surfaceVariant.copy(alpha = 0.65f),
                        size = size,
                        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
                    )

                    // 按真实年份区间绘制每一朝比例段
                    dynasties.forEachIndexed { idx, d ->
                        val slot = slots[idx]
                        val s = slot.first.coerceAtLeast(lo)
                        val e = slot.last.coerceAtMost(hi)
                        if (e <= s) return@forEachIndexed
                        val x0 = ((s - lo).toFloat() / span) * w
                        val x1 = ((e - lo).toFloat() / span) * w
                        val segW = (x1 - x0).coerceAtLeast(1.5f)
                        val isActive = d.name == curDyn.name
                        val isShort = d.years <= 60
                        val fill = when {
                            isActive -> primary.copy(alpha = 0.20f)
                            isShort -> goldColor.copy(alpha = 0.26f)
                            idx % 2 == 1 -> inkSoft.copy(alpha = 0.11f)
                            else -> Color.Transparent
                        }
                        if (fill != Color.Transparent) {
                            drawRect(color = fill, topLeft = Offset(x0, 0f), size = Size(segW, h))
                        }
                        if (isActive) {
                            drawRect(color = primary, topLeft = Offset(x0, 0f), size = Size(segW, 2.dp.toPx()))
                        }
                        if (x0 > 1f) {
                            drawLine(
                                color = surfaceColor.copy(alpha = 0.9f),
                                start = Offset(x0, 0f),
                                end = Offset(x0, h),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                    }

                    // 缩到 160 年以内浮出十年/五年细刻度
                    if (span <= 160) {
                        val step = if (span <= 50) 5 else 10
                        var yv = lo - (((lo % step) + step) % step)
                        while (yv <= hi) {
                            if (yv in (lo + 1) until hi) {
                                val x = ((yv - lo).toFloat() / span) * w
                                val major = yv % 50 == 0
                                val tickH = if (major) 8.dp.toPx() else 4.5.dp.toPx()
                                drawLine(
                                    color = inkSoft.copy(alpha = if (major) 0.55f else 0.28f),
                                    start = Offset(x, h - tickH),
                                    end = Offset(x, h),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }
                            yv += step
                        }
                    }

                    // 朱砂游标竖线
                    val tx = (thumb * w).coerceIn(2f, (w - 2f).coerceAtLeast(2f))
                    val cw = cursorWidth.dp.toPx()
                    drawLine(
                        color = surfaceColor,
                        start = Offset(tx, 0f),
                        end = Offset(tx, h),
                        strokeWidth = cw + 2.dp.toPx(),
                    )
                    drawLine(
                        color = primary,
                        start = Offset(tx, 0f),
                        end = Offset(tx, h),
                        strokeWidth = cw,
                    )
                }

                // 在足够宽的朝代段内叠印朝代名（自动避让窄段）
                Row(
                    modifier = Modifier.fillMaxWidth().height(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dynasties.forEachIndexed { idx, d ->
                        val slot = slots[idx]
                        val s = slot.first.coerceAtLeast(lo)
                        val e = slot.last.coerceAtMost(hi)
                        if (e <= s) return@forEachIndexed
                        val weight = ((e - s).toFloat() / span).coerceAtLeast(0.001f)
                        val isActive = d.name == curDyn.name
                        Box(
                            modifier = Modifier.weight(weight).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val showThreshold = if (showDynastyRail) 0.045f else 0.075f
                            if (weight >= showThreshold) {
                                val display = if (state.locale == app.yuji.atlas.ui.text.AppLocale.En) {
                                    val full = state.text(d.name)
                                    if (weight >= 0.14f) full
                                    else full.split(' ', '&').filter { it.isNotEmpty() }.joinToString("") { it.take(1) }.take(2)
                                } else {
                                    state.text(if (weight >= 0.14f) d.name else d.name.take(1))
                                }
                                Text(
                                    text = display,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 历代国祚长度对照快选弹窗（解决秦 15 年、隋 37 年等短朝一键直达与聚焦）
    if (showDynastyDialog) {
        val maxYears = remember { dynasties.maxOf { it.years }.coerceAtLeast(1) }
        AlertDialog(
            onDismissRequest = { showDynastyDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    state.text("历代国祚长度 · 快选"),
                    style = MaterialTheme.typography.titleMedium,
                    color = primary,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        state.text("条长代表真实持续年数；点选任意朝代可直达并聚焦放大时间轴"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    dynasties.forEachIndexed { idx, d ->
                        val isCurrent = d.name == curDyn.name
                        val barFraction = (d.years.toFloat() / maxYears).coerceIn(0.04f, 1f)
                        Surface(
                            onClick = {
                                showDynastyDialog = false
                                val slot = slots[idx]
                                state.zoomToWindow(slot, d.fromYear.coerceIn(slot))
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isCurrent) secondaryContainer else MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                            border = BorderStroke(
                                1.dp,
                                if (isCurrent) primary.copy(alpha = 0.4f) else onSurface.copy(alpha = 0.08f),
                            ),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${state.text(d.name)}  ${d.span}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isCurrent) primary else onSurface,
                                    )
                                    Text(
                                        text = "${d.years}${state.text("年")}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (d.years <= 60 || isCurrent) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(barFraction)
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (isCurrent) primary else inkSoft.copy(alpha = 0.55f)),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDynastyDialog = false }) {
                    Text(state.text("关闭"))
                }
            },
        )
    }
}

/** 屏幕 x → 年份（含两端钳制）。 */
private fun yearAt(x: Float, width: Float, lo: Int, span: Int): Int {
    if (width <= 0f) return lo
    val f = (x / width).coerceIn(0f, 1f)
    return lo + (f * span).roundToInt()
}

/** 松手吸附：只在离某个疆域变化年足够近时吸过去（阈值 2.5% 跨度）。 */
private fun snapToNearestStation(state: AppState, stations: List<Int>, lo: Int, span: Int) {
    if (stations.isEmpty()) return
    val y = state.timeline.year()
    val tol = (span * 0.025f).coerceAtLeast(1f)
    val nearest = stations.minByOrNull { kotlin.math.abs(it - y) } ?: return
    if (kotlin.math.abs(nearest - y) <= tol) state.timeline.seek(nearest)
}
