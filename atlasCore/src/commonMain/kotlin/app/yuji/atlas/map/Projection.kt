package app.yuji.atlas.map

import kotlin.math.*

/**
 * 经纬度 → 屏幕坐标投影（等比 / 不变形）。
 *
 * 旧实现把经度独立拉伸到屏宽、纬度独立拉伸到屏高——不同屏幕宽高比下地图被非等比拉长
 * （真机实测：手机竖屏纵向拉伸 3.82×、iPad 2.18×、横屏手机横向拉伸）。
 * 新实现用单一 scale = min(width/spanLon, height/spanLat) 同时作用于横纵，画布居中留白，
 * 保证 1° 经度与 1° 纬度在图上等长——地图不再变形。toScreen / fromScreen 严格互逆。
 */
class Viewport(
    val bbox: List<Double>,          // [minLon, minLat, maxLon, maxLat]
    val width: Float,
    val height: Float,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    val minLon: Double get() = bbox.getOrElse(0) { 58.0 }
    val minLat: Double get() = bbox.getOrElse(1) { 2.0 }
    val maxLon: Double get() = bbox.getOrElse(2) { 152.0 }
    val maxLat: Double get() = bbox.getOrElse(3) { 62.0 }

    private val spanLon: Double get() = (maxLon - minLon).coerceAtLeast(0.001)
    private val spanLat: Double get() = (maxLat - minLat).coerceAtLeast(0.001)
    private val midLon: Double get() = (minLon + maxLon) / 2.0
    private val midLat: Double get() = (minLat + maxLat) / 2.0

    /** 供比例尺（批次 H20）用：当前视野中心纬度，东西向 1° 的公里数随它变。 */
    val centerLat: Double get() = midLat

    /** 供比例尺用：屏幕上 1 度经纬对应多少像素（横纵同值）。 */
    val pixelsPerDegree: Float get() = scale

    /** 等比缩放（像素/度），横纵共用同一个值——不变形的关键。 */
    private val scale: Float
        get() = minOf(width / spanLon.toFloat(), height / spanLat.toFloat()) * zoom

    fun toScreen(lon: Double, lat: Double): Pair<Float, Float> {
        val s = scale
        val x = width / 2f + ((lon - midLon) * s).toFloat() + panX
        val y = height / 2f - ((lat - midLat) * s).toFloat() + panY // 屏幕 y 向下
        return x to y
    }

    /** 屏幕像素 → 经纬度（toScreen 的严格逆运算），供寻址小游戏「点地图扎针」用。 */
    fun fromScreen(x: Float, y: Float): Pair<Double, Double> {
        val s = scale
        if (s == 0f || !s.isFinite()) return midLon to midLat
        val lon = midLon + (x - panX - width / 2f).toDouble() / s
        val lat = midLat - (y - panY - height / 2f).toDouble() / s
        return lon to lat
    }
}



/**
 * 基坐标（zoom=1 时的屏幕坐标）。缓存 Path 用它构建一次，绘制时按
 * screen = center + (base − center)·zoom + pan 变换即可，无需重建几何。
 * 由 AtlasMapView 迁出，使投影数学可单独测试。
 */
fun baseCoordinate(lon: Double, lat: Double, w: Float, h: Float, bbox: List<Double>): Pair<Float, Float> {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(), h / (maxLat - minLat).coerceAtLeast(0.001).toFloat())
    return (w / 2f + ((lon - midLon) * s0).toFloat()) to (h / 2f - ((lat - midLat) * s0).toFloat())
}
