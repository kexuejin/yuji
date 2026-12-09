package app.yuji.atlas.engine

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 球面距离。数据层的「此处 50 公里内发生过什么」与寻址计分共用同一实现。 */
object GeoMath {
    private const val EARTH_RADIUS_KM = 6371.0

    /** 输入为 [lon, lat]；坐标缺失时返回最大距离，让调用方的阈值判断自然排除。 */
    fun haversineKm(a: List<Double>, b: List<Double>): Double {
        if (a.size < 2 || b.size < 2) return Double.MAX_VALUE
        val lat1 = deg2rad(a[1])
        val lat2 = deg2rad(b[1])
        val dLat = lat2 - lat1
        val dLon = deg2rad(b[0] - a[0])
        val h = (sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)).coerceIn(0.0, 1.0)
        return 2 * EARTH_RADIUS_KM * atan2(sqrt(h), sqrt(1.0 - h))
    }

    private fun deg2rad(d: Double): Double = d * kotlin.math.PI / 180.0
}
