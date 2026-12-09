package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.FollowUpIntent
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.model.*
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.theme.AtlasColors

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

    // 原型 .arc-item：四段纵向全列，徽标按阶段着色（兴起玉/鼎盛金/转折朱砂/衰落墨灰），
    // 不再用 FilterChip 只显示一段。
    JacketFrame(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JacketSectionTitle(state.text("兴衰脉络"), state.text("离线精编"), horizontalPadding = 2.dp)
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                stages.forEach { s ->
                    val (badgeBg, badgeFg) = when (s.stage) {
                        ArcStageKind.RISE -> AtlasColors.Jade.copy(alpha = 0.16f) to AtlasColors.Jade
                        ArcStageKind.PEAK -> AtlasColors.Gold.copy(alpha = 0.18f) to AtlasColors.Gold
                        ArcStageKind.TURNING -> AtlasColors.Cinnabar.copy(alpha = 0.14f) to AtlasColors.Cinnabar
                        ArcStageKind.DECLINE -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f) to
                            MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = badgeBg,
                            modifier = Modifier.heightIn(min = 18.dp),
                        ) {
                            Text(
                                state.text(s.stage.labelZh),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeFg,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${state.arcTitle(s)}（${state.spanLine(s.fromYear, s.toYear)}）",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            // 模板串「核心政策：X」无法整句查词表，所以前缀与内容分开本地化。
                            val policy = state.arcPolicy(s)
                            val body = listOfNotNull(
                                policy.takeIf { it.isNotBlank() }
                                    ?.let { state.text("核心政策：") + it },
                                state.arcCause(s).takeIf { it.isNotBlank() },
                            ).joinToString(" ")
                            if (body.isNotBlank()) {
                                AnnotatedNarrativeText(
                                    state = state,
                                    text = body,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    dynastyKey = state.repo.dynastyKeyForYear(s.fromYear).ifBlank { null },
                                )
                            }
                        }
                    }
                }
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
            // 原型 .media-row：横向滑动的卡，不再是一条条纵列。
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(resources) { res ->
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.width(190.dp),
                    ) {
                        Column(
                            Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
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
                                maxLines = 2,
                            )
                            if (res.reasonZh.isNotBlank()) {
                                Text(
                                    state.dataText(res.reasonZh, res.reasonEn.ifBlank { null }),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * M9（WP-28）→ v2.0：常驻「同期世界」对照胶囊。
 * 原型里胶囊始终在底座上（无锚点时也占位），点击打开同期世界抽屉，而不是就地展开。
 */
@Composable
fun WorldSyncCapsule(
    state: AppState,
    year: Int,
    modifier: Modifier = Modifier,
) {
    val events = remember(year, state.packRevision) { state.repo.narrative.worldSyncForYear(year, maxCount = 2) }
    val primary = events.firstOrNull()

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = modifier.clickable { state.openSheet(Sheet.World) },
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
                text = primary?.let { state.dataText(it.titleZh, it.titleEn.ifBlank { null }) }
                    ?: state.text("暂无同期对照"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = state.text("对照 ›"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
