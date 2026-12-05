package app.yuji.atlas.ui.components

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

/**
 * 「复制链接」：把用户此刻看到的那一屏变成一条能转给别人的深链。
 *
 * 批次 H7 先长在长按卡上（`?probe=经度,纬度&year=`），批次 H8 城市卡也要（`?year=&place=`）。
 * 两处要做的**动作**是同一件：写剪贴板 → 文案变「已复制」→ 1.6s 后复原。差异只有「复制什么」，
 * 所以链接由调用方拼，这里只认一个 `() -> String`。若不抽出来，两处各写一遍迟早会分叉：
 * 一处 1.6s 一处 2s，或者一处敢承诺「已经分享到别人手里了」而另一处不敢——同一个动作
 * 两种口径，比没有更糟。
 *
 * 为什么不给更踏实的回执（Toast / Snackbar）：剪贴板是平台对象，写进去没有回执可等。
 * 能诚实承诺的只有「我把它放进了剪贴板」，所以文案只用「已复制」，并且**自己**复原——
 * 不写成常驻状态，因为常驻会被读成「这条链接已经在别人手里了」。
 *
 * [resetKey] 是「换了一处地方」的标识：卡片与抽屉都会复用组合，若不复位，换到另一座城
 * 仍显示上一座城的「已复制」，等于告诉用户「这地方你已经复制过了」。
 */
@Composable
fun CopyLinkText(
    link: () -> String,
    resetKey: Any?,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(resetKey) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        kotlinx.coroutines.delay(1600)
        copied = false
    }
    Text(
        text = if (copied) "已复制" else "复制链接",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .clickable {
                clipboard.setText(AnnotatedString(link()))
                copied = true
            }
            // 热区往外扩一圈：卡上这一行只有 11sp，按文字宽度点很难中
            .padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
    )
}

/**
 * 「分享」：把同一条深链交给系统分享面板。
 *
 * 与 [CopyLinkText] 同源但不同出口：复制是把链接放进剪贴板（本机），分享是把它递给
 * 另一个应用（跨应用）。两者都用调用方拼好的链接，避免「复制的是 A、分享的是 B」。
 * 不做「已分享」回执——系统面板的取消/完成由系统自己反馈，这里编一个只会撒谎。
 */
@Composable
fun ShareLink(
    link: () -> String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "分享",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .clickable { app.yuji.atlas.ui.share.platformShare(link()) }
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
