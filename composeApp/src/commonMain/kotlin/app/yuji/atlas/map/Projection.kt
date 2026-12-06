package app.yuji.atlas.map

import kotlin.math.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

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
        val lon = midLon + (x - panX - width / 2f).toDouble() / s
        val lat = midLat - (y - panY - height / 2f).toDouble() / s
        return lon to lat
    }
}

/**
 * GeoJSON coordinates → 点序列。
 * 修复 review P0-1：旧实现命中首点即 return 且每层父递归都提前返回，导致只收集 1 个点、
 * 所有疆域多边形被 `ring.size < 3` 跳过、地图只剩点位。
 *
 * 数据形状（RFC 7946）：
 *  - Polygon:        [ ring, hole... ]，ring = [ [lon,lat], ... ]
 *  - MultiPolygon:   [ polygon, ... ]，polygon = [ ring, hole... ]
 *  - LineString:     [ [lon,lat], ... ]
 *  - MultiLineString:[ line, ... ]
 */
object GeoJsonDecoder {
    /** 取第一个完整线性环（Polygon 外环 / MultiPolygon 首个 polygon 外环）。 */
    fun firstRing(coords: JsonElement): List<Pair<Double, Double>> {
        val arr = coords as? JsonArray ?: return emptyList()
        return when {
            // Polygon: coordinates[0] 是外环
            isLinearRing(arr) -> readRing(arr)
            // MultiPolygon / MultiLineString: 取第一个子项（其首环）
            arr.isNotEmpty() && arr[0] is JsonArray -> {
                val first = arr[0] as JsonArray
                if (isLinearRing(first)) readRing(first) else firstRing(first)
            }
            else -> emptyList()
        }
    }

    /** 取所有完整线性环（MultiPolygon 的全部 polygon 外环都保留，不丢飞地）。 */
    fun allRings(coords: JsonElement): List<List<Pair<Double, Double>>> {
        val arr = coords as? JsonArray ?: return emptyList()
        return when {
            isLinearRing(arr) -> listOf(readRing(arr))               // Polygon / LineString
            arr.isNotEmpty() && arr[0] is JsonArray -> arr.flatMap { allRings(it) }  // Multi* / 递归
            else -> emptyList()
        }
    }

    /**
     * 高性能无装箱版本：返回扁平 `[lon0, lat0, lon1, lat1, ...]` 数组列表。
     * 供后台预解码与热路径 Path 构建使用，避免上万个 `Pair<Double, Double>` 对象分配。
     */
    fun allFlatRings(coords: JsonElement): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        collectFlatRings(coords, out)
        return out
    }

    private fun collectFlatRings(coords: JsonElement, out: MutableList<DoubleArray>) {
        val arr = coords as? JsonArray ?: return
        if (arr.isEmpty()) return
        if (isLinearRing(arr)) {
            val buf = DoubleArray(arr.size * 2)
            var n = 0
            for (i in 0 until arr.size) {
                val pt = arr[i] as? JsonArray ?: continue
                if (pt.size < 2) continue
                val lon = (pt[0] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: continue
                val lat = (pt[1] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: continue
                buf[n++] = lon
                buf[n++] = lat
            }
            if (n > 0) {
                out.add(if (n == buf.size) buf else buf.copyOf(n))
            }
        } else if (arr[0] is JsonArray) {
            for (i in 0 until arr.size) {
                collectFlatRings(arr[i], out)
            }
        }
    }

    /** 一个线性环 = 非空数组，且首元素是 [lon, lat] 坐标点对。 */
    private fun isLinearRing(arr: JsonArray): Boolean {
        if (arr.isEmpty()) return false
        val first = arr[0] as? JsonArray ?: return false
        return first.size >= 2 && first[0] is JsonPrimitive && first[1] is JsonPrimitive
    }

    /** 读取整环所有点（不做任何提前返回）。 */
    private fun readRing(arr: JsonArray): List<Pair<Double, Double>> =
        arr.mapNotNull { pt ->
            val p = pt as? JsonArray ?: return@mapNotNull null
            val lon = (p.getOrNull(0) as? JsonPrimitive)?.content?.toDoubleOrNull()
            val lat = (p.getOrNull(1) as? JsonPrimitive)?.content?.toDoubleOrNull()
            if (lon != null && lat != null) lon to lat else null
        }
}

/**
 * 基坐标（zoom=1 时的屏幕坐标）。缓存 Path 用它构建一次，绘制时按
 * screen = center + (base − center)·zoom + pan 变换即可，无需重建几何。
 * 由 AtlasMapView 迁出，使投影数学可单独测试。
 */
internal fun baseCoordinate(lon: Double, lat: Double, w: Float, h: Float, bbox: List<Double>): Pair<Float, Float> {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(), h / (maxLat - minLat).coerceAtLeast(0.001).toFloat())
    return (w / 2f + ((lon - midLon) * s0).toFloat()) to (h / 2f - ((lat - midLat) * s0).toFloat())
}
