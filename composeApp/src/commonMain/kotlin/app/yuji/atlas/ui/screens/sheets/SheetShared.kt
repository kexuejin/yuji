package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.map.EraOwnership
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.PlaySpeed
import app.yuji.atlas.ui.yearSpanLabel

/**
 * 某一年的「同年片」答案（批次 H2）。
 *
 * [year] 是**答案对应的年份**：渲染前必须拿它和当前年份比对。滑轨/播放一年一跳，
 * 若只存「最近一次查到的行」，拖动过程中会把去年的答案连着今年的年份一起印出来——
 * 那种错看起来完全正常，比空白难查得多。
 *
 * 批次 H4：本文件私有 → 包内可见。长按卡的「历代」也接同年片，两处必须共用同一套
 * 年份戳与「无片 / 失败 / 无载」三态语义，否则同一年份在抽屉和卡片上会有两种口径。
 */
internal data class YearAnswer(
    val year: Int,
    /** null = 这一年载籍里没有疆域片。 */
    val row: EraOwnership?,
    /** 非空 = 读片失败，界面退回「最近一片」并注明。 */
    val error: String? = null,
)

/**
 * 视窗被收窄时的说明条：事件沙盘与人物行迹共用（批次 F3 起人物也收窗）。
 * 收窄一定要说清楚「为什么滑块只剩这一段」并给一条退路——不说的话，用户会以为时间轴坏了。
 */
@Composable
internal fun TimelineFocusNote(state: AppState) {
    state.eventRange?.let { r ->
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                state.text("⏱ 时间视窗聚焦 {0}", yearSpanLabel(r.first, r.last)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { state.releaseEventRange() },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(state.text("恢复全域"), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * 批次 H20：倍速小胶囊（1× / 2× / 4× / 0.5×）。
 *
 * 三个播放器共用 [PlaySpeed] 的一份状态：调过一次，行迹、并看、事件都跟着变。
 * 用 TextButton 而不是开关：这四档是循环的，点一下就换一档，不需要弹菜单。
 */
@Composable
internal fun SpeedChip() {
    TextButton(
        onClick = { PlaySpeed.cycle() },
        modifier = Modifier.heightIn(min = 32.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        Text(PlaySpeed.label(), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun PackProvenanceTag(state: AppState, pack: app.yuji.atlas.core.pack.PackManifest) {
    val prefix = if (pack.kind == app.yuji.atlas.core.pack.PackKind.ERRATA) state.text("纠错包") else state.text("扩展包")
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
    ) {
        Text(
            "$prefix：${pack.title.ifBlank { pack.id }}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

internal fun openGraphEvent(state: AppState, evId: String) {
    state.repo.findEventById(evId)?.let { ev ->
        state.timeline.seek(ev.year)
        state.openSheet(Sheet.Event(ev.id))
    }
}
