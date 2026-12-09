package app.yuji.atlas

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.window.ComposeUIViewController
import app.yuji.atlas.ui.AtlasApp
import app.yuji.atlas.voice.IosSpeaker

/**
 * iOS 外部深链的唯一入口：Swift 的 `.onOpenURL` 把 URL 递进信箱，Compose 侧当状态消费。
 *
 * Android 走 intent（onCreate + onNewIntent 两条路），iOS 没有 intent；这里用
 * MutableState 当信箱：Swift 写入 → 触发重组 → AtlasApp(deepLink) 的 LaunchedEffect 跳转。
 * 冷启（首帧前到达）与热启（已在跑）走同一条路。
 */
object DeepLinkInbox {
    internal val pending = mutableStateOf<String?>(null)
    internal val seq = mutableStateOf(0L)

    /** Swift 调用：`DeepLinkInbox.shared.submit(url: url.absoluteString)`。 */
    fun submit(url: String) {
        pending.value = url
        seq.value++
    }
}

/** iOS 入口：Swift 壳调用 MainViewController() 渲染 Compose UI。 */
fun MainViewController() = ComposeUIViewController {
    val speaker = remember { IosSpeaker() }
    AtlasApp(
        deepLink = DeepLinkInbox.pending.value,
        speaker = speaker,
        deepLinkSeq = DeepLinkInbox.seq.value,
    )
}
