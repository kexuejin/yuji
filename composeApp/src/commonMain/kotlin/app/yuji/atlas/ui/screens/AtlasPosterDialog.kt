package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yuji.atlas.generated.resources.Res
import app.yuji.atlas.generated.resources.relief_warped
import app.yuji.atlas.map.PosterAspect
import app.yuji.atlas.map.PosterMapInput
import app.yuji.atlas.map.PosterMode
import app.yuji.atlas.map.buildAtlasPosterSpec
import app.yuji.atlas.map.buildMarkers
import app.yuji.atlas.map.posterShareCaption
import app.yuji.atlas.map.renderAtlasPoster
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.share.encodeImageBitmapToPng
import app.yuji.atlas.ui.share.platformShare
import app.yuji.atlas.ui.share.platformShareImage
import app.yuji.atlas.ui.text.Text
import com.composables.icons.lucide.Link2
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.X
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.imageResource

/**
 * 「当前朝代 / 行迹舆图海报」预览与导出弹窗：
 * - 自动识别当前视图（朝代舆图 / 人物行迹 / 多人并看 / 事件沙盘），附朱砂年份方印与出处署名；
 * - 支持切换竖版 3:4 / 横版 4:3、宣纸 / 古墨主题以及是否叠加地标；
 * - 一键生成 PNG 并移交系统分享面板，或仅分享 `yuji://` 深链。
 */
@Composable
fun AtlasPosterDialog(
    state: AppState,
    onDismiss: () -> Unit,
) {
    val year = state.timeline.year()
    val snapState = rememberMapSnapshotState(state, includeGhost = false)
    val snapshot = snapState.snapshot
    val highlightedPolity = rememberHighlightedPolity(state, snapshot)
    val markers = remember(year, state.packRevision) { buildMarkers(state.repo, year) }
    val relief: ImageBitmap? = if (state.mapLayers.relief) imageResource(Res.drawable.relief_warped) else null
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val initialDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var aspect by remember { mutableStateOf(PosterAspect.Portrait3x4) }
    var darkTheme by remember { mutableStateOf(initialDark) }
    var showMarkers by remember { mutableStateOf(state.mapLayers.markers) }
    var renderedBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val spec = remember(
        year,
        snapshot,
        state.sheet,
        state.selection,
        state.journey.current(),
        state.journey.index(),
        state.multiPersons,
        state.multiJourney.index(),
        state.eventJourney.story(),
        state.eventJourney.index(),
        state.locale,
    ) {
        buildAtlasPosterSpec(state, snapshot)
    }

    val isMulti = state.sheet is Sheet.MultiJourney || state.selection is Selection.MultiJourney
    val mapInput = remember(
        snapshot,
        relief,
        markers,
        state.mapLayers,
        state.hydro,
        state.corridors,
        highlightedPolity,
        isMulti,
        state.journey.index(),
        state.multiJourney.index(),
        state.eventJourney.index(),
        state.mapCamera.zoom,
        state.mapCamera.panX,
        state.mapCamera.panY,
    ) {
        PosterMapInput(
            snapshot = snapshot,
            relief = relief,
            markers = markers,
            layers = state.mapLayers,
            hydro = state.hydro,
            corridors = state.corridors,
            highlightedPolity = highlightedPolity,
            journeyStops = if (isMulti) emptyList() else state.journey.allStops(),
            activeStopIndex = if (isMulti) -1 else state.journey.index(),
            journeyTracks = if (isMulti) state.multiJourney.tracks() else emptyList(),
            journeySteps = if (isMulti) state.multiJourney.steps() else emptyList(),
            activeJourneyStep = if (isMulti) state.multiJourney.index() else -1,
            eventStops = state.eventJourney.stops(),
            eventCamps = state.eventJourney.camps(),
            activeEventStop = state.eventJourney.index(),
            camera = state.mapCamera,
        )
    }

    LaunchedEffect(spec, mapInput, aspect, darkTheme, showMarkers) {
        rendering = true
        statusNotice = null
        val bitmap = withContext(Dispatchers.Default) {
            renderAtlasPoster(
                spec = spec,
                mapInput = mapInput,
                aspect = aspect,
                darkTheme = darkTheme,
                showMarkers = showMarkers,
                textMeasurer = textMeasurer,
                density = density,
            )
        }
        renderedBitmap = bitmap
        rendering = false
    }

    val modeBadge = when (spec.mode) {
        PosterMode.DYNASTY -> state.text("朝代舆图")
        PosterMode.PERSON_JOURNEY -> state.text("人物行迹")
        PosterMode.MULTI_JOURNEY -> state.text("多人并看")
        PosterMode.EVENT_STORY -> state.text("事件沙盘")
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = 780.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = state.text("舆图海报"),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "$modeBadge · ${spec.title}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Lucide.X,
                            contentDescription = state.text("关闭海报预览"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 风格与画幅选项
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PosterAspect.entries.forEach { option ->
                        FilterChip(
                            selected = aspect == option,
                            onClick = { aspect = option },
                            label = { Text(state.text(option.labelZh), style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                    FilterChip(
                        selected = !darkTheme,
                        onClick = { darkTheme = false },
                        label = { Text(state.text("宣纸"), style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = darkTheme,
                        onClick = { darkTheme = true },
                        label = { Text(state.text("古墨"), style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = showMarkers,
                        onClick = { showMarkers = !showMarkers },
                        label = { Text(state.text("显示地标"), style = MaterialTheme.typography.labelSmall) },
                    )
                }

                // 海报实时预览画幅
                val previewRatio = aspect.width.toFloat() / aspect.height.toFloat()
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = renderedBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = state.text("当前舆图海报预览"),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(previewRatio)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(previewRatio)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                            )
                        }
                        if (rendering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                            )
                        }
                    }
                }

                statusNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            val bmp = renderedBitmap ?: return@Button
                            exporting = true
                            statusNotice = null
                            scope.launch {
                                val ok = withContext(Dispatchers.Default) {
                                    val png = encodeImageBitmapToPng(bmp) ?: return@withContext false
                                    platformShareImage(png, spec.fileName, posterShareCaption(spec))
                                }
                                exporting = false
                                statusNotice = if (ok) {
                                    state.text("已生成海报并调起系统分享")
                                } else {
                                    state.text("海报编码或分享失败，请重试")
                                }
                            }
                        },
                        enabled = renderedBitmap != null && !rendering && !exporting,
                        modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                    ) {
                        Icon(Lucide.Share2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (exporting) state.text("正在生成…") else state.text("分享海报图片"))
                    }

                    OutlinedButton(
                        onClick = {
                            platformShare(spec.deepLink)
                            statusNotice = state.text("已调起深链分享")
                        },
                        modifier = Modifier.heightIn(min = 46.dp),
                    ) {
                        Icon(Lucide.Link2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(state.text("仅分享深链"))
                    }
                }
            }
        }
    }
}
