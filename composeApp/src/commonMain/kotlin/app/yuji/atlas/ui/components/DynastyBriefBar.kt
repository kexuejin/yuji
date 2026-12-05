package app.yuji.atlas.ui.components

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState

/**
 * 批次 H19：缩进某一朝时，主屏多一条「都城 + 一句大势」。
 *
 * 位置贴着时间轴（滑轨上方）：它是年份的注解，不是菜单。
 * 全域、或随手捏合出的自由区间都不显示——那时候视线里不止一朝，
 * 写谁的都城都是错的（判据见 [DynastyBrief.slotOfWindow]）。
 *
 * 不做点击跳转：这不是入口而是注解（上游网页版同样只是文字）。
 * 政权档案仍从「事件 → 大事编年 → 本朝政权」进（批次 H12）。
 */
@Composable
fun DynastyBriefBar(state: AppState, modifier: Modifier = Modifier) {
    val global = state.repo.yearRange()
    val slot = DynastyBrief.slotOfWindow(state.timelineRange, global) ?: return
    val brief = DynastyBrief.briefAt(state.repo.briefs(), state.timeline.year()) ?: return
    val name = ChronicleData.dynasties[slot].name
    val seat = DynastyBrief.seatLine(brief)
    val summary = DynastyBrief.summary(brief, sentences = 1)

    Card(
        modifier = modifier.widthIn(max = 360.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (seat != null) {
                    Text(
                        seat,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (summary.isNotEmpty()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
