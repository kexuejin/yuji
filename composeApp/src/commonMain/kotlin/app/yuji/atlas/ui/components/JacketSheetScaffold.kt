package app.yuji.atlas.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState

/**
 * 书衣年谱 · 二级页统一外框（册页）。
 *
 * 手机抽屉里的每个详情 = 一页线装册页：右侧回字框包住原有详情内容，
 * 左侧保留一条窄编年带当「时间锚」——点它跳年，背后的疆域实时重绘，
 * 让「二级页也有时间」这个设计意图在真机上成立（不是贴图）。
 *
 * 单一包裹点（MainShell.SheetContent），无需逐个改 6 类详情内部——
 * 既覆盖全部二级页，又不破坏既有 49 条功能门禁与错误/空态出路。
 *
 * 高度由详情内容决定（不写死 dp，避免裁掉人物行迹的长列表）；
 * 编年带给最小高度，让短详情（如事件）也有一段可见的时间锚。
 *
 * [bandHeight] 默认为整页高度的编年带；批次 H3 的「城市回执」条只占一条，
 * 240dp 的带子会把回执条顶成四成屏高、下面空一片纸——那里收到 132dp，
 * 回执条才真的是「一条」，版图也才真的露得出来。
 */
@Composable
fun JacketSheetScaffold(
    state: AppState,
    modifier: Modifier = Modifier,
    bandHeight: Dp = 240.dp,
    content: @Composable () -> Unit,
) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp)) {
        ChronicleBand(
            timeline = state.timeline,
            yearRange = state.repo.yearRange(),
            modifier = Modifier.height(bandHeight).padding(vertical = 2.dp),
            compact = true,
            width = 22.dp,
        )
        Box(Modifier.weight(1f).padding(start = 6.dp)) {
            JacketFrame(content = content)
        }
    }
}
