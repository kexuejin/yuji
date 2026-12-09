package app.yuji.atlas.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import app.yuji.atlas.ui.text.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.splineBasedDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuji.atlas.engine.JourneyStep
import app.yuji.atlas.engine.JourneyTrack
import app.yuji.atlas.generated.resources.Res
import app.yuji.atlas.generated.resources.relief_warped
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.StoryCamp
import app.yuji.atlas.model.StoryStop
import app.yuji.atlas.ui.theme.AtlasColors
import org.jetbrains.compose.resources.imageResource

/**
 * 长按地图的信息（批次B3）：命中地标则带 marker，否则给经纬度。
 * 屏幕坐标用画布局部坐标，调用方按自身原点换算即可。
 *
 * [openEra]（批次 H5）：卡片一出现就把「此地历代归属」摊开、且不再自动消散。
 * 深链 `?probe=` 进来的是「别人指给你的一处地方」，卡片本身就是内容；
 * 手势长按仍走默认（收起 + 4s 自散），探询动作不该长期占屏。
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
 * 零地图引擎依赖（见偏差台账 D3）。
 *
 * 批次3：分层管线（relief/territory/ghost/hydro/corridors/markers/labels）+ 按年过滤
 * + Path 缓存（基坐标 zoom=1/pan=0，绘制仅矩阵变换，修每帧重解析 3-5 万点的性能热点）。
 *
 * @param onMarkerClick 点击地标回调（已做命中测试）
 * @param selectedId 当前选中的地标 id（高亮）
 */
@Composable
fun AtlasMapView(
    snapshot: Snapshot?,
    ghost: Snapshot?,
    markers: List<MapMarker>,
    onMarkerClick: (MapMarker) -> Unit,
    selectedId: String? = null,
    modifier: Modifier = Modifier,
    // review P1-9：寻址小游戏盲猜模式——隐藏地标、点击地图回传经纬度
    onMapClick: ((lon: Double, lat: Double) -> Unit)? = null,
    showMarkers: Boolean = true,
    // UX H3：行迹路线 + 编号图钉（跟着古人走一遍山河的可视化）
    journeyStops: List<JourneyStop> = emptyList(),
    activeStopIndex: Int = -1,
    // 多人并看：N 条分色轨道 + 交汇站点（金色双圈）。与单人 journeyStops 互斥传入。
    journeyTracks: List<JourneyTrack> = emptyList(),
    journeySteps: List<JourneyStep> = emptyList(),
    activeJourneyStep: Int = -1,
    // 事件行迹（点事溯局）：每站自带 fromCoord/via/prongs，按站逐段画双阵营路线。
    eventStops: List<StoryStop> = emptyList(),
    eventCamps: List<StoryCamp> = emptyList(),
    activeEventStop: Int = -1,
    // 交互 M5：相机状态由外部持有，切页签不丢失；不传则用内部状态（兼容旧调用）
    camera: MapCameraState? = null,
    // 批次3 分层管线：year 用于动态图层按年过滤（Int.MIN_VALUE=不过滤，兼容旧调用）；
    // hydro/corridors 由屏幕层从 repo.loadLayer 加载；layers 是开关位。
    year: Int = Int.MIN_VALUE,
    layers: MapLayers = MapLayers(),
    hydro: List<GeoFeature> = emptyList(),
    corridors: List<GeoFeature> = emptyList(),
    // 地名避让（真机发现）：界面浮层（图例/搜索框/年份卡/时间轴胶囊）的屏幕矩形，
    // 由调用方实测传入；标签不许压在这些浮层上。空 = 不避让（兼容旧调用/测试）。
    chromeObstacles: List<androidx.compose.ui.geometry.Rect> = emptyList(),
    // 并看图版：带子太矮（约 110dp），＋/－/全图 会盖住路线且没有操作意义，由调用方关掉。
    showControls: Boolean = true,
    /** 比例尺单独开关：调用方把缩放控件移到自绘工具列时，仍要保留左下比例尺。 */
    showScale: Boolean = true,
    /** 右侧缩放轨距底留白：滑轨卡片在横屏多一行朝代横带，要让开它。 */
    controlsBottom: androidx.compose.ui.unit.Dp = 104.dp,
    /** 右侧缩放轨距右缘留白：平板浮动工作台展开时需向左避让。 */
    controlsEnd: androidx.compose.ui.unit.Dp = 12.dp,
    // 外部要求重新自动取景时递增（并看折带的「复位」）。取景逻辑在组件内部，
    // 外部只改相机数值不会重跑 LaunchedEffect，必须给一个显式信号。
    fitToken: Int = 0,
    // 批次B3：长按地图回传（命中地标则带 marker，否则经纬度），由屏幕层弹小卡片。
    onLongPress: ((MapLongPress) -> Unit)? = null,
    // 寻址揭晓叠加：落针点与目标点（经度, 纬度）。两者都有时画虚线 + 双圈，
    // 只在答题后出现，默认 null 不影响其它页面。
    quizPin: Pair<Double, Double>? = null,
    quizTarget: Pair<Double, Double>? = null,
) {
    val internalCamera = remember { MapCameraState() }
    val cam = camera ?: internalCamera
    // UX H7：放大到一定级别绘制地名（缩小层级不画，避免满屏文字重叠）
    // 性能：地名/政权名/政区名的 measure 发生在 Canvas draw 里（每帧、每标签一次），
    // 而 rememberTextMeasurer() 默认缓存只有 8 条——首屏 87 座城池 + 20 个关隘 + 政权名
    // 远超缓存容量，每帧全部重新排版（真机 gfxinfo：开「地名」后 UI 线程 +3.2ms）。
    // 512 条足够覆盖单年全部标签，实测把这块 CPU 压回噪声级。
    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
    val labelColor = MaterialTheme.colorScheme.onSurface
    val labelStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, color = labelColor)
    // 关隘名比城池名多（首屏就要标 20 个），字号收一档并降低底衬不透明度，
    // 否则一串白底块会连成白板、把政权名挤开——截图里「娘子关/虎牢关」正是这样
    val passLabelStyle = androidx.compose.ui.text.TextStyle(fontSize = 10.sp, color = labelColor)

    val paper = MaterialTheme.colorScheme.background
    // 深色模式下纸是暗的，但晕渲/疆域填充仍按浅色纸算出来——地图层要自己判断一次，
    // 不能靠「主题里换过颜色了」自我安慰（栅格图不会跟着变）。
    val darkUi = paper.luminance() < 0.5f
    val ReliefDarkTint = Color(0xFF5E5445)
    // 地名避让的浮层障碍：调用方传入的浮层矩形 + 本组件自己的缩放按钮行（实测，不猜坐标）
    // 坐标口径：浮层用 boundsInRoot() 量（root 坐标），标签避让在**画布局部坐标**里算。
    // 手机端地图从根原点铺满，两者碰巧一致；平板右栏被导航轨+左列表推开（约 415px），
    // 不减原点会让避让整体偏到空处、真浮层上照样压字——所以统一减去本组件在 root 的位置。
    val zoomRowRect = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val mapOrigin = remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val labelObstacles: List<LabelBox> = buildList {
        val o = mapOrigin.value
        fun addRoot(r: androidx.compose.ui.geometry.Rect?) {
            if (r != null) add(LabelBox(r.left - o.x, r.top - o.y, r.width, r.height))
        }
        chromeObstacles.forEach { addRoot(it) }
        addRoot(zoomRowRect.value)
    }
    // 批次3：晕渲底图资源（预翘曲成 app bbox 等距经纬网格，见 tools/build-data/warp_relief.py）
    val relief: ImageBitmap? = if (layers.relief) imageResource(Res.drawable.relief_warped) else null
    // 批次A5：残影 fade。ghost 集合变化时重启计时；两年几何相同的残影集合为空，动画自然不可见。
    // 性能（2026-12-06 真机实测）：原来的 Animatable+tween(2850) 会让冷启动后整图**连续重绘
    // 约 2.8 秒**（70 帧/0.7s，RenderThread 55-63%），期间拖动/缩放每帧 ~31ms、静止后 ~19ms。
    // 残影只是「上一朝代淡出」的示意，不值得为它连续重绘整图——改成 6 档离散透明度
    // （每 200ms 一跳，1.2s 结束），把 ~100 帧连续重绘压到 6 帧；用户一开始操作立即归零。
    var ghostAlpha by remember(ghost?.name) { mutableFloatStateOf(0.55f) }
    LaunchedEffect(ghost?.name, cam.userMoved) {
        if (cam.userMoved) {
            ghostAlpha = 0f
            return@LaunchedEffect
        }
        ghostAlpha = 0.55f
        // 6 档 × 200ms：视觉上仍是淡出，但每步只触发一次重绘（tween 是每帧一次）。
        for (i in 1..6) {
            kotlinx.coroutines.delay(200)
            ghostAlpha = 0.55f * (1f - i / 6f)
        }
    }

    BoxWithConstraints(
        modifier.fillMaxSize().onGloballyPositioned { mapOrigin.value = it.positionInRoot() }
    ) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val h = with(density) { maxHeight.toPx() }
        val bbox = snapshot?.bbox?.ifEmpty { null } ?: listOf(58.0, 2.0, 152.0, 62.0)
        // 地形晕渲瓦片（批次 2026-12）：底图 relief_warped 只有 15 px/度，放大 2× 以上就糊。
        // 上游 2026-11 起发布 z5/6/7 的 512px 晕渲切片（装配见 tools/build-data/vendor_relief_tiles.py），
        // 这里按「屏幕像素/度」挑层级铺上去；没放大时仍只用底图，不多解一张图。
        val reliefTiles = remember {
            ReliefTileStore(readBytes = { path -> runCatching { Res.readBytes(path) }.getOrNull() })
        }
        LaunchedEffect(reliefTiles) { reliefTiles.ensureIndex() }
        // 计划只在相机/尺寸/索引真的变了才重算：把连续量量化成台阶，否则捏合时每帧都要
        // 重枚举一遍片键并重排（几十个键 + 排序），还会不停重启加载协程。
        val reliefPlan = remember(
            (cam.zoom * 100f).roundToInt(),
            (cam.panX / 16f).roundToInt(),
            (cam.panY / 16f).roundToInt(),
            w, h, bbox, reliefTiles.index, layers.relief,
        ) {
            if (!layers.relief) null
            else reliefTiles.plan(Viewport(bbox, w, h, cam.zoom, cam.panX, cam.panY), BASE_CACHE_MARGIN)
        }
        // 整套解码完成的那一帧（null = 还没就绪，继续只画底图）。绘制与缓存键都只看它，
        // 保证「位图里的瓦片」与「缓存键」永远一致。
        val reliefFrame = reliefTiles.frame?.takeIf { it.key == reliefPlan?.key }
        LaunchedEffect(reliefPlan) {
            val plan = reliefPlan ?: return@LaunchedEffect
            // 手势停一下再解：捏合途中挑中的层级常常几十毫秒后就被下一档替换（上游去抖 40ms）。
            delay(80)
            reliefTiles.load(plan)
        }
        // 批次5.2：Google Earth 式铺满视口（cover）而非 contain 留白——
        // 定稿设计 :49 与用户 m10746「地图铺满视口」已拍板。z_cover 让 bbox 短边正好铺满视口，
        // 长边因等比投影必然超出（由 clampPan 允许在边界内拖动查看），不再露米纸底。
        // bbox 用全局 [58,2,152,62]（与晕渲图配准范围一致），不按单朝代疆域放大，避免晕渲错位。
        val fullBbox = listOf(58.0, 2.0, 152.0, 62.0)
        val s0Full = minOf(w / 94f, h / 60f)
        val zCover = maxOf(w / (94f * s0Full), h / (60f * s0Full)).coerceAtLeast(1f)
        val initialZoom = zCover
        if (cam.zoom < 0f) cam.zoom = initialZoom

        // 批次B1/B2：相机动画（惯性甩动 + 双击平滑缩放）共用同一个 Job，
        // 任何新手势开始都要先取消上一次——否则「甩到一半又按住」会两个 job 抢着写 pan。
        val scope = rememberCoroutineScope()
        // 残影淡出是「启动后整图连续重绘」的唯一来源：用户一开始操作就立即收掉，
        // 不跟手势抢帧（直接写状态；LaunchedEffect 的循环下一跳也读到 0 提前结束）。
        val finishGhostFade: () -> Unit = {
            if (ghostAlpha > 0f) ghostAlpha = 0f
        }
        var cameraJob by remember { mutableStateOf<Job?>(null) }
        // 速度阈值 120px/s：低于此值肉眼就是「松手停住」，不做惯性，避免轻点后地图自己飘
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
        // 双击缩放：锚定触点，逐帧把 pan 和 zoom 一起推（只在终点赋值会「跳一下」再漂移）
        val animateZoomBy: (Offset, Float) -> Unit = { focus, factor ->
            cameraJob?.cancel()
            finishGhostFade()
            scope.launch {
                val z0 = cam.zoom
                val pan0X = cam.panX
                val pan0Y = cam.panY
                val target = (z0 * factor).coerceIn(0.5f, 8f)
                val anim = Animatable(z0)
                cam.zoomAnimating = true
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
                cam.zoomAnimating = false
            }
        }
        // 多人并看自动取景：默认 cover 视野在竖屏只露约 27° 经度，而「碎叶城→苏州」横跨 45°，
        // 不取景就等于给用户一张空图。轨道集合变化（换人/人数变）才重取，用户手动缩放后不打扰。
        val trackSig = journeyTracks.joinToString("|") { it.personKey }
        val eventSig = eventStops.joinToString("|") { "${it.year}:${it.ancientZh}:${it.coord}" }
        // bbox 也进 key：底图快照加载前后 bbox 会从兜底值变成快照自带值，
        // 不重算就会拿「兜底世界盒」算出的相机去套「快照世界盒」的投影（差 7.8%，路线被切边）。
        LaunchedEffect(trackSig, eventSig, w, h, bbox, fitToken) {
            // 事件行迹的取景要包含来路与合围支路；折带里每条带子通常只有 1 条轨道，
            // 也要按这条轨道自己取景（主地图的单人行迹走 journeyStops，不会进这个分支）。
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
                    // 世界盒必须与下面构造 vp 用的是同一个 bbox。此前这里写死 fullBbox=[58,2,152,62]，
                    // 而 vp 用快照自带 bbox（实测 [57.62,5.93,152,62.43]，纬度跨度 56.5° 而非 60°），
                    // 两者差 7.8%：取景算出的 zoom 偏大、中心也偏，路线会被视口边缘切掉。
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
                    // 取景后仍要服从「不许拖出纸底」的钳制（与投影同一 bbox，避免钳制本身把取景拽偏）
                    cam.clampPan(bbox, w, h)
                    // 自动取景就是「复位后的样子」：清掉手动标记，折带不再显示复位入口
                    cam.clearUserMoved()
            }
        }
        // vp 在组合作用域构造，draw 与 tap 共用同一投影，命中测试才准确
        val vp = Viewport(bbox, w, h, cam.zoom, cam.panX, cam.panY)

        // 批次3.3：基坐标 Path 缓存（zoom=1/pan=0 的局部像素）。key 用 snapshot.name
        // 而非 snapshot 对象（data class equals 会深比较整个 features 列表，拖动年份每次都失效）。
        // ghost/current 各自独立 remember；屏幕旋转 w/h 变则全部重建。
        // 疆域按政权 tint 分组（同一政权合批），sortedBy 让主角政权最后画、压在邻国之上。
        // 此前是所有 feature 合成一个 List<Path> 用单色 Jade 画，结果每个朝代都长一个样。
        // 性能：疆域填充是双击缩放时最贵的图层（真机 30ms/帧 vs 关掉后 16ms）。
        // 低缩放时边界只用简化几何（Douglas-Peucker，屏幕误差 ≤0.6px），
        // 顶点数大幅下降 → HWUI 每帧 path tessellation 成本随之下降；
        // 高缩放才用完整几何，保证边界精度。按 2 倍分桶，只有跨桶才重建路径。
        val zoomBucket = when {
            cam.zoom < 1.6f -> 1f
            cam.zoom < 3.2f -> 2f
            cam.zoom < 6.4f -> 4f
            else -> 8f
        }
        val territoryGroups = remember(snapshot?.name, w, h, bbox, zoomBucket) {
            // H17：只取政权面。政区面（layer=region）的 tint 为 null，过去会被分进
            // `parseTint(null) ?: Jade` 那一组，于是每张图都多出一层玉色填充——
            // 既不是任何政权的颜色，又把晕渲盖住一块。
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
                        // 桶 1 → 0.2px，桶 2 → 0.1px…（基坐标 px；乘 zoom 后屏幕误差 ≤0.2–0.4px，
                        // 保持 golden 截图门禁（0.2% 像素差）能过——0.4px 会到 0.25%）。
                        paths = paths,
                        bounds = paths.map { it.getBounds() },
                    )
                }
                // 邻邦先画（当背景陆块），本国与主角政权后画压在上面
                .sortedWith(compareBy({ if (it.isNeighbor) 0 else 1 }, { if (it.isMain) 1 else 0 }))
        }
        // 批次5.3：残影规范化——只画「前朝有、当朝几何已变」的部分，不整幅套红。
        // 几何签名用坐标量化（0.01°）比较：相同疆域不进残影，剧变只勾变化边界。
        // H17：残影同样只比政权面——政区线逐朝都在变，混进来会整幅都在闪红。
        val currentSigs = remember(snapshot?.name) {
            RegionLayer.polities(snapshot).mapNotNull { it.geometry?.ringSignature() }.toSet()
        }
        val ghostPaths = remember(ghost?.name, snapshot?.name, w, h, bbox, zoomBucket) {
            val g = ghost ?: return@remember emptyList<Path>() to null
            val changed = RegionLayer.polities(g).filter { ft ->
                val sig = ft.geometry?.ringSignature()
                sig != null && sig !in currentSigs
            }
            // 低缩放合批（残影是虚线描边，合并成一条 Path）；高缩放逐要素 + 裁剪。
            buildPathSet(changed, w, h, bbox, 0.2f / zoomBucket, close = true, merge = zoomBucket < 2f)
        }
        // 动态图层 key 加 year（按年过滤后集合变化）；layer 列表引用稳定，用 name 拼 key 更稳。
        // 线条图层（河流/廊道）不能闭合，否则 LineString 被强行连回起点形成假多边形。
        // 水系拆两类画：湖泊是面（要填充，只描边就成了空框）、河流是线（按上游 rank 分级线宽）。
        // 湖泊同样按 rank 分深浅：大湖（洞庭/鄱阳/太湖）不该和小水泊一个透明度，
        // 否则「大湖看不出来、小泊抢注意力」。分组顺序 = 浅→深，浅的垫底。
        val mergeForZoom = zoomBucket < 2f
        val lakePathsByAlpha = remember(hydro, year, w, h, bbox, zoomBucket) {
            hydro.asSequence()
                .filter { f ->
                    (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                        (f.geometry?.type?.contains("Polygon") == true)
                }
                .groupBy { lakeFillAlpha(it.properties.rank) }
                // 同透明度的湖泊：低缩放合并成一个 Path（62 个湖泊 62 次 stroke → 1 次），
                // 高缩放改逐要素 + 视口裁剪（见 buildPathSet）。
                .map { (alpha, fs) -> alpha to buildPathSet(fs, w, h, bbox, 0.2f / zoomBucket, close = true, merge = mergeForZoom) }
                .sortedBy { it.first }
        }
        val riverPathsByWidth = remember(hydro, year, w, h, bbox, zoomBucket) {
            hydro.asSequence()
                .filter { f ->
                    (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                        (f.geometry?.type?.contains("Polygon") != true)
                }
                .groupBy { riverWidth(it.properties.rank) }
                // 同线宽的河流：低缩放合并（198 条 → 3 次 stroke），高缩放逐要素 + 裁剪。
                .map { (width, fs) -> width to buildPathSet(fs, w, h, bbox, 0.2f / zoomBucket, close = false, merge = mergeForZoom) }
                // 细支流先画、主干后画：主干压在支流上，汇流处不该出现「支流盖主干」
                .sortedBy { it.first }
        }
        val corridorPaths = remember(corridors, year, w, h, bbox, zoomBucket) {
            buildPathSet(
                corridors.filter { year == Int.MIN_VALUE || visibleInYear(it, year) },
                w, h, bbox, 0.2f / zoomBucket, close = false, merge = mergeForZoom,
            )
        }
        // H17：政区界线 + 政权轮廓裁剪路径。
        // 用 NonZero 填充合并全部政权 Path 替代逐个 PathOperation.Union 布尔求并，
        // 裁剪区域等价且将主线程耗时从 O(K·N log N) 降至 O(N)（<1ms）。
        val regionPaths = remember(snapshot?.name, w, h, bbox, zoomBucket) {
            // 政区线一帧要画几十条（且每条两遍：纸色衬底 + 墨线）。低缩放合并成一个 Path，
            // 两遍各一次 stroke；高缩放逐要素 + 视口裁剪，避免屏外政区线也参与描边化。
            buildPathSet(RegionLayer.regions(snapshot), w, h, bbox, 0.2f / zoomBucket, close = true, merge = mergeForZoom)
        }
        val polityClipPath = remember(snapshot?.name, w, h, bbox, territoryGroups) {
            val paths = territoryGroups.flatMap { it.paths }
            if (paths.size < 2) null else Path().apply {
                fillType = PathFillType.NonZero
                for (p in paths) addPath(p)
            }
        }

        // ---- 静态底图层缓存（性能，2026-12-06）----
        // 真机 profile：平移 ~20ms 里 GPU 光栅 ~10–12ms、RenderThread 合批 4–5ms，都花在
        // 疆域多边形/湖泊河流的逐帧重光栅上。而这些图形只随「相机 + 图层开关 + 快照」变：
        // 平移时 pan 只是整体位移，缩放只是同乘比例（Viewport 以屏幕中心为缩放轴），
        // 所以把静态层按一个相机锚点渲染成位图，之后每帧只做一次缩放平移贴图。
        // 位图四周多渲染 BASE_CACHE_MARGIN：平移时只要相机没挪出边距，就只是把已有位图
        // 平移/缩放贴到屏幕上，谁也不重画；挪到边距 70% 或缩放漂移 >10% 时后台线程重建一版，
        // 主线程只换引用，重建期间旧图照常精确变换绘制。行迹/事件/标记/地名/残影等动态层
        // 仍逐帧矢量绘制，文字不失真、淡出不发涩。
        val drawStaticBase: DrawScope.(MapCameraState, Viewport) -> Unit = { anchorCam, anchorVp ->
            // 先铺一层不透明纸底：缓存位图若是透明的，疆域/晕渲的半透明会二次合成
            //（先叠到位图透明底、再叠到屏幕纸底），颜色与直接绘制有细微差；
            // 位图自带纸底后就与矢量路径的颜色完全一致（golden 回归可见）。
            drawRect(paper)

            // 批次3.2 绘制顺序：晕渲底 → 前朝残影 → 疆域 → 水系/湖泊 → 廊道 → 行迹 → 地标 → 地名
            // 晕渲图按固定 bbox [58,2,152,62] 等距经纬采样，Viewport.toScreen 对任意经纬度线性映射，
            // 故把整张图画到这两角确定的矩形即精确对齐，随相机 pan/zoom 自动同步。
            if (relief != null) {
                val (tlx, tly) = anchorVp.toScreen(58.0, 62.0)
                val (brx, bry) = anchorVp.toScreen(152.0, 2.0)
                drawImage(
                    relief,
                    dstOffset = IntOffset(tlx.toInt(), tly.toInt()),
                    dstSize = IntSize((brx - tlx).toInt(), (bry - tly).toInt()),
                    // 0.62 → 0.5：晕渲此前压过疆域色，整幅偏绿像卫星地形图；降一档后政权分色才是主体，
                    // 地形退为「纸上的淡墨影」，更接近网页版与古舆图的层次
                    alpha = if (darkUi) 0.9f else 0.5f,
                    // 深色模式：晕渲是一张**亮色栅格**，不做处理就是深底上糊一块米黄——
                    // 用 Modulate 乘一个暖褐做「暗室里的地形影」，山形起伏还在，纸色不再发白。
                    colorFilter = if (darkUi) ColorFilter.tint(ReliefDarkTint, BlendMode.Modulate) else null,
                )
            }

            // 地形晕渲瓦片：底图之上、疆域之下（与上游「底图在下、细片压上」同序）。
            // 片是不透明的（上游 index.html:988 把透明度放在外层 wrapper 上，避免与底图双叠），
            // 所以每片先按同一矩形铺一层纸底把底图盖掉、再按同一 alpha 画片——否则瓦片覆盖的
            // 陆地会比周围深一档，在片边界露出一块长方形补丁。
            val tileFrame = reliefFrame
            if (tileFrame != null && tileFrame.tiles.isNotEmpty()) {
                val tileAlpha = if (darkUi) 0.9f else 0.5f
                val tileTint = if (darkUi) ColorFilter.tint(ReliefDarkTint, BlendMode.Modulate) else null
                for (t in tileFrame.tiles) {
                    val (lx, ty) = anchorVp.toScreen(t.tile.lonWest, t.tile.latNorth)
                    val (rx, by) = anchorVp.toScreen(t.tile.lonEast, t.tile.latSouth)
                    val left = floor(lx).toInt()
                    val top = floor(ty).toInt()
                    // +1px 重叠遮缝：相邻片各自取整会对不齐，露出发丝级纸色缝
                    val width = ceil(rx).toInt() - left + ReliefTiles.SEAM_OVERLAP_PX
                    val height = ceil(by).toInt() - top + ReliefTiles.SEAM_OVERLAP_PX
                    if (width <= 0 || height <= 0) continue
                    drawRect(
                        paper,
                        topLeft = Offset(left.toFloat(), top.toFloat()),
                        size = Size(width.toFloat(), height.toFloat()),
                    )
                    drawImage(
                        t.image,
                        dstOffset = IntOffset(left, top),
                        dstSize = IntSize(width, height),
                        alpha = tileAlpha,
                        colorFilter = tileTint,
                    )
                }
            }

            if (layers.territory) {
                // 一政权一色：填充用「tint 抬向纸色」的淡彩，描边用原 tint 加深——
                // 这样「战国七雄」是七块冷暖不同的地盘，「大一统」是一整块，两者一眼能分开。
                // 邻邦（role=neighbor，上游不给 tint）必须是极淡的暖赭陆块、且不描边：
                // 它们占的面积最大（匈奴/丁零/月氏一片），按本国口径填 0.82 会把整幅地图压成
                // 一块平绿、晕渲地形全被盖住——这是真机首屏最先暴露的问题。
                for (g in territoryGroups) {
                    if (g.isNeighbor) {
                        drawCachedPaths(
                            g.paths, anchorCam, w, h, strokeOnly = false,
                            color = AtlasColors.Neighbor,
                            fillAlpha = 0.14f,
                            strokeAlpha = 0f,
                            cull = true,
                            pathBounds = g.bounds,
                        )
                    } else {
                        drawCachedPaths(
                            g.paths, anchorCam, w, h, strokeOnly = false,
                            color = if (darkUi) territoryFillDark(g.color, g.isMain)
                                    else territoryFill(g.color, paper, g.isMain),
                            strokeColor = if (darkUi) territoryStrokeDark(g.color) else g.color,
                            lineWidth = if (g.isMain) 1.3f else 1.1f,
                            fillAlpha = territoryFillAlpha(if (g.isMain) "main" else null),
                            strokeAlpha = if (g.isMain) 0.8f else 0.62f,
                            cull = true,
                            pathBounds = g.bounds,
                        )
                    }
                }
            }
            // H17：州道政区线。两遍画——纸色衬底把线从疆域淡彩里「抬」出来（细墨线直接压在
            // 填色上会糊成一片），再压一道墨线。深色模式下墨线看不见，改用纸色低透明。
            val (regionList, regionBounds) = regionPaths
            if (layers.regions && regionList.isNotEmpty()) {
                val z = anchorCam.zoom
                // 政区线压在红色疆域上：先铺一层宽而淡的纸色把它「压」住，
                // 再走一根细墨线。只有纸色没有墨线时，边界看起来是裂缝而不是笔画。
                val line = if (darkUi) AtlasColors.Paper.copy(alpha = 0.46f)
                           else AtlasColors.Ink.copy(alpha = 0.50f)
                val casing = if (darkUi) Color.Transparent else paper.copy(alpha = 0.30f)
                translate(left = anchorCam.panX, top = anchorCam.panY) {
                    scale(scale = z, pivot = Offset(w / 2f, h / 2f)) {
                        val strokes: DrawScope.() -> Unit = {
                            for (i in regionList.indices) {
                                if (regionBounds != null && !inViewportRect(regionBounds[i], anchorCam, w, h, 3f)) continue
                                val p = regionList[i]
                                if (casing.alpha > 0.01f) {
                                    drawPath(p, casing, style = Stroke(width = 2.6f / z))
                                }
                                drawPath(p, line, style = Stroke(width = 1.0f / z))
                            }
                        }
                        if (polityClipPath != null) clipPath(polityClipPath) { strokes() } else strokes()
                    }
                }
            }
            // 水系：湖泊填充 + 河流按 rank 分级。首屏就画（zoom>1.4），不再等到 3.2×——
            // 此前默认视野一条河都看不见，用户看到的是「光秃秃的色块」，这是不如网页最直观的一处。
            if (layers.hydro) {
                for ((fillAlpha, set) in lakePathsByAlpha) {
                    drawCachedPaths(
                        set.first, anchorCam, w, h, strokeOnly = false, color = AtlasColors.Water,
                        lineWidth = 0.8f, fillAlpha = fillAlpha, strokeAlpha = 0.35f,
                        cull = set.second != null, pathBounds = set.second,
                    )
                }
                if (anchorCam.zoom > 1.4f) {
                    for ((width, set) in riverPathsByWidth) {
                        drawCachedPaths(
                            set.first, anchorCam, w, h, strokeOnly = true,
                            color = AtlasColors.Water.copy(alpha = 0.6f), lineWidth = width,
                            cull = set.second != null, pathBounds = set.second,
                        )
                    }
                }
            }
            if (layers.corridors && anchorCam.zoom > 2.6f) {
                val (corridorList, corridorBounds) = corridorPaths
                drawCachedPaths(corridorList, anchorCam, w, h, strokeOnly = true, color = AtlasColors.Gold.copy(alpha = 0.68f), lineWidth = 1.8f, dash = true,
                    cull = corridorBounds != null, pathBounds = corridorBounds)
            }
        }

        var baseCache by remember { mutableStateOf<BaseMapCache?>(null) }
        // key 只放「会让位图内容变」的输入；残影/行迹/地标/地名是动态层，不在位图里。
        val baseCacheKey = remember(
            snapshot?.name, w, h, bbox, darkUi, layers.relief,
            layers.territory, layers.regions, layers.hydro, layers.corridors, relief, zoomBucket,
            // 瓦片整套就绪/换层级/换片集时静态位图必须重画（不能只改绘制、不换键：
            // 位图是缓存产物，键不变就永远是上一版的样子）
            reliefFrame?.key,
        ) {
            "${snapshot?.name}|$w|$h|$bbox|$darkUi|$relief|${layers.relief}|" +
                "${layers.territory}|${layers.regions}|${layers.hydro}|${layers.corridors}|$zoomBucket|" +
                "${reliefFrame?.key ?: "-"}"
        }
        val cacheDensity = density
        LaunchedEffect(baseCacheKey, snapshot?.name) {
            if (snapshot == null) {
                baseCache = null
                return@LaunchedEffect
            }
            // 轮询而不是 snapshotFlow+collectLatest：渲染一次要几十毫秒，手势里每一帧都在改相机，
            // collectLatest 会把在跑的渲染不停取消、缓存永远重建不出来。这里固定节奏检查
            // 「缓存缺失 / 边距剩不到一半 / 缩放漂移」，需要时渲染一版并换引用，渲染期间旧图照常贴。
            val margin = BASE_CACHE_MARGIN
            while (true) {
                delay(60)
                val c = baseCache
                // 0.7×边距重建：留 0.3×边距给「渲染要的那几十毫秒」里继续拖的距离，
                // 正常手势不会看到纸色空带；同时不会每挪一点就重画（真机实测 0.5× 时
                // 连续甩动会每秒重建十几次，把 20MB 位图的重新上传时间摊进帧里）。
                // key 变化（换快照/切图层/主题/缩放档）必须立即重建：
                // 轮询循环只看相机漂移，曾因此出现「旧图层残留」——图层开关后画面不变。
                val drifted = c == null || c.key != baseCacheKey ||
                    kotlin.math.abs(cam.panX - c.panX) > margin * 0.7f ||
                    kotlin.math.abs(cam.panY - c.panY) > margin * 0.7f ||
                    // 缩放只在动画结束后重建：双击/捏合动画里每过一档就重建 20MB 位图，
                    // 峰值 Graphics 会涨到 200MB+（真机实测），低端机有 OOM 风险；
                    // 动画期间用双线性拉伸（最多 2× 的短暂模糊），松手后 60ms 内重建回清晰版。
                    (!cam.zoomAnimating && kotlin.math.abs(cam.zoom / c.zoom - 1f) > 0.20f)
                if (!drifted) continue
                val z0 = cam.zoom
                val px0 = cam.panX
                val py0 = cam.panY
                val bmpW = (w + margin * 2f).toInt().coerceAtLeast(1)
                val bmpH = (h + margin * 2f).toInt().coerceAtLeast(1)
                val bitmap = withContext(Dispatchers.Default) {
                    val image = ImageBitmap(bmpW, bmpH)
                    androidx.compose.ui.graphics.Canvas(image).let { offscreen ->
                        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
                            density = cacheDensity,
                            layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
                            canvas = offscreen,
                            size = Size(bmpW.toFloat(), bmpH.toFloat()),
                        ) {
                            val frozenCam = MapCameraState().apply {
                                zoom = z0
                                panX = px0
                                panY = py0
                            }
                            // 位图比视口大 margin：内容按「视口尺寸 + 平移 margin」画，
                            // 于是位图正中就是视口内容正中的那块，贴图时整体回移 margin 即可逐像素对齐。
                            // 不能直接把 Viewport 宽高改成位图尺寸——等比投影的 scale 是
                            // min(w/spanLon, h/spanLat)，宽高一起变大时 scale 会变，晕渲与矢量层会错位
                            //（真机回归：map.png 差异 39%）。
                            translate(left = margin, top = margin) {
                                drawStaticBase(frozenCam, Viewport(bbox, w, h, z0, px0, py0))
                            }
                        }
                    }
                    image
                }
                baseCache = BaseMapCache(bitmap, z0, px0, py0, baseCacheKey)
            }
        }

        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                // iOS 上 Canvas 绘制默认不裁剪，放大的疆域会溢出到相邻的左栏——显式裁剪到自身边界
                .clipToBounds()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, panChange, zoomChange, _ ->
                        // 批次5.1：缩放锚定触点（Google Earth 手感）——k 用钳制后的 zoom 反算，
                        // 触边界时触点不漂移。centroid=C 时退化为 pan*k+panChange（中心锚点）。
                        if (panChange != androidx.compose.ui.geometry.Offset.Zero || zoomChange != 1f) {
                            finishGhostFade()
                            cam.markUserMoved()
                            // 批次B1：手指重新按住就立刻停住惯性，不然会和衰减动画抢 pan
                            cameraJob?.cancel()
                        }
                        val oldZoom = cam.zoom
                        val newZoom = (oldZoom * zoomChange).coerceIn(0.5f, 8f)
                        val k = newZoom / oldZoom
                        cam.zoom = newZoom
                        cam.panX = cam.panX * k + panChange.x + (centroid.x - w / 2f) * (1f - k)
                        cam.panY = cam.panY * k + panChange.y + (centroid.y - h / 2f) * (1f - k)
                        // 批次5.2：先 zoom→pan→clamp，顺序不能反
                        cam.clampPan(bbox, w, h)
                    }
                }
                // 批次B1：只观察不消费——在 Final pass 收位置喂 VelocityTracker，
                // 手指抬起时把速度交给 startFling。放在 transform 之后，拿到的已是消费后的最终位置。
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
                                // 只在「真的拖过」时甩动：单击（samples 少）不会触发
                                cam.markUserMoved()
                                startFling(v.x, v.y)
                            } else if (pressed.size > 1) {
                                // 双指缩放不是甩动，清空样本避免抬指时误判
                                samples = 0
                                tracker.resetTracking()
                            }
                        }
                    }
                }
                .pointerInput(markers, vp, onMapClick, showMarkers, density) {
                    // review-map P2：双击误触 onTap（寻址一击扣两题）修复——
                    // 同时提供 onDoubleTap 后 Compose 会等双击超时再判定，双击不再算两次单击；
                    // 双击锚定触点放大 1.6×（Google Earth 手感），pan 同步缩放使触点不动。
                    detectTapGestures(
                        // 批次B2：双击从「瞬间跳 1.6×」改为弹簧动画（锚定触点，逐帧推 pan）
                        onDoubleTap = { offset: Offset ->
                            cam.markUserMoved()
                            animateZoomBy(offset, 1.6f)
                        },
                        // 批次B3：长按出「这里是什么」小卡（命中地标则带地标，否则经纬度）
                        onLongPress = { offset: Offset ->
                            val radiusPx = with(density) { 24.dp.toPx() }
                            val hit = if (showMarkers) hitTestMarker(markers, vp, offset.x, offset.y, radiusPx) else null
                            val (lon, lat) = vp.fromScreen(offset.x, offset.y)
                            onLongPress?.invoke(MapLongPress(offset.x, offset.y, hit, lon, lat))
                        },
                        onTap = { offset: Offset ->
                            // review P1-11：命中半径按 dp 换算（density=3 时 56px 仅 18.7dp，不达 48dp）
                            val radiusPx = with(density) { 24.dp.toPx() } // 24dp 半径 = 48dp 直径
                            val hit = if (showMarkers) hitTestMarker(markers, vp, offset.x, offset.y, radiusPx) else null
                            if (hit != null) {
                                onMarkerClick(hit)
                            } else if (onMapClick != null) {
                                val (lon, lat) = vp.fromScreen(offset.x, offset.y)
                                onMapClick(lon, lat)
                            }
                        },
                    )
                }
        ) {
            drawRect(paper)
            if (snapshot == null) return@Canvas
            // 静态底图：有缓存就一次贴图（手柄就是整张纹理），没缓存（首帧/重建中）先按矢量直接画。
            val cachedBase = baseCache
            if (cachedBase != null) {
                val k = anchorZoomOf(cachedBase, cam)
                // 位图比视口四周各大 BASE_CACHE_MARGIN，正常平移只用到「已经画好」的边距，
                // 不会出现纸色空带；边距快用完时后台重建一次。
                val margin = BASE_CACHE_MARGIN
                val dx = w / 2f * (1f - k) + cam.panX - cachedBase.panX * k - margin * k
                val dy = h / 2f * (1f - k) + cam.panY - cachedBase.panY * k - margin * k
                drawImage(
                    cachedBase.bitmap,
                    dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
                    dstSize = IntSize(
                        ((w + margin * 2f) * k).roundToInt().coerceAtLeast(1),
                        ((h + margin * 2f) * k).roundToInt().coerceAtLeast(1),
                    ),
                    // 平移时 k=1 是逐像素对齐；缩放中使用双线性重采样（默认 Low），
                    // 比近邻平滑、比高质量便宜，且位图重建后立刻恢复清晰。
                    filterQuality = FilterQuality.Low,
                )
            } else {
                drawStaticBase(cam, vp)
            }

            // 残影（前朝边界虚线）不进缓存：它只在启动后 1.2s 内淡出（见 ghostAlpha），
            // 放进缓存会让缓存 key 每 200ms 变一次、反复重渲染 20MB 位图；
            // 单独一条合批路径逐帧画只多一次 drawPath，且能保证淡出每一帧都精确。
            if (layers.ghost && ghostAlpha > 0.01f) {
                val (ghostList, ghostBounds) = ghostPaths
                drawCachedPaths(ghostList, cam, w, h, strokeOnly = true,
                    color = AtlasColors.Cinnabar.copy(alpha = ghostAlpha), dash = true,
                    cull = ghostBounds != null, pathBounds = ghostBounds)
            }

            // UX H3：行迹连线 + 编号图钉
            if (journeyStops.size >= 2) {
                val pts = journeyStops.mapNotNull { s ->
                    if (s.coord.size >= 2) {
                        val (px, py) = vp.toScreen(s.coord[0], s.coord[1])
                        Offset(px, py)
                    } else null
                }
                for (i in 0 until pts.size - 1) {
                    drawLine(
                        color = AtlasColors.Cinnabar.copy(alpha = 0.7f),
                        start = pts[i], end = pts[i + 1],
                        strokeWidth = 3f,
                    )
                }
                pts.forEachIndexed { i, pt ->
                    val active = i == activeStopIndex
                    drawCircle(
                        color = if (active) AtlasColors.Cinnabar else AtlasColors.Paper,
                        radius = if (active) 16f else 13f,
                        center = pt,
                    )
                    drawCircle(AtlasColors.Cinnabar, radius = 13f, center = pt, style = Stroke(width = 2f))
                }
            }

            // 寻址揭晓：落针 → 目标虚线（朱砂），落针点（水色）与目标圈（朱砂）。
            if (quizPin != null && quizTarget != null) {
                val pinPt = vp.toScreen(quizPin.first, quizPin.second).let { Offset(it.first, it.second) }
                val targetPt = vp.toScreen(quizTarget.first, quizTarget.second).let { Offset(it.first, it.second) }
                val dashed = Path().apply {
                    moveTo(pinPt.x, pinPt.y)
                    lineTo(targetPt.x, targetPt.y)
                }
                drawPath(
                    dashed,
                    AtlasColors.Cinnabar,
                    style = Stroke(width = 1.8f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
                )
                drawCircle(AtlasColors.Paper, radius = 8f, center = pinPt)
                drawCircle(AtlasColors.Water, radius = 5.5f, center = pinPt)
                drawCircle(AtlasColors.Paper, radius = 9f, center = targetPt)
                drawCircle(AtlasColors.Cinnabar, radius = 6f, center = targetPt)
            }

            // 多人并看：N 轨分色折线 + 图钉；交汇站画金色双圈，当前站放大。
            // 颜色统一取主题 token，人数超过色板时循环。
            if (journeyTracks.size >= 2) {
                val activeKey = journeySteps.getOrNull(activeJourneyStep)?.key
                val sharedKeys = journeySteps.filter { it.shared }.map { it.key }.toSet()
                val palette = AtlasColors.MultiTrackPalette
                journeyTracks.forEachIndexed { ti, track ->
                    val color = palette[ti % palette.size]
                    val points = track.stops.mapNotNull { s ->
                        if (s.coord.size >= 2) vp.toScreen(s.coord[0], s.coord[1]).let { Offset(it.first, it.second) }
                        else null
                    }
                    for (i in 0 until points.size - 1) {
                        drawLine(color = color.copy(alpha = 0.75f), start = points[i], end = points[i + 1], strokeWidth = 3f)
                    }
                    points.forEach { pt ->
                        drawCircle(color = AtlasColors.Paper, radius = 11f, center = pt)
                        drawCircle(color = color, radius = 11f, center = pt, style = Stroke(width = 2f))
                    }
                }
                journeySteps.forEach { step ->
                    if (step.stop.coord.size < 2) return@forEach
                    val (px, py) = vp.toScreen(step.stop.coord[0], step.stop.coord[1])
                    val center = Offset(px, py)
                    val active = step.key == activeKey
                    if (step.shared) {
                        drawCircle(color = AtlasColors.Gold, radius = if (active) 17f else 14f, center = center)
                        drawCircle(color = AtlasColors.Paper, radius = 8f, center = center)
                        drawCircle(color = AtlasColors.Gold, radius = 8f, center = center, style = Stroke(width = 2f))
                    } else if (active) {
                        drawCircle(color = AtlasColors.Cinnabar, radius = 14f, center = center)
                    }
                }
            }

            // 事件行迹：按每站自带的 fromCoord/via 画来路，按 prongs 画合围支路。
            // 不能把同阵营站点按时间连成折线——唐军今天潼关、明天成都，中间并没有一条直线。
            if (eventStops.isNotEmpty()) {
                val palette = AtlasColors.MultiTrackPalette
                fun campColor(key: String): Color {
                    val idx = eventCamps.indexOfFirst { it.key == key }
                    return eventCamps.getOrNull(idx)?.color?.let { parseTint(it) }
                        ?: palette[(if (idx < 0) 0 else idx) % palette.size]
                }
                fun project(coord: List<Double>): Offset? =
                    if (coord.size >= 2) vp.toScreen(coord[0], coord[1]).let { Offset(it.first, it.second) }
                    else null
                fun stroke(points: List<Offset>, color: Color, width: Float, alpha: Float) {
                    for (k in 0 until points.size - 1) {
                        // 纸色描边打底：秦军的朱砂路线压在朱砂疆域上会看不见（真机截图实证）
                        drawLine(
                            color = AtlasColors.Paper.copy(alpha = 0.78f),
                            start = points[k], end = points[k + 1], strokeWidth = width + 2.5f,
                        )
                        drawLine(color = color.copy(alpha = alpha), start = points[k], end = points[k + 1], strokeWidth = width)
                    }
                }
                eventStops.forEachIndexed { i, stop ->
                    // 逐站展开：未走到的站不画路线/圆点，否则第一站就把整场战役的
                    // 攻守路线全部摊开，推进失去意义。取景仍按整条故事 bbox，保留地理上下文。
                    if (activeEventStop >= 0 && i > activeEventStop) return@forEachIndexed
                    val color = campColor(stop.camp)
                    val end = project(stop.coord)
                    if (end != null) {
                        val incoming = buildList {
                            project(stop.fromCoord)?.let { add(it) }
                            stop.via.forEach { v -> project(v)?.let { add(it) } }
                            add(end)
                        }
                        if (incoming.size >= 2) stroke(incoming, color, width = 3.5f, alpha = 0.8f)
                        stop.prongs.forEach { p ->
                            val prongPts = buildList {
                                project(p.fromCoord)?.let { add(it) }
                                p.via.forEach { v -> project(v)?.let { add(it) } }
                                add(end)
                            }
                            if (prongPts.size >= 2) stroke(prongPts, campColor(p.camp), width = 2f, alpha = 0.55f)
                        }
                        val active = i == activeEventStop
                        drawCircle(AtlasColors.Paper, radius = if (active) 12f else 8f, center = end)
                        drawCircle(color, radius = if (active) 12f else 8f, center = end, style = Stroke(width = 2.5f))
                        if (active) drawCircle(AtlasColors.Gold, radius = 18f, center = end, style = Stroke(width = 3f))
                    }
                }
            }

            // 地标：城市（墨点）、关隘（赭金方块）、事件（朱砂点），选中的加外圈
            // 寻址盲猜模式（showMarkers=false）不画地标，避免泄漏答案
            // review-map P2 地名避让：先画所有点并收集待标 anchors，统一 resolveLabelBoxes
            // 后再画标签，避免中原放大后 87 城池标签互压。
            val labelAnchors = mutableListOf<LabelAnchor>()
            // 与 labelAnchors 一一对应的文字/样式/是否要底衬：
            // 政权名是「纸上题字」（无底衬、带纸色柔影），地名是「小签」（有底衬），两者不能同款。
            val labelTexts = mutableListOf<String>()
            val labelStyles = mutableListOf<TextStyle>()
            val labelBoxed = mutableListOf<Boolean>()

            // 政权名（秦/楚/齐…）：网页版最显眼的一层，移动端此前完全没有——
            // 有七块不同颜色的地盘却不说这是哪个国，用户看不出「这一年谁在这里」。
            // 坐标用上游给的 anchor（政权重心），字号按 role 分主次，优先级 -1 高于关隘/城池。
            // H17：只遍历政权面。政区面也有 title/anchor（「京畿路」），混进来会在放大后
            // 被当成国名写在图上。
            val labelHalo = Shadow(color = paper, offset = Offset.Zero, blurRadius = 5f)
            // 缩放动画期间不出标签：每帧重排文字实测占 UI 段 3.3ms/帧（见 MapCameraState.zoomAnimating）。
            val showLabels = layers.labels && !cam.zoomAnimating
            if (showLabels && layers.territory) {
                RegionLayer.polities(snapshot).forEach { f ->
                    val p = f.properties
                    val title = p.title ?: return@forEach
                    val anchor = p.anchor ?: return@forEach
                    if (anchor.size < 2) return@forEach
                    val isMain = p.role == "main"
                    // 次要政权（七雄里的陪衬国、羁縻州）在首屏只留名字容易糊，放大到 2.4× 再标
                    if (!isMain && cam.zoom < 2.4f) return@forEach
                    val rawTint = parseTint(p.tint) ?: AtlasColors.Ink
                    // 深色下上游的深墨色（秦 #3d3934、魏 #7a4988）压在暗底上读不出来，按纸色提亮
                    val tint = polityLabelInk(rawTint, darkUi)
                    val style = TextStyle(
                        fontSize = if (isMain) 15.sp else 12.sp,
                        fontWeight = if (isMain) FontWeight.Medium else FontWeight.Normal,
                        color = tint.copy(alpha = 0.92f),
                        shadow = labelHalo,
                    )
                    val (ax, ay) = vp.toScreen(anchor[0], anchor[1])
                    val measured = textMeasurer.measure(title, style)
                    val tw = measured.size.width.toFloat()
                    // 把锚点当成「文字中心」：先左移半个字宽，避让算法仍按自己的四向候选摆放
                    labelAnchors.add(
                        LabelAnchor(
                            x = ax - tw / 2f, y = ay, radius = 0f, priority = -1,
                            // 盒宽含 padding：绘制处会减回去，否则每行标签右侧被削掉 6px
                            textWidth = tw + LABEL_PAD_X * 2, textHeight = measured.size.height.toFloat(),
                        )
                    )
                    labelTexts.add(title)
                    labelStyles.add(style)
                    labelBoxed.add(false)
                }
            }

            // H17：政区名（路/道/省/布政使司…）。只在放大到 2.2×、且是一级政区时才写，
            // 优先级排在地名之后（2 > 关隘 0 / 城池 1），挤不下时先让政区名让位——
            // 「应天府在哪」比「这是京畿路」更常被问。
            if (showLabels && layers.regions) {
                val capStyle = TextStyle(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal,
                    color = (if (darkUi) AtlasColors.Paper else AtlasColors.Ink).copy(alpha = 0.62f),
                    shadow = labelHalo,
                )
                RegionLayer.captioned(snapshot, cam.zoom).forEach { f ->
                    val p = f.properties
                    val title = p.title ?: return@forEach
                    val anchor = p.anchor ?: return@forEach
                    if (anchor.size < 2) return@forEach
                    val (ax, ay) = vp.toScreen(anchor[0], anchor[1])
                    val measured = textMeasurer.measure(title, capStyle)
                    val tw = measured.size.width.toFloat()
                    labelAnchors.add(
                        LabelAnchor(
                            x = ax - tw / 2f, y = ay, radius = 0f, priority = 2,
                            textWidth = tw + LABEL_PAD_X * 2, textHeight = measured.size.height.toFloat(),
                        )
                    )
                    labelTexts.add(title)
                    labelStyles.add(capStyle)
                    labelBoxed.add(false)
                }
            }

            if (showMarkers && layers.markers) markers.forEach { m ->
                val (x, y) = vp.toScreen(m.lon, m.lat)
                val base = when (m.kind) {
                    MapMarker.Kind.CITY -> AtlasColors.Ink.copy(alpha = 0.7f)
                    MapMarker.Kind.PASS -> AtlasColors.Gold
                    MapMarker.Kind.EVENT -> AtlasColors.Cinnabar
                }
                // 圆点整体收小一档：87 座城池在中原铺开时，7px 的黑点会连成一片「墨渍」，
                // 与网页版「小点 + 名字」的克制感差得远；点是定位用的，不该抢疆域色的戏
                val r = when (m.kind) {
                    MapMarker.Kind.CITY -> 5.5f
                    MapMarker.Kind.PASS -> 7f
                    MapMarker.Kind.EVENT -> 5f
                }
                if (m.id == selectedId) {
                    drawCircle(Color.White, radius = r + 6f, center = Offset(x, y))
                    drawCircle(base, radius = r + 4f, center = Offset(x, y), alpha = 0.35f)
                }
                when (m.kind) {
                    MapMarker.Kind.PASS -> drawRect(
                        base, topLeft = Offset(x - r, y - r), size = Size(r * 2, r * 2)
                    )
                    else -> drawCircle(base, radius = r, center = Offset(x, y))
                }
                // 视觉精修：地名标注（设计第3节）
                // - 默认缩放：只标事件/关隘（数量少、分散），加半透明底衬避免与地图糊在一起
                // - 放大≥3.5×：再标注全部城池（此时分散得开，不会挤成一团）
                val shouldLabel = showLabels && m.label.isNotBlank() && when {
                    m.kind != MapMarker.Kind.CITY -> true   // 事件/关隘：首屏就标
                    else -> cam.zoom > 3.5f                  // 城池：放大才标
                }
                if (shouldLabel) {
                    // 宽高都来自实测：宽曾硬编码 12f*字数（density=3 下低估一半），
                    // 高曾硬编码 19px（11.sp 中文在 420dpi 约 40px）→ 文字被裁成横条、
                    // 地名读不出来，而 golden 只比像素把裁字冻结成了基准。两个都不许再写常量。
                    val style = if (m.kind == MapMarker.Kind.PASS) passLabelStyle else labelStyle
                    val measured = textMeasurer.measure(m.label, style)
                    labelAnchors.add(
                        LabelAnchor(
                            x = x, y = y, radius = r,
                            priority = if (m.kind == MapMarker.Kind.CITY) 1 else 0,
                            textWidth = measured.size.width + LABEL_PAD_X * 2,
                            textHeight = measured.size.height.toFloat(),
                        )
                    )
                    labelTexts.add(m.label)
                    labelStyles.add(style)
                    labelBoxed.add(true)
                }
            }
            // 避让后统一绘制：null=放弃该标签；事件/关隘优先占位，城池让位
            val placedLabels = if (labelAnchors.isNotEmpty()) {
                resolveLabelBoxes(labelAnchors, size.width, size.height, labelObstacles)
            } else emptyList()
            placedLabels.forEachIndexed { i, box ->
                if (box == null) return@forEachIndexed
                // labelTexts/labelStyles/labelBoxed 与 labelAnchors/placedLabels 一一对应（同一收集顺序）
                val label = labelTexts[i]
                val style = labelStyles[i]
                // 半透明宣纸底衬只给地名小签；政权名是「纸上题字」，加了方块会像贴上去的标签
                if (labelBoxed[i]) {
                    drawRoundRect(
                        color = paper.copy(alpha = 0.82f),
                        topLeft = Offset(box.x, box.y),
                        size = Size(box.w, box.h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f),
                    )
                }
                drawText(
                    textMeasurer = textMeasurer,
                    text = label,
                    style = style,
                    topLeft = Offset(box.x + LABEL_PAD_X, box.y + LABEL_PAD_Y),
                    // 盒尺寸已含 padding，文字按实测尺寸落位，不裁不缩
                    size = Size(box.w - LABEL_PAD_X * 2, box.h - LABEL_PAD_Y * 2),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
                )
            }
        }

        // 批次 H20：比例尺。网页版左下角有一条 `500 km |----|`，移动端此前完全没有——
        // 「这块疆域有多大」只能靠对地名的熟悉程度猜。等距投影下 1°≈111.32 km，
        // 东西向再乘 cos(中心纬度)，刻度取 1/2/5 的十次幂（见 ScaleBar）。
        if (showScale) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val maxBarPx = with(density) { 88.dp.toPx() }
            val (barPx, barKm) = ScaleBar.fit(maxBarPx, vp.pixelsPerDegree, vp.centerLat)
            val barWidth = with(density) { barPx.toDp() }
            // 颜色要在组合里取：Canvas 的 draw 块不是 @Composable 上下文
            val barInk = MaterialTheme.colorScheme.onSurfaceVariant
            if (barPx > 8f && barKm > 0.0) {
                Row(
                    Modifier.align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = controlsBottom)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        ScaleBar.label(barKm),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    androidx.compose.foundation.Canvas(Modifier.size(width = barWidth, height = 10.dp)) {
                        val y = size.height / 2f
                        val ink = barInk
                        drawLine(ink, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
                        drawLine(ink, Offset(0f, y - 4f), Offset(0f, y + 4f), strokeWidth = 2f)
                        drawLine(ink, Offset(size.width, y - 4f), Offset(size.width, y + 4f), strokeWidth = 2f)
                    }
                }
            }
        }

        // UX H7：缩放/复位控件 + 手势提示（地图不再只能靠双指盲操）
        // 并看图版传 showControls=false：带子只有百来 dp，按钮会压住路线本身。
        // 2026-12-03 用户真机截图指出「缩放按钮位置不对」：原先是横排三个按钮抬到距底 200dp，
        // 正好悬在地图中部偏右（压着南海诸部的标签），既不像地图控件也不像底栏。
        // 改成 Google Earth / 高德那种**右侧竖排控制轨**：贴着右边缘、落在年份滑轨上方。
        if (showControls) androidx.compose.foundation.layout.Column(
            Modifier.align(Alignment.BottomEnd).padding(end = controlsEnd, bottom = controlsBottom)
                // 实测自身矩形喂给地名避让：标签不许压到 ＋/－/全图 上
                .onGloballyPositioned { zoomRowRect.value = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            // 真机：三个朱砂大药丸（默认 Button 48dp 高 + 24dp 内边距）在地图上非常抢眼，
            // 像三个红色图钉。改成 40dp 高的米纸胶囊——地图才是主角，控件该退到背景里。
            MapControl("＋", wide = false) {
                // 批次5.1：±按钮同步 pan*k 才能让画布中心严格不动；5.2 后钳制
                val old = cam.zoom
                val nz = (old * 1.4f).coerceAtMost(8f)
                val k = nz / old
                cam.zoom = nz; cam.panX *= k; cam.panY *= k
                cam.clampPan(bbox, w, h)
            }
            MapControl("－", wide = false) {
                val old = cam.zoom
                val nz = (old / 1.4f).coerceAtLeast(0.5f)
                val k = nz / old
                cam.zoom = nz; cam.panX *= k; cam.panY *= k
                cam.clampPan(bbox, w, h)
            }
            // 批次5.2：初始为 cover 铺满，「全图」按钮给 contain 全览（zoom=1 整幅 bbox 适配视口）
            MapControl("全图", wide = true) { cam.zoom = 1f; cam.panX = 0f; cam.panY = 0f }
        }
        }
    }
}

/** 地图浮控件：米纸底 + 细边 + 墨色字，40dp 高（触屏下限 40 已是最小可点尺寸附近，配 12dp 间距够用）。 */
@Composable
private fun MapControl(label: String, wide: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    androidx.compose.foundation.layout.Box(
        Modifier
            .size(width = if (wide) 58.dp else 42.dp, height = 40.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (wide) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 批次3.3：把 feature 的全部环构建成「基坐标 Path」（zoom=1/pan=0 的局部像素）。
 * 基坐标 s0 = min(w/spanLon, h/spanLat) 与 zoom 无关；绘制时只做矩阵变换，
 * 避免每帧对所有坐标 toDoubleOrNull + 新建 Path + copy（单快照中位 16734 点的热点）。
 */
/**
 * 基坐标（zoom=1/pan=0）下的单点投影——等价于 Viewport(bbox,w,h,zoom=1).toScreen。
 * 提取为 internal 供数学门禁测试：证明「基坐标 + 矩阵变换」与「Viewport.toScreen」严格一致。
 */
/**
 * 批次5.3：几何签名——把一个 feature 的全部环坐标量化到 0.01° 后拼成字符串，
 * 用于残影 diff（前朝与当朝几何相同则 signature 相等，不画残影）。
 * 顺序敏感（环序/点序变化视为变化），量化到 0.01° 容忍浮点噪声。
 */
internal fun ringSignature(coords: kotlinx.serialization.json.JsonElement): String =
    GeoJsonDecoder.allRings(coords).joinToString("|") { ring ->
        ring.joinToString(";") { (lon, lat) ->
            "${(lon * 100).toInt()},${(lat * 100).toInt()}"
        }
    }

private fun buildBasePaths(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    close: Boolean = true,
    simplifyTol: Float = 0f,
): List<Path> {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(), h / (maxLat - minLat).coerceAtLeast(0.001).toFloat())
    val halfW = w / 2f
    val halfH = h / 2f
    val out = ArrayList<Path>(features.size)
    for (ft in features) {
        val geom = ft.geometry ?: continue
        // 直接消费后台预解码的扁平 DoubleArray，零 JsonElement 遍历与 Pair 装箱
        for (ring in geom.flatRings()) {
            if (ring.size < 6) continue
            // 投影到基坐标像素，必要时先降顶点（DP），再进 Path。
            val px = FloatArray(ring.size)
            var i = 0
            while (i + 1 < ring.size) {
                px[i] = halfW + ((ring[i] - midLon) * s0).toFloat()
                px[i + 1] = halfH - ((ring[i + 1] - midLat) * s0).toFloat()
                i += 2
            }
            val pts = if (simplifyTol > 0f) simplifyRingPx(px, simplifyTol) else px
            val path = Path()
            var k = 0
            while (k + 1 < pts.size) {
                if (k == 0) path.moveTo(pts[k], pts[k + 1]) else path.lineTo(pts[k], pts[k + 1])
                k += 2
            }
            if (pts.size >= 4) {
                if (close) path.close()
                out.add(path)
            }
        }
    }
    return out
}

/**
 * Douglas-Peucker 简化：输入/输出都是 x,y 交替的像素数组，[tolerance] 为像素误差。
 * 保留首尾点，只丢「离弦距离 < tolerance」的中间点；纯 CPU、只在路径缓存重建时跑。
 */
private fun simplifyRingPx(points: FloatArray, tolerance: Float): FloatArray {
    val n = points.size / 2
    if (n < 3) return points
    val keep = BooleanArray(n)
    keep[0] = true
    keep[n - 1] = true
    val stack = ArrayDeque<IntArray>()
    stack.addLast(intArrayOf(0, n - 1))
    val tol2 = tolerance * tolerance
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        if (b <= a + 1) continue
        val ax = points[a * 2]; val ay = points[a * 2 + 1]
        val bx = points[b * 2]; val by = points[b * 2 + 1]
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        var best = -1
        var bestD = tol2
        for (i in a + 1 until b) {
            val px = points[i * 2]; val py = points[i * 2 + 1]
            val d: Float
            if (len2 == 0f) {
                val ex = px - ax; val ey = py - ay
                d = ex * ex + ey * ey
            } else {
                val t = ((px - ax) * dx + (py - ay) * dy) / len2
                val cx = ax + dx * t.coerceIn(0f, 1f)
                val cy = ay + dy * t.coerceIn(0f, 1f)
                val ex = px - cx; val ey = py - cy
                d = ex * ex + ey * ey
            }
            if (d > bestD) { bestD = d; best = i }
        }
        if (best >= 0) {
            keep[best] = true
            stack.addLast(intArrayOf(a, best))
            stack.addLast(intArrayOf(best, b))
        }
    }
    var kept = 0
    for (k in 0 until n) if (keep[k]) kept++
    val out = FloatArray(kept * 2)
    var j = 0
    for (k in 0 until n) if (keep[k]) {
        out[j++] = points[k * 2]
        out[j++] = points[k * 2 + 1]
    }
    return out
}

/**
 * 合并版 [buildBasePaths]：把整组的环写进**一个** Path，供 drawCachedPaths 一次画完。
 *
 * 为什么需要：Skia 在 RenderThread 上按 Path 做描边化/填充化简，每条 Path 都要
 * SkStroke::strokePath + SkPathRef::Editor + GrShape::simplify 并分配临时 SkPath。
 * 真机 simpleperf（只开「水系」平移）里 RenderThread 47% 采样落在这些路径操作上，
 * 而水系一帧要画 62 湖泊 + 198 河流 = 260 次 stroke。合并后同样顶点只进一次 stroke 管线。
 * 前提：调用点都已按「同色 + 同线宽」分组；闭合面保留各环方向（NonZero 填充的洞不会被填死）。
 */
private fun buildMergedPath(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    close: Boolean = false,
): Path? {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(), h / (maxLat - minLat).coerceAtLeast(0.001).toFloat())
    val halfW = w / 2f
    val halfH = h / 2f
    var path: Path? = null
    for (ft in features) {
        val geom = ft.geometry ?: continue
        for (ring in geom.flatRings()) {
            if (ring.size < 6) continue
            val p = path ?: Path().also { path = it }
            var i = 0
            while (i + 1 < ring.size) {
                val x = halfW + ((ring[i] - midLon) * s0).toFloat()
                val y = halfH - ((ring[i + 1] - midLat) * s0).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                i += 2
            }
            if (close) p.close()
        }
    }
    return path
}

/** 一组同色疆域（同一政权）：合批后一次画完，主角政权排在最后压在上面。 */
private data class TerritoryGroup(
    val color: Color,
    val isMain: Boolean,
    val isNeighbor: Boolean = false,
    val paths: List<Path>,
    /**
     * 视口裁剪用 AABB，构建期与 paths 一起算好。
     * 每帧对每个大边界多边形调 `path.getBounds()` 要重扫全部顶点，
     * 比裁剪省下来的还贵——所以界必须缓存。
     */
    val bounds: List<Rect> = emptyList(),
)

/**
 * 批次3.3：用矩阵变换绘制缓存的基坐标 Path——translate(pan) 后围绕画布中心 scale(zoom)。
 * 这与 Viewport.toScreen 完全等价：screen = center + (base − center)*zoom + pan。
 * 线宽/虚线除以 zoom，保证放大后视觉线宽恒定（1.5px / 8-6px）。
 *
 * fillAlpha/strokeAlpha 可调：疆域要按政权角色分轻重（主角 0.30/0.88），
 * 湖泊只需轻填（0.20/0.35），不能所有面图层共用同一组不透明度。
 */
/**
 * 一组「基坐标 Path + 各 Path 的 AABB」。
 * bounds 为 null 表示这一组是**整幅合并路径**（低缩放时的合批快路径）：
 * 合并后 AABB 就是全图，视口裁剪没有意义，所以只对未合并的分组做裁剪。
 */
private typealias PathSet = Pair<List<Path>, List<Rect>?>

/**
 * 按缩放桶选择「合批」还是「逐要素 + 视口裁剪」：
 * - 低缩放（<1.6×）整幅都在屏内，逐要素裁剪省不下东西，合并成 1 条路径把 draw call
 *   从几百次降到几次，这是真机平移/水系降耗的主要来源；
 * - 高缩放时屏内只剩少数要素，合并路径反而会把屏外几百个环一起描边化（双击缩放 30ms 的
 *   主因），所以改回逐要素 Path 并交给视口裁剪。
 */
private fun buildPathSet(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    simplifyTol: Float,
    close: Boolean,
    merge: Boolean,
): PathSet {
    if (merge) return listOfNotNull(buildMergedPath(features, w, h, bbox, close)) to null
    val paths = buildBasePaths(features, w, h, bbox, close = close, simplifyTol = simplifyTol)
    return paths to paths.map { it.getBounds() }
}

/** 基坐标 AABB 经「平移 + 中心等比缩放」后的屏幕矩形是否与视口相交（相机无旋转）。 */
private fun inViewportRect(b: Rect, cam: MapCameraState, w: Float, h: Float, padPx: Float): Boolean {
    if (b.isEmpty) return false
    val z = cam.zoom
    val left = w / 2f + (b.left - w / 2f) * z + cam.panX
    val right = w / 2f + (b.right - w / 2f) * z + cam.panX
    val top = h / 2f + (b.top - h / 2f) * z + cam.panY
    val bottom = h / 2f + (b.bottom - h / 2f) * z + cam.panY
    return left < w + padPx && right > -padPx && top < h + padPx && bottom > -padPx
}

private fun DrawScope.drawCachedPaths(
    paths: List<Path>,
    cam: MapCameraState,
    w: Float,
    h: Float,
    strokeOnly: Boolean,
    color: Color,
    lineWidth: Float = 1.5f,
    dash: Boolean = false,
    fillAlpha: Float = 0.24f,
    strokeAlpha: Float = 0.4f,
    strokeColor: Color = color,
    cull: Boolean = false,
    pathBounds: List<Rect>? = null,
) {
    if (paths.isEmpty()) return
    val z = cam.zoom
    // 视口裁剪：相机只有平移+等比缩放（无旋转），基坐标 AABB 变换后仍是 AABB，
    // 与视口求交即可跳过屏幕外的路径。放大后疆域/地标只有少数在屏内，
    // 省掉的是每帧 Skia 描边化/填充的 CPU（RenderThread）与 GPU 光栅，
    // 真机双击缩放正是被这些屏幕外多边形拖到 30ms/帧。
    val padPx = lineWidth + 2f
    val viewLeft = -padPx
    val viewTop = -padPx
    val viewRight = w + padPx
    val viewBottom = h + padPx
    fun inViewport(index: Int): Boolean {
        if (!cull) return true
        val b = pathBounds?.getOrNull(index) ?: paths[index].getBounds()
        return inViewportRect(b, cam, w, h, padPx)
    }
    translate(left = cam.panX, top = cam.panY) {
        scale(scale = z, pivot = Offset(w / 2f, h / 2f)) {
            if (strokeOnly) {
                val effect = if (dash) PathEffect.dashPathEffect(floatArrayOf(8f / z, 6f / z)) else null
                val style = Stroke(width = lineWidth / z, pathEffect = effect)
                for (i in paths.indices) if (inViewport(i)) drawPath(paths[i], color, style = style)
            } else {
                val style = Stroke(width = lineWidth / z)
                for (i in paths.indices) {
                    if (!inViewport(i)) continue
                    drawPath(paths[i], color.copy(alpha = fillAlpha))
                    drawPath(paths[i], strokeColor.copy(alpha = strokeAlpha), style = style)
                }
            }
        }
    }
}

/**
 * 静态底图层缓存的快照：位图 + 渲染时的相机锚点。
 *
 * 真机实测（Pixel 6，release）：纯矢量每帧平移 ~17–20ms（GPU 光栅 10–12ms + RenderThread 合批）；
 * 贴上整张位图后主线程只剩一次 drawImage，GPU 只需采样一张纹理。
 */
private class BaseMapCache(
    val bitmap: ImageBitmap,
    val zoom: Float,
    val panX: Float,
    val panY: Float,
    /** 渲染时的 baseCacheKey；轮询循环用它发现「图层/快照变了」并强制重建。 */
    val key: String,
)

/**
 * 静态底图缓存四周多渲染的边距（像素）。平移只消耗边距、不重画，边距快用完时重建；
 * 取 260px 是「一个猛甩手势的位移量级」，再大只会白占内存（位图内存 = (w+2m)(h+2m)×4B）。
 */
private const val BASE_CACHE_MARGIN = 260f

private fun anchorZoomOf(cache: BaseMapCache, cam: MapCameraState): Float =
    (cam.zoom / cache.zoom).coerceIn(0.05f, 20f)

