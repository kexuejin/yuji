package app.yuji.atlas.map

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow

/**
 * 批次 H20：地图比例尺。
 *
 * 网页版左下角有一条 `#scale-bar-box`（500 km |----|），移动端一直没有——
 * 「这块疆域有多大」只能靠对地名的熟悉程度去猜。
 *
 * 这里的投影是等距经纬（[Viewport.scale] = 像素/度），所以：
 * - 1° 纬度 ≈ 111.32 km；
 * - 1° 经度 ≈ 111.32·cos(φ) km，φ 取视野中心纬度（本 App 的 bbox 纬度跨度 56°，
 *   用中心纬度比用固定 35° 更贴近「屏幕上这一段大概多长」的直觉，误差 ±8%）。
 *
 * 不做「英里」：这是中文历史地图，km 是唯一需要的单位。
 */
object ScaleBar {

    const val KM_PER_DEGREE = 111.32

    /** 屏幕上 1 像素代表多少公里。 */
    fun kmPerPixel(scale: Float, midLat: Double): Double {
        if (scale <= 0f) return Double.NaN
        val kmPerDeg = KM_PER_DEGREE * cos(midLat * PI / 180.0).coerceAtLeast(0.2)
        return kmPerDeg / scale
    }

    /**
     * 把任意 km 向下取成 1 / 2 / 5 × 10^n 的「好看数」。
     *
     * 必须向下：比例尺画出来的尺不能比给定宽度更长，否则会捅出卡片边缘。
     * 最小 1 km —— 再小就写「0.5 km」也不像比例尺了。
     */
    fun niceKm(km: Double): Double {
        if (!km.isFinite() || km <= 0.0) return 1.0
        val exp = kotlin.math.floor(log10(km))
        val base = 10.0.pow(exp)
        val mant = km / base
        val nice = when {
            mant < 2.0 -> 1.0
            mant < 5.0 -> 2.0
            else -> 5.0
        }
        return (nice * base).coerceAtLeast(1.0)
    }

    /**
     * 给定可用宽度，返回该画多长的尺、对应多少公里。
     *
     * 返回 km 一定是 [niceKm] 过的整数刻度；px 随之等比缩短（不会超过 maxPx）。
     */
    fun fit(maxPx: Float, scale: Float, midLat: Double): Pair<Float, Double> {
        val perPx = kmPerPixel(scale, midLat)
        if (!perPx.isFinite() || maxPx <= 0f) return 0f to 0.0
        val km = niceKm(maxPx * perPx)
        return (km / perPx).toFloat() to km
    }

    /** 标尺文字：整数写 `500 km`，小数写 `2.5 km`。 */
    fun label(km: Double): String {
        val v = if (km >= 10.0) km.toLong().toString() else km.toString().trimEnd('0').trimEnd('.').ifEmpty { "0" }
        return "$v km"
    }
}
