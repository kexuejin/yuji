package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.FollowUpIntent
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.data.NarrativeIndex
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.model.*
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.text.Text

/**
 * M8（WP-24）：朝代兴衰四阶段卡片（离线可用）。
 */
@Composable
fun RiseFallArcCard(
    state: AppState,
    stages: List<ArcStage>,
    modifier: Modifier = Modifier,
) {
    if (stages.isEmpty()) return
    var selected by remember(stages) { mutableIntStateOf(if (stages.size > 1) 1 else 0) }
    val cur = stages[selected.coerceIn(stages.indices)]

    JacketFrame(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JacketSectionTitle(state.text("兴衰脉络"), state.text("离线精编"), horizontalPadding = 2.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                stages.forEachIndexed { idx, s ->
                    FilterChip(
                        selected = idx == selected,
                        onClick = { selected = idx },
                        label = { Text(state.text(s.stage.labelZh), style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                "${cur.titleZh}（${state.spanLine(cur.fromYear, cur.toYear)}）",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (cur.policyZh.isNotBlank()) {
                Text(
                    state.text("核心政策：${cur.policyZh}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (cur.causeZh.isNotBlank()) {
                Text(
                    state.text(cur.causeZh),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * M8（WP-24）→ v2.1 多视角交互式关系图谱入口（兼容旧签名，委托给 [InteractiveRelationGraphCard]）。
 */
@Composable
fun RelationGraphCard(
    state: AppState,
    centerKey: String,
    centerZh: String,
    relations: List<PersonRelation>,
    onPersonClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    InteractiveRelationGraphCard(
        state = state,
        initialFocus = GraphFocus.Person(centerKey),
        onPersonOpen = onPersonClick,
        onEventOpen = { evId ->
            state.repo.findEventById(evId)?.let { ev ->
                state.timeline.seek(ev.year)
                state.openSheet(Sheet.Event(ev.id))
            }
        },
        modifier = modifier,
    )
}

/**
 * M8（WP-24）：跨媒介延伸资源卡片（纪录片 / 书籍 / 动画 / 诗词 / 成语）。
 */
@Composable
fun MediaResourcesCard(
    state: AppState,
    resources: List<MediaResource>,
    modifier: Modifier = Modifier,
) {
    if (resources.isEmpty()) return
    JacketFrame(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JacketSectionTitle(state.text("延伸书影音与典故"), state.text("离线推荐"), horizontalPadding = 2.dp)
            resources.forEach { res ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.extraSmall,
                        ) {
                            Text(
                                state.text(res.kind.labelZh),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            state.dataText(res.titleZh, res.titleEn.ifBlank { null }),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (res.reasonZh.isNotBlank()) {
                        Text(
                            state.dataText(res.reasonZh, res.reasonEn.ifBlank { null }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/**
 * M9（WP-28）：轻量级「同期世界」对照胶囊与展开卡片。
 * 若当前年份 ±50 年内无匹配世界史锚点，自动隐藏不占空间。
 */
@Composable
fun WorldSyncCapsule(
    state: AppState,
    year: Int,
    modifier: Modifier = Modifier,
) {
    val events = remember(year) { NarrativeIndex.worldSyncForYear(year, maxCount = 2) }
    if (events.isEmpty()) return
    var expanded by remember(year) { mutableStateOf(false) }
    val primary = events.first()

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
            modifier = Modifier.clickable { expanded = !expanded },
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    state.text("同期世界"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    state.dataText(primary.titleZh, primary.titleEn.ifBlank { null }),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    if (expanded) "▴" else "▾",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (expanded) {
            JacketFrame(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    events.forEach { ev ->
                        val span = ev.endYear?.let { state.spanLine(ev.fromYear, it) } ?: state.yearText(ev.fromYear)
                        Text(
                            "${state.dataText(ev.titleZh, ev.titleEn.ifBlank { null })}（$span · ${ev.region.labelZh}）",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (ev.summaryZh.isNotBlank()) {
                            Text(
                                state.dataText(ev.summaryZh, ev.summaryEn.ifBlank { null }),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (ev.contrastZh.isNotBlank()) {
                            Text(
                                state.text("中西反差：${ev.contrastZh}"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            expanded = false
                            state.openAiGuide(
                                context = GuideContext(year = year, entityLabel = primary.titleZh),
                                initialQuestion = "对比公元 $year 年前后中国与同期世界「${primary.titleZh}」的发展格局",
                            )
                        },
                    ) {
                        Text(state.text("用 AI 深度对比同期世界"))
                    }
                }
            }
        }
    }
}
