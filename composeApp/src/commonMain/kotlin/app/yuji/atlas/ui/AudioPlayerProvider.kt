package app.yuji.atlas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
    var downloading: String? by mutableStateOf(null)
    // 库的 rememberAudioPlayerLiveState() 每次重组返回全新对象（不稳定 key），
    // 不能放进 remember 的 key：否则 AudioState 被重建、current/error 归零。
    // 这里是可变普通引用（不是 MutableState，避免组合期写状态触发额外重组）；
    // 播放状态本身由库内部的 MutableState 驱动，它们变化时 ProvideAudioState 会重组并刷新这里。
    var live: ComposeAudioPlayerLiveState = initialLive

    val isPlaying: Boolean get() = live.state == AudioPlayerState.PLAYING
    val isBuffering: Boolean get() = live.state == AudioPlayerState.BUFFERING

    /** 统一按需下载 + 播放链路，供完整古琴页、平板曲目栏与全局悬浮微播条共用。 */
    suspend fun playTrack(track: GuqinTrack) {
        current = track
        error = null
        val name = AudioStore.fileName(track.mp3)
        downloading = name
        val result = runCatching { AudioStore.ensure(name, track.ogg) }
        downloading = null
        result.onSuccess { uri ->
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
    state.live = live
    CompositionLocalProvider(LocalAudioState provides state) {
        content()
    }
}
