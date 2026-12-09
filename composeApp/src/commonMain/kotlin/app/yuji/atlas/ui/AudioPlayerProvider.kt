package app.yuji.atlas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.yuji.atlas.core.media.AudioStore
import app.yuji.atlas.model.GuqinTrack
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayerState
import io.github.kdroidfilter.composemediaplayer.audio.ComposeAudioPlayerLiveState
import io.github.kdroidfilter.composemediaplayer.audio.rememberAudioPlayerLiveState

/**
 * review P1-7：播放器提升到 App 作用域，切页签不 release（古琴配乐持续）。
 * 用 CompositionLocal 在 AtlasApp 顶层创建一次，AudioScreen 只消费，不再自己 remember。
 *
 * 注：真正的系统后台播放（MediaSession/锁屏控制）无现成 KMP 库且成本高，
 * 已如实登记偏差台账 D5；本改动解决的是「切页签即停」这个用户可感的断裂。
 */
class AudioState(initialLive: ComposeAudioPlayerLiveState) {
    // UX H5：可观察状态，切页签写入 current 后所有读取处自动重组
    var current: GuqinTrack? by mutableStateOf(null)
    var error: String? by mutableStateOf(null)
    // 库的 rememberAudioPlayerLiveState() 每次重组返回全新的「快照数据类」（里面的
    // state/position/duration 是从库内部 MutableState 读出来的值），所以这里必须用
    // MutableState 承载快照：只写普通 var 的话，库内部状态变化只会让 ProvideAudioState
    // 重组，读 live 的页面永远不会被通知 —— 真机表现是点了播放、声音出来了，但进度
    // 停在 0:00、按钮仍是「播放」。
    var live: ComposeAudioPlayerLiveState by mutableStateOf(initialLive)
        private set

    /** 把最新快照发布给界面；值没变就不写，避免每帧无谓重组。 */
    fun publish(next: ComposeAudioPlayerLiveState) {
        if (next != live) live = next
    }

    val isPlaying: Boolean get() = live.state == AudioPlayerState.PLAYING
    val isBuffering: Boolean get() = live.state == AudioPlayerState.BUFFERING

    /** 统一点播链路（内置音频落盘 + 播放），供完整古琴页、平板曲目栏与全局悬浮微播条共用。 */
    suspend fun playTrack(track: GuqinTrack) {
        current = track
        error = null
        val name = AudioStore.fileName(track.mp3)
        runCatching { AudioStore.ensure(name) }
            .onSuccess { uri ->
                runCatching { live.player.play(uri) }
                    .onFailure { error = "播放失败：${it.message ?: "未知错误"}" }
            }.onFailure {
                error = "音频不可用：${it.message ?: "未知错误"}"
            }
    }
}

val LocalAudioState = compositionLocalOf<AudioState> {
    error("LocalAudioState 必须在 AtlasApp 的 ProvideAudioState 内使用")
}

@Composable
fun ProvideAudioState(content: @Composable () -> Unit) {
    val live = rememberAudioPlayerLiveState()
    // 关键修复：remember() 无 key → AudioState 整个 App 生命周期内唯一，
    // 不会因为 live 对象每次重组变化而被重建（真机实测：点曲目后标题仍「选中一曲开始」的根因）。
    val state = remember { AudioState(live) }
    // 组合期写 MutableState 会告警，放到 SideEffect 里提交（下一帧界面就读到新快照）。
    SideEffect { state.publish(live) }
    CompositionLocalProvider(LocalAudioState provides state) {
        content()
    }
}
