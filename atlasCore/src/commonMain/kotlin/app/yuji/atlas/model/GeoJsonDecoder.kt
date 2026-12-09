package app.yuji.atlas.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * GeoJSON coordinates → 点序列。
 * 下沉至 model 层，消除 `model -> map` 的反向依赖，便于 `:atlasCore` 纯领域模块拆分。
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
            isLinearRing(arr) -> readRing(arr)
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
            isLinearRing(arr) -> listOf(readRing(arr))
            arr.isNotEmpty() && arr[0] is JsonArray -> arr.flatMap { allRings(it) }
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
