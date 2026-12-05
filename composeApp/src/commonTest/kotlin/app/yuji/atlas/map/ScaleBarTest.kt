package app.yuji.atlas.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 批次 H20：比例尺的算术。真机上「尺量得对」全靠这几条。 */
class ScaleBarTest {

    @Test
    fun `赤道附近一像素对应的公里数等于 111 除以像素每度`() {
        // scale = 10 px/度 → 1° = 111.32 km → 1 px = 11.132 km
        assertEquals(11.132, ScaleBar.kmPerPixel(10f, 0.0), 0.001)
    }

    @Test
    fun `纬度越高同样的像素代表越短的东西向距离`() {
        val south = ScaleBar.kmPerPixel(10f, 20.0)
        val north = ScaleBar.kmPerPixel(10f, 50.0)
        assertTrue(north < south, "50°N 的东西向 1° 比 20°N 短")
    }

    @Test
    fun `无效缩放不返回瞎数`() {
        assertTrue(ScaleBar.kmPerPixel(0f, 35.0).isNaN())
        assertEquals(0f to 0.0, ScaleBar.fit(100f, 0f, 35.0))
    }

    @Test
    fun `取整只取 1 2 5 乘十的幂且向下取`() {
        assertEquals(1.0, ScaleBar.niceKm(0.9))   // 不足 1 km 记 1 km
        assertEquals(2.0, ScaleBar.niceKm(2.0))
        assertEquals(2.0, ScaleBar.niceKm(4.4))   // 向下：4.4 → 2
        assertEquals(5.0, ScaleBar.niceKm(9.0))   // 向下：9 → 5，绝不让尺子超出给定宽度
        assertEquals(200.0, ScaleBar.niceKm(430.0))
        assertEquals(500.0, ScaleBar.niceKm(980.0))
    }

    @Test
    fun `尺长不超过可用宽度且刻度是整数`() {
        val (px, km) = ScaleBar.fit(maxPx = 300f, scale = 7.5f, midLat = 35.0)
        assertTrue(px <= 300f + 0.01f, "尺长 $px 超了 300px")
        assertTrue(km > 0)
        // 刻度只能落在 1/2/5×10^n 上
        val nice = ScaleBar.niceKm(km)
        assertEquals(nice, km, 1e-9)
    }

    @Test
    fun `标尺文字整数不带小数点`() {
        assertEquals("500 km", ScaleBar.label(500.0))
        assertEquals("2.5 km", ScaleBar.label(2.5))
        assertEquals("1 km", ScaleBar.label(1.0))
    }
}
