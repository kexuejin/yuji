package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuji.atlas.engine.FoldPanel
import app.yuji.atlas.engine.JourneyStep
import app.yuji.atlas.engine.JourneyTrack
import app.yuji.atlas.map.AtlasMapView
import app.yuji.atlas.map.MapCameraState
import app.yuji.atlas.map.MapLayers
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 并看折带：把一条长路线折成 1–2 条条带，每条按**自己那一段**的宽高比开窗。
 *
 * 为什么单条不够：竖屏整屏视口 0.45:1，而「碎叶城→扬州」是 3.32:1。等比投影下「全览整条路线」
 * 只要 8.9dp/°，一条 393dp 宽的带子只剩 118dp 高，站点糊成一根线。折成两折后每折只覆盖一半
 * 经度，同样的宽度下比例尺翻倍（实测 1.5× / 3.4×），地形与站距才看得出来。
 *
 * 为什么不能整屏铺满（历史结论，别再试）：视口比例一旦接近路线比例，同一份取景既全览、
 * 底图也天然盖满（scale 20 时底图 1900×1200，宽高都超出这条带）；反之必然在上下露纸底。
 *
 * 切分口径与护栏见 `MultiJourneyFolds`：按「无站点的经度空档」切，不是等宽对折。
 */
@Composable
fun JourneyBands(
    state: AppState,
    tracks: List<JourneyTrack>,
    steps: List<JourneyStep>,
    activeStep: Int,
    /**
     * 调用方实测的可用高度（dp）。折带会不会启用由它决定：两折自然高必须 ≤ 68% × 它。
     * 传 0 或无限（不限高测量）时退回按屏宽估算。
     */
    viewportHeightDp: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val multi = state.multiJourney
    val year = state.timeline.year()
    // 两折共用同一张底图快照：拆开各解压一次会白白多一次 IO（repo 有 LRU，但 produceState 会重跑）
    val snapshot by produceState<Snapshot?>(initialValue = null, year) {
        value = state.timeline.currentSnapshot()?.let { state.repo.loadSnapshot(it.name).getOrNull() }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wDp = maxWidth.value
        // 屏高未知时按竖屏手机常见比例估（393×852 ≈ 2.17 倍宽）。护栏只需要"装不装得下"，
        // 不是排版值；估小了会退化成单带，估大了会切掉半条带——所以调用方能给就一定要给。
        val hDp = if (viewportHeightDp > 0f) viewportHeightDp else wDp * 2.17f
        val panels = remember(tracks, wDp, hDp) { multi.folds(wDp, hDp) }

        if (panels.size <= 1) {
            JourneyBand(
                snapshot = snapshot,
                year = year,
                tracks = tracks,
                steps = steps,
                activeStep = activeStep,
                bbox = panels.firstOrNull()?.bbox ?: multi.bbox(),
                badge = 0,
                rangeLabel = "",
                dimmed = false,
                modifier = Modifier.fillMaxWidth(),
            )
            return@BoxWithConstraints
        }

        Column(Modifier.fillMaxWidth()) {
            panels.forEachIndexed { i, panel ->
                if (i > 0) FoldCrease()
                val subTracks = remember(tracks, panel) { multi.tracksIn(panel) }
                // 折内下标：AtlasMapView 的 activeJourneyStep 是 steps 列表下标，传全局序号会错位
                val activeInPanel = remember(panel, activeStep) { multi.activeIndexIn(panel) }
                JourneyBand(
                    snapshot = snapshot,
                    year = year,
                    tracks = subTracks,
                    steps = multi.stepsIn(panel),
                    activeStep = activeInPanel,
                    bbox = panel.bbox,
                    badge = i + 1,
                    // 末折上界是 Double.MAX_VALUE，标签只能取真实站点包围盒
                    rangeLabel = "${fmtLon(panel.bbox.getOrElse(0) { 0.0 })}–${fmtLon(panel.bbox.getOrElse(2) { 0.0 })}E",
                    dimmed = activeStep >= 0 && activeInPanel < 0,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 一条折带：按 bbox 定高、独立相机。
 *
 * 相机必须各自独立——两折的取景范围不同，共用一份 MapCameraState 会让后渲染的那折把前一折
 * 的视野覆盖掉（表现为两折显示同一片地，另一片空白）。
 */
@Composable
private fun JourneyBand(
    snapshot: Snapshot?,
    year: Int,
    tracks: List<JourneyTrack>,
    steps: List<JourneyStep>,
    activeStep: Int,
    bbox: List<Double>,
    badge: Int,
    rangeLabel: String,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    // 路线比例：经纬包围盒的宽高比。夹在 [0.9, 6]——低于 0.9 会让带子比底图还高（底图盖不满，
    // 又露纸底）；高于 6 会压成一条几乎贴地的线。
    val aspect = remember(bbox) {
        val spanLon = (bbox.getOrElse(2) { 120.0 } - bbox.getOrElse(0) { 75.0 }).coerceAtLeast(2.0)
        val spanLat = (bbox.getOrElse(3) { 42.0 } - bbox.getOrElse(1) { 30.0 }).coerceAtLeast(2.0)
        (spanLon / spanLat).toFloat().coerceIn(0.9f, 6f)
    }
    // 独立相机：折带的缩放/平移不许污染主舆图、也不许污染另一折
    val cam = remember(bbox) { MapCameraState() }
    // 复位按钮不改变布局高度：点一下把相机交还给自动取景，取景逻辑在 AtlasMapView 内部，
    // 所以用递增 token 通知它重跑，而不是在这里复算一份容易漂移的 fit。
    var fitToken by remember(bbox) { mutableIntStateOf(0) }

    Box(modifier.fillMaxWidth().aspectRatio(aspect).alpha(if (dimmed) 0.72f else 1f)) {
        AtlasMapView(
            snapshot = snapshot,
            ghost = null,
            markers = emptyList(),
            onMarkerClick = {},
            showMarkers = false,
            showControls = false,
            journeyTracks = tracks,
            journeySteps = steps,
            activeJourneyStep = activeStep,
            camera = cam,
            fitToken = fitToken,
            year = year,
            // 折带只是行迹底衬：关掉地标与残影，避免百来 dp 的带子上堆满点和字
            layers = MapLayers(relief = true, territory = true, ghost = false, markers = false, labels = false),
            modifier = Modifier.fillMaxSize(),
        )
        if (badge > 0) {
            // 折次与经度范围：两折长得像（同一片纸），没有编号会分不清哪折是西、哪折是东
            Box(
                Modifier.align(Alignment.TopStart).padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    "$badge · $rangeLabel",
                    fontSize = 11.sp,
                    color = if (activeStep >= 0) AtlasColors.Cinnabar else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // 误拖后路线可能整条移出带子；此前只能关掉抽屉重开。只在用户真的动过镜头后出现，
        // 初始取景不摆按钮，既省带内空间，也不改动既有截图基线。
        if (cam.userMoved) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                    .clickable {
                        cam.reset()
                        fitToken++
                    }
                    .semantics { contentDescription = "复位折带视野" }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text("复位", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 折痕：两折之间的那道缝。虚线是「纸折过」的隐喻，不做阴影（设计 token 里没有 elevation）。 */
@Composable
private fun FoldCrease() {
    Box(
        Modifier.fillMaxWidth().height(12.dp).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        DashedRule()
    }
}

/** 1dp 虚线：Canvas 手绘而不是 drawBehind(PathEffect)，避免 commonMain 里多引一个 API。 */
@Composable
private fun DashedRule() {
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        val y = size.height / 2f
        val dash = 5.dp.toPx()
        val gap = 4.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawLine(
                color = Color(0x556B6155),
                start = androidx.compose.ui.geometry.Offset(x, y),
                end = androidx.compose.ui.geometry.Offset((x + dash).coerceAtMost(size.width), y),
                strokeWidth = size.height,
            )
            x += dash + gap
        }
    }
}

private fun fmtLon(v: Double): String {
    val r = (v * 10).toInt() / 10.0
    return r.toString() + "°"
}
