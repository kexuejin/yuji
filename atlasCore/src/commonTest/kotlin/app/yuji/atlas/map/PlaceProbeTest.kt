package app.yuji.atlas.map

import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoProperties
import app.yuji.atlas.model.Geometry
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.Snapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 点地溯源（批次 D2）的纯逻辑单测。
 *
 * 这些都是「有唯一正确答案」的事：点在不在多边形内、最近的是哪座城、多少公里——
 * 必须靠断言钉住，不能靠截图「看起来对」。
 */
class PlaceProbeTest {

    private fun polygon(vararg pts: Pair<Double, Double>): Geometry {
        val ring = JsonArray(pts.map { JsonArray(listOf(JsonPrimitive(it.first), JsonPrimitive(it.second))) })
        return Geometry("Polygon", JsonArray(listOf(ring)))
    }

    private fun feature(layer: String, title: String, role: String?, vararg pts: Pair<Double, Double>) =
        GeoFeature(
            properties = GeoProperties(layer = layer, title = title, role = role),
            geometry = polygon(*pts),
        )

    /** 一个 10°×10° 的方框：经度 lon0..lon0+10、纬度 lat0..lat0+10。 */
    private fun box(layer: String, title: String, role: String?, lon0: Double, lat0: Double) =
        feature(
            layer, title, role,
            lon0 to lat0, lon0 + 10 to lat0, lon0 + 10 to lat0 + 10, lon0 to lat0 + 10,
        )

    @Test
    fun pointInRing_countsInsideAndOutside() {
        val ring = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0)
        assertTrue(pointInRing(5.0, 5.0, ring))
        assertFalse(pointInRing(15.0, 5.0, ring))
        assertFalse(pointInRing(5.0, -1.0, ring))
        // 退化环（<3 点）不能算「在里面」——否则所有零散坐标都会命中
        assertFalse(pointInRing(1.0, 1.0, listOf(0.0 to 0.0, 1.0 to 1.0)))
    }

    @Test
    fun polityAt_prefersMainThenRivalThenNeighbor() {
        // 主角与邻邦叠在同一片区域：必须先答主角，否则长按中原会回「匈奴」
        val shapes = ProbeShapes.of(
            listOf(
                box("polity", "匈奴", "neighbor", 0.0, 0.0),
                box("polity", "宋", "main", 0.0, 0.0),
                box("region", "京畿路", null, 0.0, 0.0),
            )
        )
        val hit = shapes.polityAt(5.0, 5.0)
        assertEquals("宋", hit?.first)
        assertEquals(true, hit?.second)
        assertEquals("京畿路", shapes.regionAt(5.0, 5.0))
        // 区域外：政权的所有环都不含该点（邻邦环也只覆盖 0..10）
        assertNull(shapes.polityAt(50.0, 50.0))
    }

    @Test
    fun probe_findsNearestCityWithinRadiusOnly() {
        val cache = PlaceProbeCache()
        val cities = listOf(
            CityLore(modern = "开封", coord = listOf(114.35, 34.80), tagZh = "汴京"),
            CityLore(modern = "洛阳", coord = listOf(112.45, 34.62), tagZh = "东都"),
        )
        val near = cache.probe(null, cities, emptyList(), 114.30, 34.78)
        assertEquals("开封", near.nearest?.modern)
        assertEquals("汴京", near.nearest?.tagZh)
        assertTrue(near.nearest!!.km < 10.0)

        // 半径外：不能编一个「最近的城」出来，宁可空
        val far = cache.probe(null, cities, emptyList(), 100.0, 25.0)
        assertNull(far.nearest)
        assertTrue(far.isEmpty)
    }

    @Test
    fun probe_collectsNearbyEventsSortedByYear() {
        val cache = PlaceProbeCache()
        val events = listOf(
            LandmarkEvent(id = "e3", year = 1127, coord = listOf(114.35, 34.80), site = "汴京", zh = "靖康之变"),
            LandmarkEvent(id = "e1", year = 960, coord = listOf(114.30, 34.79), site = "开封", zh = "陈桥兵变"),
            LandmarkEvent(id = "e2", year = 1004, coord = listOf(114.40, 34.81), site = "开封", zh = "澶渊之盟"),
            // 60 km 之外的事件不该混进来
            LandmarkEvent(id = "far", year = 1050, coord = listOf(112.45, 34.62), site = "洛阳", zh = "远方之事"),
        )
        val p = cache.probe(null, emptyList(), events, 114.35, 34.80)
        assertEquals(3, p.nearbyEventCount)
        assertEquals(listOf("e1", "e2", "e3"), p.nearbyEvents.map { it.id })
    }

    @Test
    fun probe_snapshotGivesPolityAndRegion() {
        val cache = PlaceProbeCache()
        val snap = Snapshot(
            name = "s_demo",
            features = listOf(
                box("polity", "唐", "main", 100.0, 30.0),
                box("region", "河南道", null, 100.0, 30.0),
            ),
        )
        val p = cache.probe(snap, emptyList(), emptyList(), 105.0, 35.0)
        assertEquals("唐", p.polityZh)
        assertEquals("河南道", p.regionZh)
        assertTrue(p.polityIsMain)
    }

    @Test
    fun kmBetween_isInTheRightBallpark() {
        // 北京—上海直线约 1067 km；断言给足 5% 宽容，只钉「公式没把度数当公里」这一类错
        val d = kmBetween(116.40, 39.90, 121.47, 31.23)
        assertTrue(d in 1010.0..1130.0, "北京—上海直线距离应约 1067 km，实际 $d")
    }

    @Test
    fun fmtKm_keepsOneDecimal() {
        assertEquals("8.4", fmtKm(8.44))
        assertEquals("0.6", fmtKm(0.55))
        assertEquals("120.0", fmtKm(120.0))
    }
}
