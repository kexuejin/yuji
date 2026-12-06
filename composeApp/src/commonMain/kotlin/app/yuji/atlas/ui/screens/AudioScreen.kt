package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.media.AudioStore
import app.yuji.atlas.model.GuqinTrack
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.LocalAudioState
import app.yuji.atlas.ui.components.JacketFrame
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader
import io.github.kdroidfilter.composemediaplayer.audio.AudioPlayerState
import kotlinx.coroutines.launch

/**
 * 古琴界面：曲目列表 + 播放器（播放/暂停/停止/进度/时长）。
 * 音频不进 git/APK：首次点播时按需下载到外部数据目录（AudioStore），之后直接播本地文件。
 */
@Composable
fun AudioScreen(state: AppState) {
    val tracks = state.repo.guqin()
    // review P1-7：播放器由 AppState 顶层持有，切页签不停止
    val audio = LocalAudioState.current
    val live = audio.live
    // UX H5：current 与 error 都是共享可观察状态（重组时重新读取），切页签回来仍显示当前曲目
    val current = audio.current
    val error = audio.error
    val scope = rememberCoroutineScope()
    val downloading = audio.downloading
    val playTrack: (GuqinTrack) -> Unit = { t ->
        scope.launch { audio.playTrack(t) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                JacketTabHeader("古琴", "流水知音 · 五曲", "琴")
            }
            if (!state.wideLayout) {
                TextButton(
                    onClick = { state.screen = AtlasScreen.Settings },
                    modifier = Modifier.padding(end = 12.dp),
                ) {
                    Text(state.text("‹ 返回"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(state.text("暂无曲目"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }

        // 播放器区（当前曲目 + 七弦 + 控制）
        //
        // 修两处真机观感问题：①未选曲时「暂停/停止」是 disabled 的 OutlinedButton，
        // 在宣纸底上几乎看不见，像坏掉；②播放器区除一行字和 Slider 没有任何可看的东西。
        // 现在未选曲只留一个「播放；暂停/停止按状态出现，并加一条七弦做当前曲目的可视化。
        val activeIdx = tracks.indexOfFirst { it.mp3 == current?.mp3 }
        val playing = live.state == AudioPlayerState.PLAYING
        // 不用 Material Card：默认容器色是偏冷的 surfaceVariant，铺在宣纸上是一块灰紫；
        // 统一改回字双线框，和寻址页/详情页同一套册页外观。
        JacketFrame(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GuqinStrings(activeIndex = activeIdx, playing = playing)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            current?.zh ?: "尚未选曲",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            current?.en ?: "点下方曲目开始 · 七弦为记",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (activeIdx >= 0) {
                        Text("${activeIdx + 1} / ${tracks.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (current != null) {
                    val pos = live.position
                    val dur = live.duration
                    Slider(
                        value = if (dur > 0) (pos.coerceIn(0, dur)).toFloat() else 0f,
                        onValueChange = { if (dur > 0) live.player.seekTo(it.toLong()) },
                        valueRange = 0f..(if (dur > 0) dur.toFloat() else 1f),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = dur > 0,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatMs(pos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatMs(dur), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { playTrack(current ?: tracks.first()) },
                    ) {
                        Text(if (playing) "重新播放" else "播放")
                    }
                    // 只有「暂停有语义」和「已在播」时才出现，避免一排看不见的灰按钮
                    if (playing) {
                        OutlinedButton(onClick = { runCatching { live.player.pause() } }) { Text(state.text("暂停")) }
                    }
                    if (live.state != AudioPlayerState.IDLE) {
                        OutlinedButton(onClick = { runCatching { live.player.stop() } }) { Text(state.text("停止")) }
                    }
                }
                if (downloading != null) {
                    Text(state.text("正在下载音频…"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (live.state == AudioPlayerState.BUFFERING) {
                    Text(state.text("正在加载…"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        JacketSectionTitle("曲目", "${tracks.size} 首 · 按需下载")
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(tracks, key = { it.mp3 }) { t ->
                val isCurrent = current?.mp3 == t.mp3
                val idx = tracks.indexOfFirst { it.mp3 == t.mp3 }
                val thisPlaying = isCurrent && live.state == AudioPlayerState.PLAYING
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { playTrack(t) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(
                                if (thisPlaying) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (thisPlaying) "♪" else CN_NUM.getOrElse(idx) { "·" },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (thisPlaying) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.zh, style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface)
                        Text(t.en, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (downloading == AudioStore.fileName(t.mp3)) {
                        Text(state.text("下载中…"), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    } else if (isCurrent) {
                        Text(if (thisPlaying) "正在播放" else "已选", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val total = ms / 1000
    val sec = total % 60
    return "${total / 60}:${if (sec < 10) "0" else ""}$sec"
}

private val CN_NUM = listOf("一", "二", "三", "四", "五", "六", "七")

/**
 * 七弦：七根竖线代表琴弦，当前曲目所在弦用朱砂加粗，播放中在弦首点一枚朱砂印。
 *
 * 为什么不是波形/频谱：这里没有音频采样数据，画真实波形是假的；七弦是古琴本身的形制，
 * 属于「签名物件」而不是装饰——它同时承担「现在选的是第几首/在不在放」的信息。
 * 曲目数（5）与弦数（7）不等，用取模映射，弦位只是视觉索引，不宣称对应真实琴弦。
 */
@Composable
private fun GuqinStrings(activeIndex: Int, playing: Boolean) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.04f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(34.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            repeat(7) { i ->
                val active = activeIndex >= 0 && i == activeIndex % 7
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .width(if (active) 1.8.dp else 1.dp)
                            .background(
                                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
                            ),
                    )
                    if (active && playing) {
                        Box(
                            Modifier
                                .padding(top = 2.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}
