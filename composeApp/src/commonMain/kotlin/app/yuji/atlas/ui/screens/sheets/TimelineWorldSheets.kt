package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.components.YearInput
import app.yuji.atlas.ui.yearLabel

/** 时间轴抽屉：朝代视窗 chips（改窗口）+ 年份快选 chips（改年份）+ 年份滑动微调。区别于桌面端的横向长条。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineSheet(state: AppState) {
    val range = state.repo.yearRange()
    val stations = state.timeline.stations()
    val current = state.timeline.year()

    // 批次H11：本抽屉在批次H11 里长高了一行「朝代视窗」chips，纵向溢出后
    // 「朝代视窗」标题会被系统导航栏压住、chips 整个看不见（真机 1080×2400 实测）。
    // 与城市沿革同一个解法：整列 verticalScroll，内容短时按内容收高、长时才滚。
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(state.text("拖动时间轴"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        // 批次H16：滑轨是 2351 年压在约 900px 上，1 年 ≈ 0.4px，手指拖不出「公元 755 年」。
        // 心里有具体年份时最直接的路是写出来——所以给输入框，而不是再加一根更细的滑轨。
        var yearDialog by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(yearLabel(current),
                style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { yearDialog = true }) {
                Text(state.text("跳到某一年"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
        if (yearDialog) JumpToYearDialog(
            range = range,
            onDismiss = { yearDialog = false },
            onJump = { year ->
                // 目标落在当前视窗外时必须先放开视窗：书脊与滑轨都会把落点钳回窗外，
                // 否则会出现「跳到 755，却停在窗外某年」的错觉。
                if (year !in state.timelineRange) state.resetTimelineRange()
                state.timeline.seek(year)
                yearDialog = false
            },
        )

        // 批次4：时间视窗双手柄（迁回网页版可缩放时间轴）——两个手柄收窄年份窗口，
        // 下面的年份滑块精度随之提高。双击视窗行复位到全局。拖手柄只改视窗、不改当前年份。
        val viewRange = state.timelineRange
        val globalFloat = range.first.toFloat()..range.last.toFloat()
        Text(state.text("时间视窗 · 拖两端、滑轨捏合或选朝代 · 双击复位"), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 批次H16：原来两根独立 Slider 各管一端，用户要先把左手柄拖进画面再拖右手柄，
        // 而且拖过界时会互相打架。改一根双手柄 RangeSlider：两个柄同一条轨道，
        // 端点的相对位置一眼可见（这是「视窗」这个概念唯一需要表达的东西）。
        RangeSlider(
            value = viewRange.first.toFloat().coerceIn(globalFloat)..
                viewRange.last.toFloat().coerceIn(globalFloat),
            onValueChange = { r -> state.setTimelineRange(r.start.toInt(), r.endInclusive.toInt()) },
            valueRange = globalFloat,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { state.resetTimelineRange() })
        }, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(state.text("起点 {0}", viewRange.first), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state.text("终点 {0}", viewRange.last), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 年份滑块（批次4：收窄到视窗内，提高该段的拖动精度）
        Slider(
            value = current.toFloat().coerceIn(viewRange.first.toFloat(), viewRange.last.toFloat()),
            onValueChange = { state.timeline.seek(it.toInt().coerceIn(viewRange)) },
            valueRange = viewRange.first.toFloat()..viewRange.last.toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )

        // 批次H11：朝代视窗 chips——与首屏滑轨的「朝代」菜单同一口径（窗口设成该朝槽 + 跳锚点年）。
        // 和下面那排的区别：那个只换年份、不动窗口；这排换窗口。
        Text(state.text("朝代视窗"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimelineWindow.entries(range).forEach { entry ->
                AssistChip(
                    onClick = { state.zoomToWindow(entry.range, entry.anchor) },
                    label = { Text(entry.name) },
                )
            }
        }

        // 年份快选 chips（批次H11 由「朝代快选」改名：这排只是 seek 到某个快照年、不动时间窗，
        // 与上面那排「朝代视窗」并列时两个名字都带「朝代」，真机上要靠副标题才分得清是哪一种）。
        Text(state.text("年份快选"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            stations.forEach { year ->
                // UX L1：chip 显示朝代名 + 年份，不再是裸数字
                val snap = state.repo.snapshots().firstOrNull { it.fromYear == year }
                val dynasty = snap?.caption?.substringBefore("（")?.substringBefore("·")?.trim().orEmpty()
                FilterChip(
                    selected = kotlin.math.abs(year - current) < 5,
                    onClick = { state.timeline.seek(year) },
                    label = { Text(if (dynasty.isNotBlank() && dynasty.length <= 8) "$dynasty $year" else year.toString()) },
                )
            }
        }

        // M9（WP-28）：同期世界史轻量对照胶囊（离线可用，空区间自动隐藏）
        app.yuji.atlas.ui.components.WorldSyncCapsule(state = state, year = current, modifier = Modifier.fillMaxWidth())

        // 当前快照说明
        state.timeline.currentSnapshot()?.let { snap ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(snap.caption, style = MaterialTheme.typography.bodyMedium)
                    if (snap.note.isNotBlank()) Text(snap.note, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 当年大事（交互 M1：改 LazyColumn + weight，事件多的年份可滚动看到全部）
        // 批次 H12：757 条大事摊在 2351 年上，76% 的年份一条都没有。原来只写「这一年暂无
        // 记载的大事」，等于把「往哪边拖」这个唯一有用的信息也吞了。改成三态：有就列；
        // 没有就给此前/此后最近各一条并可跳；全库都没有更早更晚才真是空。
        val events = state.repo.eventsForYear(current)
        if (events.isNotEmpty()) {
            Text(state.text("当年大事（{0}）", events.size), style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(events, key = { it.id }) { ev ->
                    Card(
                        Modifier.fillMaxWidth().clickable { state.openSheet(Sheet.Event(ev.id)) },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(state.eventHeadline(ev), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            // 标题不能还叫「当年大事」：内容是别年的事，那叫谎报。
            val before = state.repo.nearestEventBefore(current)
            val after = state.repo.nearestEventAfter(current)
            Text(state.text("本年无载"), style = MaterialTheme.typography.titleMedium)
            if (before == null && after == null) {
                Text(state.text("载籍里这一年之前与之后都没有事件记录。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                NearestEventRow(state, "此前最近", before, current)
                NearestEventRow(state, "此后最近", after, current)
            }
        }
    }
}

/**
 * 「本年无载」时的路标（批次 H12）：此前/此后最近各一条，点击跳到那一年。
 *
 * 为什么只给一条：它回答的是「往哪边拖」，不是「该读什么」。想看某一带的全部事件
 * 要走到「事件 · 大事」页——那里 757 条都在。给三条也还是不够，给三十条就把抽屉变成列表页。
 */
@Composable
private fun NearestEventRow(
    state: AppState,
    label: String,
    ev: app.yuji.atlas.model.LandmarkEvent?,
    current: Int,
) {
    if (ev == null) {
        Text(state.text("{0}：没有更早的记载了", state.text(label)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val gap = if (ev.year < current) current - ev.year else ev.year - current
    Row(Modifier.fillMaxWidth()
        .clickable { state.jumpToYear(ev.year) }
        .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(state.text("{0} · 相隔 {1} 年", state.text(label), gap),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(state.eventHeadline(ev, withMonth = true),
                style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Text(state.text("跳过去 ▸"), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * 「跳到某一年」的输入框。
 *
 * 放在抽屉里而不是首屏：首屏已经有一条滑轨、一条书脊、一张年份卡，再加一个输入框就是噪音；
 * 而抽屉是用户「我就要去某一年」时才会打开的地方，正是它该出现的位置。
 */
@Composable
private fun JumpToYearDialog(range: IntRange, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val year = YearInput.parse(raw)
        if (year == null) {
            error = "没认出年份。${YearInput.HINT}"
            return
        }
        if (!YearInput.isValid(year, range)) {
            error = "舆图收的是 ${yearLabel(range.first)} — ${yearLabel(range.last)}"
            return
        }
        onJump(year)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("跳到某一年"), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it; error = null },
                    singleLine = true,
                    isError = error != null,
                    label = { Text(tr("年份")) },
                    placeholder = { Text("755") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(error ?: YearInput.HINT,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }) { Text(tr("跳过去")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消")) }
        },
    )
}

/**
 * 同期世界史抽屉（原型「同期世界 · 对照 ›」）。
 *
 * 胶囊常驻在编年尺上方，点开就是这一页：当前年份 ±50 年的世界史锚点，
 * 每条给时间、区域、事件与「中西反差」，末尾直接把 AI 导游拉进同一段上下文。
 */
@Composable
fun WorldSheet(state: AppState) {
    val year = state.timeline.year()
    val events = remember(year, state.packRevision) { state.repo.narrative.worldSyncForYear(year, maxCount = 8) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                state.text("同期世界 · 对照"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "公元 ${state.yearText(year)} 前后 ±50 年",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (events.isEmpty()) {
            Text(
                state.text("这一时段暂无世界史锚点。拖动年份，或让 AI 导游做跨区域对照。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            events.forEach { ev ->
                val span = ev.endYear?.let { state.spanLine(ev.fromYear, it) } ?: state.yearText(ev.fromYear)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    ev.region.labelZh,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                span,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            state.dataText(ev.titleZh, ev.titleEn.ifBlank { null }),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (ev.summaryZh.isNotBlank()) {
                            app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                                state = state,
                                text = state.dataText(ev.summaryZh, ev.summaryEn.ifBlank { null }),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                dynastyKey = state.repo.dynastyKeyForYear(ev.fromYear).ifBlank { null },
                            )
                        }
                        if (ev.contrastZh.isNotBlank()) {
                            app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                                state = state,
                                text = "中西反差 · ${state.dataText(ev.contrastZh, ev.contrastEn.ifBlank { null })}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                ),
                                dynastyKey = state.repo.dynastyKeyForYear(ev.fromYear).ifBlank { null },
                            )
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                state.openAiGuide(
                    GuideContext(
                        year = year,
                        entityLabel = events.firstOrNull()?.titleZh ?: state.yearText(year),
                        locale = state.locale.tag,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(state.text("用 AI 深度对比同期世界"))
        }
    }
}
