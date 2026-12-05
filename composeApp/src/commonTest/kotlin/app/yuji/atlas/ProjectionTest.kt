package app.yuji.atlas

import app.yuji.atlas.map.Viewport
import app.yuji.atlas.map.baseCoordinate
import app.yuji.atlas.map.MapCameraState
import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 投影门禁：地图不能变形（等比投影）。
 * 旧实现横纵独立拉伸，手机竖屏纵向拉伸 3.82×；本测试钉死等比性质与往返一致。
 */
class ProjectionTest {
    private val bbox = listOf(58.0, 2.0, 152.0, 62.0) // 真实快照 bbox

    @Test
    fun projectionIsUniformAcrossAspectRatios() {
        // 1° 经度的图上长度必须等于 1° 纬度的图上长度（等距圆柱等比）
        for ((w, h) in listOf(412f to 915f, 1500f to 1900f, 915f to 412f, 800f to 800f)) {
            val vp = Viewport(bbox, w, h)
            val (x0, y0) = vp.toScreen(100.0, 32.0)
            val (xLon, _) = vp.toScreen(101.0, 32.0) // 东移 1°
            val (_, yLat) = vp.toScreen(100.0, 33.0) // 北移 1°
            val dLon = kotlin.math.abs(xLon - x0)
            val dLat = kotlin.math.abs(yLat - y0)
            assertTrue(
                kotlin.math.abs(dLon - dLat) < 0.01f,
                "屏幕 ${w}x${h}: 1°经度=${dLon}px 1°纬度=${dLat}px，不等比（地图变形）",
            )
        }
    }

    @Test
    fun toScreenFromScreenRoundtrip() {
        val vp = Viewport(bbox, 1080f, 2400f, zoom = 2.3f, panX = 33f, panY = -17f)
        for ((lon, lat) in listOf(100.0 to 32.0, 116.4 to 39.9, 75.0 to 10.0, 150.0 to 60.0)) {
            val (x, y) = vp.toScreen(lon, lat)
            val (lon2, lat2) = vp.fromScreen(x, y)
            // Float 精度极限约 1e-6 度，放宽到 1e-4（约 10 米，远小于 0.01° 数据精度）
            assertTrue(kotlin.math.abs(lon2 - lon) < 1e-4, "经度往返不一致: $lon -> $lon2")
            assertTrue(kotlin.math.abs(lat2 - lat) < 1e-4, "纬度往返不一致: $lat -> $lat2")
        }
    }

    @Test
    fun cachedBasePathMatrixEqualsViewport() {
        // 批次3.3：缓存 Path 用基坐标(zoom=1)，绘制时靠 scale(pivot=center)+translate(pan) 变换。
        // 数学上必须等价于 Viewport(zoom,pan).toScreen，否则放大/平移后疆域会整体错位。
        // 公式：screen = center + (base − center)*zoom + pan
        val w = 1080f; val h = 2400f
        for ((zoom, panX, panY) in listOf(Triple(1f, 0f, 0f), Triple(2.4f, 33f, -17f), Triple(0.5f, -120f, 80f))) {
            val vp = Viewport(bbox, w, h, zoom, panX, panY)
            for ((lon, lat) in listOf(100.0 to 32.0, 116.4 to 39.9, 75.0 to 10.0, 150.0 to 60.0)) {
                val (bx, by) = baseCoordinate(lon, lat, w, h, bbox)
                val sx = w / 2f + (bx - w / 2f) * zoom + panX
                val sy = h / 2f + (by - h / 2f) * zoom + panY
                val (ex, ey) = vp.toScreen(lon, lat)
                assertTrue(kotlin.math.abs(sx - ex) < 0.5f && kotlin.math.abs(sy - ey) < 0.5f,
                    "缓存基坐标矩阵变换 ($sx,$sy) != Viewport.toScreen ($ex,$ey) @zoom=$zoom pan=($panX,$panY) — 疆域会错位")
            }
        }
    }

    @Test
    fun clampPanKeepsContentCoveringViewport() {
        // 批次5.2：平移钳制——放大后 pan 被限制在 (contentW−w)/2 内，拖不出纸底留白；
        // 内容小于视口时（zoom 很小）钳到 0 自动回中。
        val w = 1080f; val h = 2400f
        val zoom = 4f
        val s0 = minOf(w / 94f, h / 60f)
        val maxX = (94f * s0 * zoom - w) / 2f
        val maxY = (60f * s0 * zoom - h) / 2f
        val cam = MapCameraState()
        cam.zoom = zoom
        cam.panX = 99999f; cam.panY = -99999f
        cam.clampPan(bbox, w, h)
        assertTrue(kotlin.math.abs(cam.panX - maxX) < 0.5f, "panX 未钳到上界: ${cam.panX} vs $maxX")
        assertTrue(kotlin.math.abs(cam.panY + maxY) < 0.5f, "panY 未钳到下界: ${cam.panY} vs ${-maxY}")
        // 内容小于视口（zoom=0.5）→ 回中 pan=0
        val small = MapCameraState(); small.zoom = 0.5f
        small.panX = 500f; small.panY = 800f
        small.clampPan(bbox, w, h)
        assertTrue(small.panX == 0f && small.panY == 0f, "内容小于视口应回中 pan=0, 实为 (${small.panX},${small.panY})")
    }

    @Test
    fun zoomAtCentroidKeepsPointFixed() {
        // 批次5.1：以触点 C 放大 k 倍后，触点下的经纬度不变——screen' = C 时该点仍落在 C。
        // pan' = pan*k + (C−center)*(1−k)（无 panChange），代入 Viewport(zoom*k,pan') 验证。
        val w = 1080f; val h = 2400f
        val C = Offset(720f, 1600f) // 非中心触点
        val vp1 = Viewport(bbox, w, h, zoom = 2f, panX = 10f, panY = -20f)
        val (lon, lat) = vp1.fromScreen(C.x, C.y)
        val k = 1.5f
        val newZoom = 2f * k
        val panX = 10f * k + (C.x - w / 2f) * (1f - k)
        val panY = -20f * k + (C.y - h / 2f) * (1f - k)
        val (sx, sy) = Viewport(bbox, w, h, newZoom, panX, panY).toScreen(lon, lat)
        assertTrue(kotlin.math.abs(sx - C.x) < 0.5f && kotlin.math.abs(sy - C.y) < 0.5f,
            "触点放大后应仍落在 C=($C) 实为 ($sx,$sy)")
    }

    @Test
    fun contentFitsInViewport() {
        // bbox 四角必须都落在画布内（zoom=1、无 pan）——等比投影居中留白不裁切
        val vp = Viewport(bbox, 412f, 915f)
        for ((lon, lat) in listOf(
            bbox[0] to bbox[1], bbox[0] to bbox[3], bbox[2] to bbox[1], bbox[2] to bbox[3],
        )) {
            val (x, y) = vp.toScreen(lon, lat)
            assertTrue(x >= -0.01f && x <= 412.01f && y >= -0.01f && y <= 915.01f,
                "bbox 角点 ($lon,$lat) 落到画布外: ($x,$y)")
        }
    }
}
