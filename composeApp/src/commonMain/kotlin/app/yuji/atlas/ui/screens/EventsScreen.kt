package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.yearSpanLabel
import app.yuji.atlas.ui.theme.AtlasColors
import app.yuji.atlas.ui.theme.bookProseStyle

/**
 * 事件总览（批次 D1）：五条双阵营沙盘，一屏看完再挑一条走进去。
 *
 * 为什么需要这一页：此前事件只能从「人物」页下半部分进入——事件是主线内容，
 * 却挂在人物列表的第二屏，发现成本高得离谱（用户走查原话「找不到事件在哪」）。
 *
 * 卡片不用 Material ListItem：每条事件的信息结构是「标题 / 时间与一句定性 / 两方阵营 /
 * 十站推进 / 为什么重要」，ListItem 只有两行，等于把最有用的部分砍掉。
 *
 * 批次 H12 加第二模式「大事」：757 条地标事件里只有 91 条能通过城池沿革读到，
 * 其余全靠「拖到恰好那一年」碰运气。默认仍停在「沙盘」——这是现有入口，
 * 不能因为新功能把老内容挤到第二屏。
 */
@Composable
fun EventsOverview(state: AppState) {
    var mode by remember { mutableStateOf(EventsMode.Sandbox) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
    ) {
        val stories = remember(state.packRevision) { state.repo.stories().sortedBy { it.span.firstOrNull() ?: 0 } }
        val allEvents = remember(state.packRevision) { state.repo.eventsByDynasty() }
        val eventCount = remember(allEvents) { allEvents.values.sumOf { it.size } }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = mode == EventsMode.Sandbox,
                onClick = { mode = EventsMode.Sandbox },
                label = { Text(state.text("沙盘（{0}）", stories.size), style = MaterialTheme.typography.labelMedium) },
            )
            FilterChip(
                selected = mode == EventsMode.Chronicle,
                onClick = { mode = EventsMode.Chronicle },
                label = { Text(state.text("大事（{0}）", eventCount), style = MaterialTheme.typography.labelMedium) },
            )
        }

        if (mode == EventsMode.Sandbox) {
            JacketSectionTitle(tr("历史事件"), tr("{0} 条 · 双阵营沙盘", stories.size))
            Text(state.text("逐站推进：哪一年、谁攻谁守、版图在哪一站易手。点开任意一条，地图会跟着走。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 27.dp, vertical = 2.dp),
            )
            stories.forEach { story ->
                EventOverviewCard(story) { state.openEventStory(story.key) }
            }
        } else {
            JacketSectionTitle(tr("大事编年"), "$eventCount 条 · 按朝代")
            Text(state.text("载籍里的地标事件，按朝分组。点组头展开，点事件看详情；每组可展开本朝的政权档案。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 27.dp, vertical = 2.dp),
            )
            DynastyGroups(state, allEvents)
        }

        TextButton(
            onClick = { state.closeSheet() },
            modifier = Modifier.padding(start = 12.dp),
            // 不一定从舆图进来（人物页也有入口），所以不写「返回地图」——只承诺「返回上一层」
        ) { Text(state.text("← 返回")) }
    }
}

private enum class EventsMode { Sandbox, Chronicle }

/**
 * 18 朝折叠组（批次 H12）。
 *
 * 默认只展开当前年份所在的那一朝：757 条一次全渲染会让首屏变成战国 48 行，
 * 来这一页的人先想知道「我在的这一朝有什么」。
 *
 * 折叠状态用 `rememberSaveable` 不行（`Set<String>` 没有默认 Saver），
 * 用普通 `remember` 即可——退出这页再进来重新按当前年份展开，比记住上次展开到哪更合理。
 */
@Composable
private fun DynastyGroups(state: AppState, groups: Map<String, List<app.yuji.atlas.model.LandmarkEvent>>) {
    val currentKey = remember(state.timeline.year()) {
        val year = state.timeline.year()
        // ChronicleData 是 14 朝，dynastyKey 是 18 个值；映射不上的年份就全不展开。
        app.yuji.atlas.ui.components.ChronicleData.dynasties
            .lastOrNull { it.fromYear <= year }?.name
            ?.let { zh -> app.yuji.atlas.ui.components.EventGroups.all.firstOrNull { it.second == zh }?.first }
    }
    var open by remember { mutableStateOf(setOfNotNull(currentKey)) }
    var openPolities by remember { mutableStateOf(emptySet<String>()) }

    val ordered = remember(groups) {
        groups.entries.sortedBy { app.yuji.atlas.ui.components.EventGroups.orderOf(it.key) }
    }
    ordered.forEach { (key, events) ->
        val name = app.yuji.atlas.ui.components.EventGroups.zhOf(key)
        val polities = remember(key, state.packRevision) { state.repo.politiesFor(key) }
        val isOpen = key in open
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable { open = if (isOpen) open - key else open + key }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$name（${events.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                if (polities.isNotEmpty()) {
                    Text(state.text("{0} 政权", polities.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable { openPolities = if (key in openPolities) openPolities - key else openPolities + key }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                Text(if (isOpen) "▾" else "▸", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
            if (isOpen) {
                if (key in openPolities) {
                    // 这一朝同时有哪些政权：读完该朝大事之后的下一个问题，同页最省一次跳转。
                    Text(state.text("本朝政权（{0}）", polities.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    polities.forEach { p ->
                        Text(
                            "${p.zh}（${yearSpanLabel(p.from, p.to)}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { state.openPolity(p.key) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                events.forEach { ev ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { state.openSheet(app.yuji.atlas.ui.Sheet.Event(ev.id)) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(state.eventHeadline(ev, short = true),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(yearLabel(ev.year), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventOverviewCard(story: PersonProfile, onClick: () -> Unit) {
    val campColors = remember(story.key) {
        story.camps.indices.map { i -> AtlasColors.MultiTrackPalette[i % AtlasColors.MultiTrackPalette.size] }
    }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    story.zh,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(tr("{0} 站", story.stops.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // 时间与一句定性：courtesyZh 上游就是「755 — 763 · 唐由盛转衰之枢」这种写法
            Text(
                story.courtesyZh,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // 十站势能条：每站一个圆点，按阵营着色——一眼看出攻守是否逆转，
            // 比「10 站」这个数字有信息量（淝水式的长驱与拉锯在条上完全不同形）。
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                story.stops.forEach { stop ->
                    val campIndex = story.camps.indexOfFirst { it.key == stop.camp }.coerceAtLeast(0)
                    Canvas(Modifier.size(7.dp)) {
                        drawCircle(campColors[campIndex % campColors.size])
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                story.camps.forEachIndexed { i, camp ->
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Canvas(Modifier.size(8.dp)) {
                            drawCircle(campColors[i % campColors.size])
                        }
                        Text(camp.zh, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (story.descZh.isNotBlank()) {
                Text(
                    story.descZh,
                    style = bookProseStyle(MaterialTheme.typography.bodySmall),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(tr("进入沙盘 ›"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
