package app.yuji.atlas.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music2
import com.composables.icons.lucide.Pause
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.SkipBack
import com.composables.icons.lucide.SkipForward
import com.composables.icons.lucide.X
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.LocalAudioState
import app.yuji.atlas.ui.text.Text
import kotlinx.coroutines.delay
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
 * 宣纸小页签胶囊（原型 `.sub-tabs`）：纸深底、内衬 3dp，选中项回到宣纸面。
 * 手机探索页与平板探索工作台共用，替代 Material 的 PrimaryTabRow。
 */
@Composable
fun PaperSubTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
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
            if (isPlaying) {
                GuqinWaveBars(modifier = Modifier.size(width = 18.dp, height = 16.dp))
            } else {
                Icon(
                    Lucide.Music2,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = current?.zh ?: state.text("古琴雅乐"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val audioError = audio.error
                val statusLabel = when {
                    audioError != null -> audioError
                    isBuffering -> state.text("正在加载…")
                    isPlaying -> state.text("伴读中 · 点击右侧切曲")
                    else -> state.text("公版古琴 · 点播放伴读")
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (audioError != null) MaterialTheme.colorScheme.error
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
                    } else {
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

/** 播放中三竖条波形指示（仅在 playing=true 时组合，静止态零重绘）。 */
@Composable
private fun GuqinWaveBars(modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "guqinWave")
    val h1 by inf.animateFloat(
        initialValue = 0.28f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "b1",
    )
    val h2 by inf.animateFloat(
        initialValue = 0.95f, targetValue = 0.30f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "b2",
    )
    val h3 by inf.animateFloat(
        initialValue = 0.40f, targetValue = 0.90f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "b3",
    )
    val color = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(h1, h2, h3).forEach { frac ->
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight(frac)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

/**
 * 行迹沙盘底部专属推演条（对齐原型 sandbox-dock）：
 * 当人物行迹或事件推演激活时替代常规时间轴，提供上一站 / 播放 / 下一站 / 退出沙盘。
 */
@Composable
fun SandboxDock(
    state: AppState,
    modifier: Modifier = Modifier,
) {
    val eventStory = state.eventJourney.story()
    val personJourney = if (eventStory == null) state.journey.current() else null
    if (eventStory == null && personJourney == null) return

    val isEvent = eventStory != null
    val isPlaying = if (isEvent) state.eventJourney.isPlaying else state.journey.isPlaying
    val idx = if (isEvent) state.eventJourney.index() else state.journey.index()
    val total = if (isEvent) state.eventJourney.size() else state.journey.size()
    val hasPrev = if (isEvent) state.eventJourney.hasPrev() else state.journey.hasPrev()
    val hasNext = if (isEvent) state.eventJourney.hasNext() else state.journey.hasNext()

    // 自动播放推进并联动年份与地图聚焦
    LaunchedEffect(isEvent, isPlaying, idx) {
        if (!isPlaying) return@LaunchedEffect
        delay(2200)
        if (isEvent) {
            if (state.eventJourney.autoAdvance()) {
                state.eventJourney.currentStop()?.let {
                    state.timeline.seek(it.year)
                    state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                }
            }
        } else {
            if (state.journey.autoAdvance()) {
                state.journey.currentStop()?.let {
                    state.timeline.seek(it.year)
                    state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                }
            }
        }
    }

    val title = if (isEvent) {
        eventStory.zh
    } else {
        personJourney?.titleZh?.ifBlank { personJourney.shortZh }.orEmpty()
    }
    // 原型沙盘条：站点标题行（年份 · 标题 · [阵营]）+ 一段说明，再是上一站/下一站。
    val eventStop = if (isEvent) state.eventJourney.currentStop() else null
    val eventCamp = eventStop?.let { st ->
        val label = state.eventJourney.camps().firstOrNull { it.key == st.camp }?.zh
        label?.takeIf { it.isNotBlank() } ?: st.camp
    }
    val stopTitle = if (isEvent) {
        listOfNotNull(
            eventStop?.year?.let { state.yearText(it) },
            eventStop?.titleZh?.takeIf { it.isNotBlank() }
                ?: eventStop?.ancientZh?.ifBlank { eventStop.modernZh }?.takeIf { it.isNotBlank() },
            eventCamp?.takeIf { it.isNotBlank() }?.let { "[$it]" },
        ).joinToString(" · ")
    } else {
        val st = state.journey.currentStop()
        listOfNotNull(
            st?.year?.let { state.yearText(it) },
            st?.ancientZh?.ifBlank { st.modernZh }?.takeIf { it.isNotBlank() },
            st?.titleZh?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }

    PaperIsland(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        borderHighlighted = true,
        elevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = state.text(title.ifBlank { "行迹沙盘" }),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (total > 0) {
                        Text(
                            text = "${idx + 1}/$total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        if (isEvent) state.eventJourney.clear() else state.journey.clear()
                        state.resetTimelineRange()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(state.text("退出沙盘"), style = MaterialTheme.typography.labelMedium)
                }
            }

            if (isEvent) {
                Text(
                    text = stopTitle.ifBlank { state.text("沙盘推演") },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                eventStop?.descZh?.takeIf { it.isNotBlank() }?.let {
                    AnnotatedNarrativeText(
                        state = state,
                        text = it,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        dynastyKey = eventStory.dynastyKey,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = {
                        if (isEvent) {
                            state.eventJourney.prev()?.let {
                                state.timeline.seek(it.year)
                                state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                            }
                        } else {
                            state.journey.prev()?.let {
                                state.timeline.seek(it.year)
                                state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                            }
                        }
                    },
                    enabled = hasPrev,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Lucide.SkipBack, contentDescription = state.text("上一站"), modifier = Modifier.size(16.dp))
                }
                FilledIconButton(
                    onClick = {
                        val wasAtEnd = !isPlaying && !hasNext
                        if (isEvent) {
                            state.eventJourney.togglePlaying()
                            if (wasAtEnd) {
                                state.eventJourney.currentStop()?.let {
                                    state.timeline.seek(it.year)
                                    state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                                }
                            }
                        } else {
                            state.journey.togglePlaying()
                            if (wasAtEnd) {
                                state.journey.currentStop()?.let {
                                    state.timeline.seek(it.year)
                                    state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                                }
                            }
                        }
                    },
                    modifier = Modifier.size(36.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        if (isPlaying) Lucide.Pause else Lucide.Play,
                        contentDescription = state.text(if (isPlaying) "暂停" else "播放"),
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(
                    onClick = {
                        if (isEvent) {
                            state.eventJourney.next()?.let {
                                state.timeline.seek(it.year)
                                state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                            }
                        } else {
                            state.journey.next()?.let {
                                state.timeline.seek(it.year)
                                state.focusMapOnCoord(it.coord, minZoom = 2.0f)
                            }
                        }
                    },
                    enabled = hasNext,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Lucide.SkipForward, contentDescription = state.text("下一站"), modifier = Modifier.size(16.dp))
                }
                if (!isEvent) {
                    Text(
                        text = stopTitle.ifBlank { state.text("点击播放逐步推演行迹") },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
