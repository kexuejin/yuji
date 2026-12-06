package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import app.yuji.atlas.ui.components.DynastyRail
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.ChronicleData
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.roundToInt

/**
 * 首屏常驻的年份滑轨（2026-12-01 「交互要比网页好」）。
 *
 * 此前这块只是一个写着「拖动时间轴 · 看疆域流转」的按钮，点开才在抽屉里调年份——
 * 也就是说「拖时间轴看疆域涨落」这件产品最核心的动作，在手机上一次都做不了。
 * 网页版底部有一条常驻色带；移动端要做的是**拇指能直接拖**的东西，并且比网页多两条：
 *
 * 1. 刻度落在「疆域真正变化的年份」（214 个快照站点），不是等距年份——
 *    拖到刻度附近会吸附，免得停在一个疆域没有变化的年份上、以为地图卡住了；
 * 2. 拖的过程中连续跟手、松手才吸附，不是每帧都往刻度上跳。
 *
 * 滑轨宽度即年份跨度，刻度用极淡的竖线表示，当前年份以朱砂进度条 + 圆点表示。
 */
@Composable
fun MapScrubber(state: AppState, modifier: Modifier = Modifier, showDynastyRail: Boolean = false) {
    val year = state.timeline.year()
    val global = state.repo.yearRange()
    val range = state.timelineRange
    val lo = range.first
    val hi = range.last
    val span = (hi - lo).coerceAtLeast(1)
    // 疆域变化年份（快照站点）：既是刻度，也是吸附目标
    val stations = remember(range) { state.timeline.stations() }

    var dragging by remember { mutableStateOf(false) }
    // 批次A4：圆点跟手放大/回落的弹性反馈（spring 而非硬切，手指按下的「抓住了」感）
    val thumbRadius by animateFloatAsState(
        targetValue = if (dragging) 9f else 7f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "scrubberThumb",
    )
    // Canvas 的 draw 作用域不是 @Composable，颜色必须在组合作用域取好再传进去
    val primary = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Card(
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            // 这里**不重复当前年份**：顶部年份卡已经是第一焦点（35sp 朱砂 + 帝王年号），
            // 滑轨再写一遍同样的「公元前 403 年 周威烈王」= 同一屏两处冗余读点。
            // 滑轨要给的是一把尺子的刻度感：两端 = 可拖范围。
            // 批次H16：横屏不画书脊（365dp 高、秦只剩 1px），朝代入口改走这条横带。
            if (showDynastyRail) {
                DynastyRail(
                    currentName = ChronicleData.dynastyForYear(year).name,
                    viewRange = range,
                    yearRange = global,
                    onPick = { state.enterDynastySlot(it) },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = yearLabel(lo),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = yearLabel(hi),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 精细控制（年份滑块 + 朝代 chips + 时间视窗）仍在抽屉里，这里只给一眼可见的拖拽
                IconButton(
                    onClick = { state.openSheet(Sheet.Timeline) },
                    modifier = Modifier.minimumInteractiveComponentSize().padding(start = 4.dp)
                        .semantics { contentDescription = "时间轴设置" },
                ) {
                    Text("⋮", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val thumb = ((year - lo).toFloat() / span).coerceIn(0f, 1f)
            Canvas(
                // 批次H15：可触摸高度 28dp → 40dp。真机上「双指捏不动」不是手势写错，
                // 是这条 3dp 细线的落指区域太窄，两根手指根本放不下（用户实测第 1 条）。
                Modifier.fillMaxWidth().height(40.dp)
                    // 读屏与采集脚本的稳定锚点：这条滑轨是年谱首屏独有的，页面判定不能靠
                    // 「拖动时间轴」旧胶囊文案（已被本组件替换，准备脚本据此判页会全部采集失败）
                    .semantics {
                        contentDescription = "年份滑轨"
                        stateDescription = "${state.yearText(year)} (${state.spanLine(lo, hi)})"
                    }
                    .pointerInput(lo, hi, stations) {
                        detectDragGestures(
                            onDragStart = { off ->
                                dragging = true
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
                    // 捏合缩放。真机实测（H15）发现两个必须同时修的问题：
                    // ① 只有「第二根手指真的落下」才接管，单指一旦越过 touchSlop 就立刻退出，
                    //    否则本协程一直等到全部抬起，把拖动的事件全吃掉——用户原话
                    //    「单指拖滑轨挑年份变得不灵」；
                    // ② 松手后**不吸附、不跳年**：捏出来是哪一段就是哪一段。H11 会吸到朝代锚点，
                    //    用户原话「能缩放，但松手后跳的范围不对」。
                    .pointerInput(lo, hi, global) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var pinched = false
                            // 收尾必须放在 finally：手势结束时（两指先后抬起）本协程是被取消的，
                            // 那个「最后一个 up」事件不一定送到这里，循环里的 break 永远等不到。
                            // H13 之前这里写在循环之后，于是松手既不吸附也不跳锚点——
                            // 真机上表现为「捏完窗口停在一个零碎区间，书脊不拉伸、年份不动」，
                            // 而 adb 注入不了双指，所以 H11 的自由手测根本没碰到它。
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
                                            val focus = yearAt(centroid.x, size.width.toFloat(), view.first, (view.last - view.first).coerceAtLeast(1))
                                            val next = TimelineWindow.zoom(view.first, view.last, focus, zoom, global)
                                            // 捏合中只改窗口不 seek：seek 会触发地图重投影，
                                            // 边捏边重绘在 30 万要素量级上必然掉帧。
                                            state.previewWindow(next.first, next.last)
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    if (event.changes.none { it.pressed }) break
                                }
                            } finally {
                                if (pinched) {
                                    // 只做最小跨度钳制（setTimelineRange 内部会把当前年带进窗内），
                                    // 不再吸附到朝代锚点：手指捏到哪，窗口就是哪。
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
                                    val focus = yearAt(off.x, size.width.toFloat(), v.first, (v.last - v.first).coerceAtLeast(1))
                                    val next = TimelineWindow.zoom(v.first, v.last, focus, 2f, global)
                                    state.zoomToWindow(next, focus)
                                }
                            },
                            onTap = { off ->
                                state.timeline.seek(yearAt(off.x, size.width.toFloat(), lo, span))
                                snapToNearestStation(state, stations, lo, span)
                            },
                        )
                    },
            ) {
                val trackH = 3.dp.toPx()
                val cy = size.height / 2f
                // 底轨
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = CornerRadius(trackH / 2f),
                )
                // 刻度：窗口还宽时用疆域真正的变化年（214 个快照站点）；
                // 缩到 80 年以内，站点已经稀到没有刻度感，改用十年网格——
                // 这是「缩进秦朝以后还能一眼数出年份」的关键，否则 114 年窗里可能一根线都没有。
                if (span <= 80) {
                    val step = if (span <= 30) 5 else 10
                    var yv = lo - (((lo % step) + step) % step)
                    while (yv <= hi) {
                        if (yv in lo..hi) {
                            val x = ((yv - lo).toFloat() / span) * size.width
                            val major = yv % 50 == 0
                            drawLine(
                                color = AtlasColors.InkSoft.copy(alpha = if (major) 0.34f else 0.18f),
                                start = Offset(x, cy - (if (major) 7.dp.toPx() else 4.dp.toPx())),
                                end = Offset(x, cy + (if (major) 7.dp.toPx() else 4.dp.toPx())),
                                strokeWidth = 1f,
                            )
                        }
                        yv += step
                    }
                } else {
                    // 批次H16：再往下细一档。
                    // 214 个站点在全域（2351 年 / 约 900px）上平均 11px 一根，画出来是一片
                    // 「条码」——看着像噪点，读不出任何结构（真机截图 /tmp/v3-scrub.png）。
                    // 400 年以上只画**朝代界**（14 根，窗口再宽也不会变密），
                    // 80–400 年才把站点铺回去（此时最多 50 根上下，间距够读）。
                    if (span > 400) {
                        for (dd in ChronicleData.dynasties) {
                            if (dd.year !in lo..hi) continue
                            val x = ((dd.year - lo).toFloat() / span) * size.width
                            drawLine(
                                color = AtlasColors.InkSoft.copy(alpha = 0.30f),
                                start = Offset(x, cy - 8.dp.toPx()),
                                end = Offset(x, cy + 8.dp.toPx()),
                                strokeWidth = 1f,
                            )
                        }
                    } else {
                        for (st in stations) {
                            val f = ((st - lo).toFloat() / span).coerceIn(0f, 1f)
                            val x = f * size.width
                            drawLine(
                                color = AtlasColors.InkSoft.copy(alpha = 0.20f),
                                start = Offset(x, cy - 6.dp.toPx()),
                                end = Offset(x, cy + 6.dp.toPx()),
                                strokeWidth = 1f,
                            )
                        }
                    }
                }
                // 已走过的一段：朱砂
                val tx = thumb * size.width
                drawRoundRect(
                    color = primary,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(tx.coerceAtLeast(trackH / 2f), trackH),
                    cornerRadius = CornerRadius(trackH / 2f),
                )
                // 圆点：拖动时放大，给「抓住了」的反馈（弹性过渡）
                val r = thumbRadius.dp.toPx()
                drawCircle(color = Color.White, radius = r + 2f, center = Offset(tx, cy))
                drawCircle(color = primary, radius = r, center = Offset(tx, cy))
            }
        }
    }
}

/** 屏幕 x → 年份（含两端钳制）。 */
private fun yearAt(x: Float, width: Float, lo: Int, span: Int): Int {
    if (width <= 0f) return lo
    val f = (x / width).coerceIn(0f, 1f)
    return lo + (f * span).roundToInt()
}

/**
 * 松手吸附：只在「离某个疆域变化年足够近」时吸过去（阈值 2.5% 跨度）。
 * 全时段强制吸附会让拖拽发黏、跨朝代时手指一动就跳几百年，所以阈值必须小。
 */
private fun snapToNearestStation(state: AppState, stations: List<Int>, lo: Int, span: Int) {
    if (stations.isEmpty()) return
    val y = state.timeline.year()
    val tol = (span * 0.025f).coerceAtLeast(1f)
    val nearest = stations.minByOrNull { kotlin.math.abs(it - y) } ?: return
    if (kotlin.math.abs(nearest - y) <= tol) state.timeline.seek(nearest)
}

