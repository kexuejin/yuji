package app.yuji.atlas.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as UiCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuji.atlas.engine.JourneyStep
import app.yuji.atlas.engine.JourneyTrack
import app.yuji.atlas.generated.resources.Res
import app.yuji.atlas.generated.resources.relief_warped
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.model.StoryCamp
import app.yuji.atlas.model.StoryStop
import app.yuji.atlas.ui.theme.AtlasColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.imageResource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 长按地图的信息（批次B3）：命中地标则带 marker，否则给经纬度。
 * 屏幕坐标用画布局部坐标，调用方按自身原点换算即可。
 */
data class MapLongPress(
    val x: Float,
    val y: Float,
    val marker: MapMarker?,
    val lon: Double,
    val lat: Double,
    val openEra: Boolean = false,
)

/**
 * 自绘古舆图：晕渲底图 + 疆域多边形 + 朱砂残影 + 水系/廊道 + 可点击地标，双指缩放/单指平移。
 * 路径构建与裁剪见 [MapPathGeometry]，离屏底图缓存见 [MapBaseBitmapCache]，
 * 动态叠加层与地名避让见 [MapOverlayDraw]。
 */
@Composable
fun AtlasMapView(
    snapshot: Snapshot?,
    ghost: Snapshot?,
    markers: List<MapMarker>,
    onMarkerClick: (MapMarker) -> Unit,
    selectedId: String? = null,
    modifier: Modifier = Modifier,
    onMapClick: ((lon: Double, lat: Double) -> Unit)? = null,
    showMarkers: Boolean = true,
    journeyStops: List<JourneyStop> = emptyList(),
    activeStopIndex: Int = -1,
    journeyTracks: List<JourneyTrack> = emptyList(),
    journeySteps: List<JourneyStep> = emptyList(),
    activeJourneyStep: Int = -1,
    eventStops: List<StoryStop> = emptyList(),
    eventCamps: List<StoryCamp> = emptyList(),
    activeEventStop: Int = -1,
    camera: MapCameraState? = null,
    year: Int = Int.MIN_VALUE,
    layers: MapLayers = MapLayers(),
    hydro: List<GeoFeature> = emptyList(),
    corridors: List<GeoFeature> = emptyList(),
    chromeObstacles: List<Rect> = emptyList(),
    showControls: Boolean = true,
    showScale: Boolean = true,
    controlsBottom: Dp = 104.dp,
    controlsEnd: Dp = 12.dp,
    fitToken: Int = 0,
    onLongPress: ((MapLongPress) -> Unit)? = null,
    quizPin: Pair<Double, Double>? = null,
    quizTarget: Pair<Double, Double>? = null,
    highlightedPolity: PolityProfile? = null,
) {
    val internalCamera = remember { MapCameraState() }
    val cam = camera ?: internalCamera
    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
    val labelColor = MaterialTheme.colorScheme.onSurface
    val labelStyle = TextStyle(fontSize = 11.sp, color = labelColor)
    val passLabelStyle = TextStyle(fontSize = 10.sp, color = labelColor)

    val paper = MaterialTheme.colorScheme.background
    val darkUi = paper.luminance() < 0.5f
    val zoomRowRect = remember { mutableStateOf<Rect?>(null) }
    val mapOrigin = remember { mutableStateOf(Offset.Zero) }
    val labelObstacles: List<LabelBox> = buildList {
        val o = mapOrigin.value
        fun addRoot(r: Rect?) {
            if (r != null) add(LabelBox(r.left - o.x, r.top - o.y, r.width, r.height))
        }
        chromeObstacles.forEach { addRoot(it) }
        addRoot(zoomRowRect.value)
    }

    val relief: ImageBitmap? = if (layers.relief) imageResource(Res.drawable.relief_warped) else null
    var ghostAlpha by remember(ghost?.name) { mutableFloatStateOf(0.55f) }
    LaunchedEffect(ghost?.name, cam.userMoved) {
        if (cam.userMoved) {
            ghostAlpha = 0f
            return@LaunchedEffect
        }
        ghostAlpha = 0.55f
        for (i in 1..6) {
            delay(200)
            ghostAlpha = 0.55f * (1f - i / 6f)
        }
    }

    BoxWithConstraints(
        modifier.fillMaxSize().onGloballyPositioned { mapOrigin.value = it.positionInRoot() },
    ) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val h = with(density) { maxHeight.toPx() }
        val bbox = snapshot?.bbox?.ifEmpty { null } ?: listOf(58.0, 2.0, 152.0, 62.0)

        val reliefTiles = remember {
            ReliefTileStore(readBytes = { path -> runCatching { Res.readBytes(path) }.getOrNull() })
        }
        LaunchedEffect(reliefTiles) { reliefTiles.ensureIndex() }
        val reliefPlan = remember(
            (cam.zoom * 100f).roundToInt(),
            (cam.panX / 16f).roundToInt(),
            (cam.panY / 16f).roundToInt(),
            w, h, bbox, reliefTiles.index, layers.relief,
        ) {
            if (!layers.relief) null
            else reliefTiles.plan(Viewport(bbox, w, h, cam.zoom, cam.panX, cam.panY), BASE_CACHE_MARGIN)
        }
        val reliefFrame = reliefTiles.frame?.takeIf { it.key == reliefPlan?.key }
        LaunchedEffect(reliefPlan) {
            val plan = reliefPlan ?: return@LaunchedEffect
            delay(80)
            reliefTiles.load(plan)
        }

        val s0Full = minOf(w / 94f, h / 60f)
        val initialZoom = maxOf(w / (94f * s0Full), h / (60f * s0Full)).coerceAtLeast(1f)
        SideEffect {
            if (cam.zoom < 0f) cam.zoom = initialZoom
        }

        val scope = rememberCoroutineScope()
        val finishGhostFade: () -> Unit = { if (ghostAlpha > 0f) ghostAlpha = 0f }
        var cameraJob by remember { mutableStateOf<Job?>(null) }

        val startFling: (Float, Float) -> Unit = { vx, vy ->
            if (hypot(vx, vy) > 120f) {
                cameraJob?.cancel()
                finishGhostFade()
                cameraJob = scope.launch {
                    val decay = splineBasedDecay<Float>(density)
                    val ax = Animatable(cam.panX)
                    val ay = Animatable(cam.panY)
                    launch {
                        ax.animateDecay(vx, decay) {
                            cam.panX = value
                            cam.clampPan(bbox, w, h)
                        }
                    }
                    launch {
                        ay.animateDecay(vy, decay) {
                            cam.panY = value
                            cam.clampPan(bbox, w, h)
                        }
                    }
                }
            }
        }

        val animateZoomBy: (Offset, Float) -> Unit = { focus, factor ->
            cameraJob?.cancel()
            finishGhostFade()
            cameraJob = scope.launch {
                val z0 = cam.zoom
                val pan0X = cam.panX
                val pan0Y = cam.panY
                val target = (z0 * factor).coerceIn(0.5f, 8f)
                val anim = Animatable(z0)
                cam.zoomAnimating = true
                try {
                    anim.animateTo(
                        targetValue = target,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                    ) {
                        val k = value / z0
                        cam.zoom = value
                        cam.panX = pan0X * k + (focus.x - w / 2f) * (1f - k)
                        cam.panY = pan0Y * k + (focus.y - h / 2f) * (1f - k)
                        cam.clampPan(bbox, w, h)
                    }
                } finally {
                    cam.zoomAnimating = false
                }
            }
        }

        val trackSig = journeyTracks.joinToString("|") { it.personKey }
        val eventSig = eventStops.joinToString("|") { "${it.year}:${it.ancientZh}:${it.coord}" }
        LaunchedEffect(trackSig, eventSig, w, h, bbox, fitToken) {
            val pts = if (eventStops.isNotEmpty()) {
                buildList {
                    eventStops.forEach { s ->
                        if (s.coord.size >= 2) add(s.coord[0] to s.coord[1])
                        if (s.fromCoord.size >= 2) add(s.fromCoord[0] to s.fromCoord[1])
                        s.prongs.forEach { p ->
                            if (p.fromCoord.size >= 2) add(p.fromCoord[0] to p.fromCoord[1])
                        }
                    }
                }
            } else {
                journeyTracks.flatMap { t -> t.stops }
                    .mapNotNull { s -> if (s.coord.size >= 2) s.coord[0] to s.coord[1] else null }
            }
            if (pts.size >= 2) {
                val fit = fitToBbox(
                    world = bbox,
                    target = listOf(
                        pts.minOf { it.first }, pts.minOf { it.second },
                        pts.maxOf { it.first }, pts.maxOf { it.second },
                    ),
                    w = w, h = h,
                )
                cam.zoom = fit.zoom
                cam.panX = fit.panX
                cam.panY = fit.panY
                cam.clampPan(bbox, w, h)
                cam.clearUserMoved()
            }
        }

        LaunchedEffect(cam.focusRequest, w, h, bbox) {
            val req = cam.focusRequest ?: return@LaunchedEffect
            if (w <= 0f || h <= 0f) return@LaunchedEffect
            cam.clearFocusRequest()
            cameraJob?.cancel()
            finishGhostFade()
            val z0 = cam.zoom.coerceAtLeast(initialZoom)
            val targetZoom = maxOf(z0, req.minZoom)
            val fit = centerOnPoint(bbox, req.lon, req.lat, targetZoom, w, h)
            val px0 = cam.panX
            val py0 = cam.panY
            val anim = Animatable(0f)
            cam.zoomAnimating = abs(fit.zoom - z0) > 0.05f
            try {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                ) {
                    cam.zoom = z0 + (fit.zoom - z0) * value
                    cam.panX = px0 + (fit.panX - px0) * value
                    cam.panY = py0 + (fit.panY - py0) * value
                }
                cam.clampPan(bbox, w, h)
                cam.markUserMoved()
            } finally {
                cam.zoomAnimating = false
            }
        }

        val vp = Viewport(bbox, w, h, cam.zoom, cam.panX, cam.panY)
        val zoomBucket = when {
            cam.zoom < 1.6f -> 1f
            cam.zoom < 3.2f -> 2f
            cam.zoom < 6.4f -> 4f
            else -> 8f
        }
        val territoryGroups = remember(snapshot, w, h, bbox, zoomBucket) {
            RegionLayer.polities(snapshot)
                .groupBy {
                    Triple(it.properties.tint, it.properties.role == "main", it.properties.role == "neighbor")
                }
                .map { (key, fs) ->
                    val paths = buildBasePaths(fs, w, h, bbox, simplifyTol = 0.2f / zoomBucket)
                    TerritoryGroup(
                        color = parseTint(key.first) ?: AtlasColors.Jade,
                        isMain = key.second,
                        isNeighbor = key.third,
                        paths = paths,
                        bounds = paths.map { it.getBounds() },
                    )
                }
                .sortedWith(compareBy({ if (it.isNeighbor) 0 else 1 }, { if (it.isMain) 1 else 0 }))
        }
        val currentSigs = remember(snapshot) {
            RegionLayer.polities(snapshot).mapNotNull { it.geometry?.ringSignature() }.toSet()
        }
        val highlightedPolityFeatures = remember(snapshot, highlightedPolity?.key) {
            RegionLayer.matchingPolities(snapshot, highlightedPolity)
        }
        val highlightedPolityPaths = remember(snapshot, highlightedPolity?.key, w, h, bbox, zoomBucket) {
            if (highlightedPolityFeatures.isEmpty()) emptyList<Path>() to null
            else buildPathSet(highlightedPolityFeatures, w, h, bbox, 0.2f / zoomBucket, close = true, merge = false)
        }
        val ghostPaths = remember(ghost, snapshot, w, h, bbox, zoomBucket) {
            val g = ghost ?: return@remember emptyList<Path>() to null
            val changed = RegionLayer.polities(g).filter { ft ->
                val sig = ft.geometry?.ringSignature()
                sig != null && sig !in currentSigs
            }
            buildPathSet(changed, w, h, bbox, 0.2f / zoomBucket, close = true, merge = zoomBucket < 2f)
        }
        val mergeForZoom = zoomBucket < 2f
        val lakePathsByAlpha = remember(hydro, year, w, h, bbox, zoomBucket) {
            hydro.asSequence()
                .filter { f ->
                    (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                        (f.geometry?.type?.contains("Polygon") == true)
                }
                .groupBy { lakeFillAlpha(it.properties.rank) }
                .map { (alpha, fs) ->
                    alpha to buildPathSet(fs, w, h, bbox, 0.2f / zoomBucket, close = true, merge = mergeForZoom)
                }
                .sortedBy { it.first }
        }
        val riverPathsByWidth = remember(hydro, year, w, h, bbox, zoomBucket) {
            hydro.asSequence()
                .filter { f ->
                    (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                        (f.geometry?.type?.contains("Polygon") != true)
                }
                .groupBy { riverWidth(it.properties.rank) }
                .map { (width, fs) ->
                    width to buildPathSet(fs, w, h, bbox, 0.2f / zoomBucket, close = false, merge = mergeForZoom)
                }
                .sortedBy { it.first }
        }
        val corridorPaths = remember(corridors, year, w, h, bbox, zoomBucket) {
            buildPathSet(
                corridors.filter { year == Int.MIN_VALUE || visibleInYear(it, year) },
                w, h, bbox, 0.2f / zoomBucket, close = false, merge = mergeForZoom,
            )
        }
        val regionPaths = remember(snapshot, w, h, bbox, zoomBucket) {
            buildPathSet(RegionLayer.regions(snapshot), w, h, bbox, 0.2f / zoomBucket, close = true, merge = mergeForZoom)
        }
        val polityClipPath = remember(snapshot, w, h, bbox, territoryGroups) {
            // 政区界线绝不裁进邻邦（neighbor）的近透明占位面，否则自绘道界会穿出河西/塞北落到荒漠里；
            // 若当前政区全部来自单朝自绘几何包（如 tang-dao），进一步只裁切到主角政权（如唐），不越入吐蕃/南诏。
            val nonNeighbor = territoryGroups.filterNot { it.isNeighbor }
            val clipGroups = if (RegionLayer.usesOwnRegionGeometry(snapshot)) {
                nonNeighbor.filter { it.isMain }.ifEmpty { nonNeighbor }
            } else {
                nonNeighbor
            }
            val paths = clipGroups.flatMap { it.paths }
            if (paths.isEmpty()) null else Path().apply {
                fillType = PathFillType.NonZero
                for (p in paths) addPath(p)
            }
        }

        var baseCache by remember { mutableStateOf<BaseMapCache?>(null) }
        val snapshotFeatureSig = remember(snapshot) {
            val fs = snapshot?.features
            "${fs?.size ?: 0}:${RegionLayer.regions(snapshot).size}:${RegionLayer.usesOwnRegionGeometry(snapshot)}"
        }
        val baseCacheKey = remember(
            snapshot?.name, snapshotFeatureSig, w, h, bbox, darkUi, layers.relief,
            layers.territory, layers.regions, layers.hydro, layers.corridors, relief, zoomBucket,
            reliefFrame?.key,
        ) {
            "${snapshot?.name}|$snapshotFeatureSig|$w|$h|$bbox|$darkUi|$relief|${layers.relief}|" +
                "${layers.territory}|${layers.regions}|${layers.hydro}|${layers.corridors}|$zoomBucket|" +
                "${reliefFrame?.key ?: "-"}"
        }
        val cacheDensity = density
        LaunchedEffect(baseCacheKey, snapshot) {
            if (snapshot == null || w <= 0f || h <= 0f) {
                baseCache = null
                return@LaunchedEffect
            }
            val margin = BASE_CACHE_MARGIN
            val bmpW = (w + margin * 2f).toInt().coerceAtLeast(1)
            val bmpH = (h + margin * 2f).toInt().coerceAtLeast(1)
            if (bmpW.toLong() * bmpH.toLong() > MAX_BASE_CACHE_PIXELS) {
                baseCache = null
                return@LaunchedEffect
            }
            snapshotFlow {
                val c = baseCache
                val drifted = c == null || c.key != baseCacheKey ||
                    abs(cam.panX - c.panX) > margin * 0.7f ||
                    abs(cam.panY - c.panY) > margin * 0.7f ||
                    (!cam.zoomAnimating && abs(cam.zoom / c.zoom - 1f) > 0.20f)
                if (drifted) Triple(cam.zoom, cam.panX, cam.panY) else null
            }
                .distinctUntilChanged()
                .collectLatest { target ->
                    val (z0, px0, py0) = target ?: return@collectLatest
                    delay(60)
                    val bitmap = withContext(Dispatchers.Default) {
                        val image = ImageBitmap(bmpW, bmpH)
                        UiCanvas(image).let { offscreen ->
                            CanvasDrawScope().draw(
                                density = cacheDensity,
                                layoutDirection = LayoutDirection.Ltr,
                                canvas = offscreen,
                                size = Size(bmpW.toFloat(), bmpH.toFloat()),
                            ) {
                                val frozenCam = MapCameraState().apply {
                                    zoom = z0
                                    panX = px0
                                    panY = py0
                                }
                                translate(left = margin, top = margin) {
                                    drawStaticMapBase(
                                        anchorCam = frozenCam,
                                        anchorVp = Viewport(bbox, w, h, z0, px0, py0),
                                        w = w,
                                        h = h,
                                        paper = paper,
                                        darkUi = darkUi,
                                        layers = layers,
                                        relief = relief,
                                        reliefFrame = reliefFrame,
                                        territoryGroups = territoryGroups,
                                        regionPaths = regionPaths,
                                        polityClipPath = polityClipPath,
                                        lakePathsByAlpha = lakePathsByAlpha,
                                        riverPathsByWidth = riverPathsByWidth,
                                        corridorPaths = corridorPaths,
                                    )
                                }
                            }
                        }
                        image
                    }
                    baseCache = BaseMapCache(bitmap, z0, px0, py0, baseCacheKey)
                }
        }

        val latestW by rememberUpdatedState(w)
        val latestH by rememberUpdatedState(h)
        val latestBbox by rememberUpdatedState(bbox)
        val latestFinishGhostFade by rememberUpdatedState(finishGhostFade)
        val latestStartFling by rememberUpdatedState(startFling)
        val latestAnimateZoomBy by rememberUpdatedState(animateZoomBy)
        val latestMarkers by rememberUpdatedState(markers)
        val latestVp by rememberUpdatedState(vp)
        val latestOnMapClick by rememberUpdatedState(onMapClick)
        val latestOnMarkerClick by rememberUpdatedState(onMarkerClick)
        val latestOnLongPress by rememberUpdatedState(onLongPress)
        val latestShowMarkers by rememberUpdatedState(showMarkers)
        val latestDensity by rememberUpdatedState(density)

        Box(Modifier.fillMaxSize()) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, panChange, zoomChange, _ ->
                            if (panChange != Offset.Zero || zoomChange != 1f) {
                                latestFinishGhostFade()
                                cam.markUserMoved()
                                cameraJob?.cancel()
                            }
                            val cw = latestW
                            val ch = latestH
                            val oldZoom = cam.zoom
                            val newZoom = (oldZoom * zoomChange).coerceIn(0.5f, 8f)
                            val k = newZoom / oldZoom
                            cam.zoom = newZoom
                            cam.panX = cam.panX * k + panChange.x + (centroid.x - cw / 2f) * (1f - k)
                            cam.panY = cam.panY * k + panChange.y + (centroid.y - ch / 2f) * (1f - k)
                            cam.clampPan(latestBbox, cw, ch)
                        }
                    }
                    .pointerInput(Unit) {
                        val tracker = VelocityTracker()
                        var samples = 0
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Final)
                                val pressed = e.changes.filter { it.pressed }
                                if (pressed.size == 1) {
                                    val c = pressed.first()
                                    tracker.addPosition(c.uptimeMillis, c.position)
                                    samples++
                                } else if (pressed.isEmpty() && samples > 2) {
                                    val v = tracker.calculateVelocity()
                                    samples = 0
                                    tracker.resetTracking()
                                    cam.markUserMoved()
                                    latestStartFling(v.x, v.y)
                                } else if (pressed.size > 1) {
                                    samples = 0
                                    tracker.resetTracking()
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { offset ->
                                cam.markUserMoved()
                                latestAnimateZoomBy(offset, 1.6f)
                            },
                            onLongPress = { offset ->
                                val curVp = latestVp
                                val radiusPx = with(latestDensity) { 24.dp.toPx() }
                                val hit = if (latestShowMarkers) hitTestMarker(latestMarkers, curVp, offset.x, offset.y, radiusPx) else null
                                val (lon, lat) = curVp.fromScreen(offset.x, offset.y)
                                latestOnLongPress?.invoke(MapLongPress(offset.x, offset.y, hit, lon, lat))
                            },
                            onTap = { offset ->
                                val curVp = latestVp
                                val radiusPx = with(latestDensity) { 24.dp.toPx() }
                                val hit = if (latestShowMarkers) hitTestMarker(latestMarkers, curVp, offset.x, offset.y, radiusPx) else null
                                if (hit != null) {
                                    latestOnMarkerClick(hit)
                                } else if (latestOnMapClick != null) {
                                    val (lon, lat) = curVp.fromScreen(offset.x, offset.y)
                                    latestOnMapClick?.invoke(lon, lat)
                                }
                            },
                        )
                    },
            ) {
                drawRect(paper)
                if (snapshot == null) return@Canvas
                val cachedBase = baseCache
                if (cachedBase != null) {
                    drawCachedBaseBitmap(cachedBase, cam, w, h)
                } else {
                    drawStaticMapBase(
                        anchorCam = cam,
                        anchorVp = vp,
                        w = w,
                        h = h,
                        paper = paper,
                        darkUi = darkUi,
                        layers = layers,
                        relief = relief,
                        reliefFrame = reliefFrame,
                        territoryGroups = territoryGroups,
                        regionPaths = regionPaths,
                        polityClipPath = polityClipPath,
                        lakePathsByAlpha = lakePathsByAlpha,
                        riverPathsByWidth = riverPathsByWidth,
                        corridorPaths = corridorPaths,
                    )
                }

                drawGhostAndHighlight(
                    cam = cam,
                    w = w,
                    h = h,
                    paper = paper,
                    darkUi = darkUi,
                    layers = layers,
                    ghostAlpha = ghostAlpha,
                    ghostPaths = ghostPaths,
                    highlightedPolityPaths = highlightedPolityPaths,
                )

                drawJourneyOverlays(
                    vp = vp,
                    journeyStops = journeyStops,
                    activeStopIndex = activeStopIndex,
                    quizPin = quizPin,
                    quizTarget = quizTarget,
                    journeyTracks = journeyTracks,
                    journeySteps = journeySteps,
                    activeJourneyStep = activeJourneyStep,
                    eventStops = eventStops,
                    eventCamps = eventCamps,
                    activeEventStop = activeEventStop,
                )

                drawMarkersAndLabels(
                    snapshot = snapshot,
                    vp = vp,
                    cam = cam,
                    paper = paper,
                    darkUi = darkUi,
                    layers = layers,
                    showMarkers = showMarkers,
                    markers = markers,
                    selectedId = selectedId,
                    highlightedPolityFeatures = highlightedPolityFeatures,
                    textMeasurer = textMeasurer,
                    labelStyle = labelStyle,
                    passLabelStyle = passLabelStyle,
                    labelObstacles = labelObstacles,
                )
            }

            if (showScale) {
                MapScaleBarOverlay(
                    vp = vp,
                    controlsBottom = controlsBottom,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }

            if (showControls) {
                MapControlsOverlay(
                    cam = cam,
                    bbox = bbox,
                    w = w,
                    h = h,
                    controlsEnd = controlsEnd,
                    controlsBottom = controlsBottom,
                    onBoundsChanged = { zoomRowRect.value = it },
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
        }
    }
}
