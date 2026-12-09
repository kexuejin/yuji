package app.yuji.atlas.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 地图相机状态（缩放/平移）。由 AppState 持有，切页签/旋转不丢失（交互 M5）。
 * 默认 zoom=-1 表示尚未初始化，首次按屏幕宽高比决定初始值。
 */
class MapCameraState {
    var zoom: Float by mutableStateOf(-1f)
    var panX: Float by mutableStateOf(0f)
    var panY: Float by mutableStateOf(0f)

    /**
     * 用户是否手动动过镜头（拖动/双指缩放/双击）。
     *
     * 并看折带据此决定要不要露出「复位」：初始取景由 fitToBbox 自动完成，
     * 一进来就摆一个复位按钮纯属噪音；只有用户把路线拖丢后才需要一个回去的路。
     * 自动取景写回相机时清零，避免「复位后又立刻显示复位」。
     */
    var userMoved: Boolean by mutableStateOf(false)
        private set

    /**
     * 双击缩放的弹簧动画进行中。
     *
     * 为什么单独标记：缩放动画每帧都要重排地名（字号/候选标签集随 zoom 变），
     * 真机实测把单帧 UI 段从 ~1ms 抬到 ~3.3ms、总帧时 ~30ms（33fps）。
     * 动画期间先不画标签（Google Maps 同款行为：停下再出字），是性价比最高的一刀。
     */
    var zoomAnimating: Boolean by mutableStateOf(false)

    /** 一次性点位聚焦请求（AI 引文/实体高亮回跳时驱动地图平滑居中，消费后由 AtlasMapView 清空）。 */
    var focusRequest: CameraFocusRequest? by mutableStateOf(null)

    fun focusOn(lon: Double, lat: Double, minZoom: Float = 2.4f) {
        val nextToken = (focusRequest?.token ?: 0L) + 1L
        focusRequest = CameraFocusRequest(lon = lon, lat = lat, minZoom = minZoom, token = nextToken)
    }

    fun clearFocusRequest() { focusRequest = null }

    fun markUserMoved() { userMoved = true }

    fun clearUserMoved() { userMoved = false }

    fun reset() { zoom = -1f; panX = 0f; panY = 0f; userMoved = false; focusRequest = null }

    /**
     * 工具列放大/缩小：与地图自带控制轨同一算法——缩放围绕画布中心，pan 同比放大，
     * 否则一缩放视野就整体漂移。zoom 尚未由地图初始化时（-1f）不做任何事。
     */
    fun zoomBy(factor: Float) {
        if (zoom <= 0f) return
        val next = (zoom * factor).coerceIn(0.5f, 8f)
        val k = next / zoom
        zoom = next
        panX *= k
        panY *= k
        userMoved = true
    }

    /** 工具列「复位全图」：等价于地图自带控制轨的「全图」按钮。 */
    fun resetView() {
        zoom = 1f
        panX = 0f
        panY = 0f
        userMoved = false
    }

    /**
     * 批次5.2：平移钳制——等比投影下疆域内容尺寸 contentW/H = span*s0*zoom，
     * pan 只能在超出视口的部分内移动，避免拖出纸底留白。内容小于视口时钳到 0（自动回中）。
     * bbox=[minLon,minLat,maxLon,maxLat]，w/h 为视口像素。
     */
    fun clampPan(bbox: List<Double>, w: Float, h: Float) {
        val (cx, cy) = clampPanValues(bbox, zoom, panX, panY, w, h)
        panX = cx
        panY = cy
    }
}

/** 地图单点聚焦请求。 */
data class CameraFocusRequest(
    val lon: Double,
    val lat: Double,
    val minZoom: Float = 2.4f,
    val token: Long = 0L,
)

/** 纯函数：给定世界盒、缩放与视口尺寸，返回钳制后的 (panX, panY)，避免拖出纸底留白。 */
fun clampPanValues(
    bbox: List<Double>,
    zoom: Float,
    panX: Float,
    panY: Float,
    w: Float,
    h: Float,
): Pair<Float, Float> {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val spanLon = (maxLon - minLon).coerceAtLeast(0.001).toFloat()
    val spanLat = (maxLat - minLat).coerceAtLeast(0.001).toFloat()
    val s0 = minOf(w / spanLon, h / spanLat)
    val maxX = ((spanLon * s0 * zoom - w) / 2f).coerceAtLeast(0f)
    val maxY = ((spanLat * s0 * zoom - h) / 2f).coerceAtLeast(0f)
    return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
}

/** fitToBbox 的结果：直接可写回 MapCameraState。 */
data class CameraFit(val zoom: Float, val panX: Float, val panY: Float)

/**
 * 把相机平滑居中到单个经纬度点（AI 载籍引文/正文实体点击回跳地图用），
 * 结果已按 [world] 做边界钳制，不会露出纸底留白。
 */
fun centerOnPoint(
    world: List<Double>,
    lon: Double,
    lat: Double,
    targetZoom: Float,
    w: Float,
    h: Float,
): CameraFit {
    val wMinLon = world.getOrElse(0) { 58.0 }
    val wMinLat = world.getOrElse(1) { 2.0 }
    val wMaxLon = world.getOrElse(2) { 152.0 }
    val wMaxLat = world.getOrElse(3) { 62.0 }
    val wSpanLon = (wMaxLon - wMinLon).coerceAtLeast(0.001).toFloat()
    val wSpanLat = (wMaxLat - wMinLat).coerceAtLeast(0.001).toFloat()
    val s0 = minOf(w / wSpanLon, h / wSpanLat)
    val zoom = targetZoom.coerceIn(1f, 8f)
    val scale = s0 * zoom
    val wMidLon = (wMinLon + wMaxLon) / 2.0
    val wMidLat = (wMinLat + wMaxLat) / 2.0
    val rawPanX = -((lon - wMidLon) * scale).toFloat()
    val rawPanY = ((lat - wMidLat) * scale).toFloat()
    val (clampedX, clampedY) = clampPanValues(world, zoom, rawPanX, rawPanY, w, h)
    return CameraFit(zoom = zoom, panX = clampedX, panY = clampedY)
}

/**
 * 把相机调到刚好框住 [target]（缩放 + 平移），供「多人并看」进场景时取景。
 *
 * 为什么需要：并看的人跨半个亚洲（李白 碎叶城 75°E → 苏州 120°E），默认视野是 cover 铺满，
 * 竖屏横向只露出约 27° 经度，路线大半在画面外，用户点开并看只看到一两段线。
 *
 * 数学与 [Viewport] 严格对齐：scale = min(w/spanLon, h/spanLat) * zoom，
 * x = w/2 + (lon - midLon) * scale + panX，y = h/2 - (lat - midLat) * scale + panY。
 * 取景后整条线需要塞进视口，因此纵向可能露出纸底（这与「地图铺满」的默认 cover 不同——
 * 属于并看场景下「先看全路线」的取舍，退出并看不改回）。
 *
 * zoom 夹在 [1f, 16f]：小于 1 会把 bbox 缩到视口里露白边，大于 16 又看不清。
 */
fun fitToBbox(
    world: List<Double>,
    target: List<Double>,
    w: Float,
    h: Float,
    margin: Float = 0.86f,
): CameraFit {
    val wMinLon = world.getOrElse(0) { 58.0 }
    val wMinLat = world.getOrElse(1) { 2.0 }
    val wMaxLon = world.getOrElse(2) { 152.0 }
    val wMaxLat = world.getOrElse(3) { 62.0 }
    val wSpanLon = (wMaxLon - wMinLon).coerceAtLeast(0.001).toFloat()
    val wSpanLat = (wMaxLat - wMinLat).coerceAtLeast(0.001).toFloat()

    val tMinLon = target.getOrElse(0) { wMinLon }
    val tMinLat = target.getOrElse(1) { wMinLat }
    val tMaxLon = target.getOrElse(2) { wMaxLon }
    val tMaxLat = target.getOrElse(3) { wMaxLat }
    // 单站/同年多站时 bbox 会退化成一条线：给最小跨度，避免 zoom 被推到上限
    val tSpanLon = (tMaxLon - tMinLon).coerceAtLeast(2.0).toFloat()
    val tSpanLat = (tMaxLat - tMinLat).coerceAtLeast(2.0).toFloat()

    val s0 = minOf(w / wSpanLon, h / wSpanLat)
    val fitScale = minOf(w * margin / tSpanLon, h * margin / tSpanLat)
    val zoom = (fitScale / s0).coerceIn(1f, 16f)
    val scale = s0 * zoom

    val tMidLon = (tMinLon + tMaxLon) / 2.0
    val tMidLat = (tMinLat + tMaxLat) / 2.0
    val wMidLon = (wMinLon + wMaxLon) / 2.0
    val wMidLat = (wMinLat + wMaxLat) / 2.0
    return CameraFit(
        zoom = zoom,
        panX = -((tMidLon - wMidLon) * scale).toFloat(),
        panY = ((tMidLat - wMidLat) * scale).toFloat(),
    )
}
