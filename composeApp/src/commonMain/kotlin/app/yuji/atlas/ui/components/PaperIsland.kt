package app.yuji.atlas.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music2
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.X
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.LocalAudioState
import app.yuji.atlas.ui.text.Text
import kotlinx.coroutines.launch

/**
 * 现代宣纸浮岛容器（v0.4 视觉统一底座）：
 * - 半透宣纸面 + 极细淡墨描边 + 柔和阴影，浅色宣纸与深色墨韵双主题自动适配；
 * - 严格走 MaterialTheme.colorScheme token，禁止硬编码色值。
 */
@Composable
fun PaperIsland(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    alpha: Float = 0.94f,
    elevation: Dp = 4.dp,
    borderHighlighted: Boolean = false,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = alpha),
        border = BorderStroke(
            width = 1.dp,
            color = if (borderHighlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
        ),
        shadowElevation = elevation,
        content = content,
    )
}

/**
 * 二级页轻宣纸卡片：替代厚重的双线黑框，保持宣纸气韵同时提升现代精致度。
 */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
        ),
        shadowElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/**
 * 全局古琴悬浮微播条：读图、探索、查阅沿革时均可随时伴读切曲，不再强制占据一级底栏。
 */
@Composable
fun GuqinMiniBar(
    state: AppState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracks = state.repo.guqin()
    val audio = LocalAudioState.current
    val scope = rememberCoroutineScope()
    val current = audio.current ?: tracks.firstOrNull()
    val isPlaying = audio.isPlaying
    val isDownloading = audio.downloading != null
    val isBuffering = audio.isBuffering

    fun launchPlay(track: app.yuji.atlas.model.GuqinTrack) {
        scope.launch { audio.playTrack(track) }
    }

    PaperIsland(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        borderHighlighted = isPlaying,
        elevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Lucide.Music2,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = current?.zh ?: state.text("古琴雅乐"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusLabel = when {
                    audio.error != null -> audio.error!!
                    isDownloading -> state.text("正在下载音频…")
                    isBuffering -> state.text("正在加载…")
                    isPlaying -> state.text("伴读中 · 点击右侧切曲")
                    else -> state.text("公版古琴 · 点播放伴读")
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (audio.error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = {
                    val target = current ?: return@IconButton
                    if (isPlaying) {
                        runCatching { audio.live.player.pause() }
                    } else if (!isDownloading) {
                        launchPlay(target)
                    }
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    if (isPlaying) Lucide.Pause else Lucide.Play,
                    contentDescription = state.text(if (isPlaying) "暂停" else "播放"),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (tracks.size > 1) {
                IconButton(
                    onClick = {
                        if (isDownloading) return@IconButton
                        val idx = tracks.indexOfFirst { it.mp3 == current?.mp3 }
                        val next = tracks[(idx + 1).mod(tracks.size)]
                        launchPlay(next)
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        Lucide.SkipForward,
                        contentDescription = state.text("下一曲"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    Lucide.X,
                    contentDescription = state.text("收起"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
