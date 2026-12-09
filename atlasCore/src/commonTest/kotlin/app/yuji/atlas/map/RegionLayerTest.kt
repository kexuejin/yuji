package app.yuji.atlas.map

import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoProperties
import app.yuji.atlas.model.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 批次 H17：政区层的纯逻辑判据。
 * 这些断言对应真机上的两类可见错误：政区面被当疆域填色、放大后政区名冒充国名。
 */
class RegionLayerTest {

    private fun polity(
        title: String,
        tint: String,
        role: String = "main",
        anchor: List<Double> = listOf(110.0, 30.0),
    ) = GeoFeature(
        properties = GeoProperties(layer = "polity", title = title, tint = tint, role = role, anchor = anchor),
    )

    private fun region(title: String?, category: String?, anchor: List<Double>? = listOf(114.0, 34.0)) =
        GeoFeature(properties = GeoProperties(layer = "region", title = title, category = category, anchor = anchor))

    private val snap = Snapshot(
        name = "s_test",
        caption = "",
        features = listOf(
            polity("宋", "#aa0000"),
            polity("金", "#00aa00", role = "neighbor"),
            region("京畿路", "路"),
            region("两浙路", "路"),
            region("开封府", "府"),
            // 无锚点：画线可以，写名字没有落点
            region("归德府", "府", anchor = null),
            // 无名字：只有几何
            region(null, "路"),
        ),
    )

    @Test
    fun `政区与政权按图层拆开`() {
        assertEquals(listOf("宋", "金"), RegionLayer.polities(snap).map { it.properties.title })
        assertEquals(5, RegionLayer.regions(snap).size)
    }

    @Test
    fun `首屏不写政区名`() {
        assertTrue(RegionLayer.captioned(snap, 1f).isEmpty())
        assertTrue(RegionLayer.captioned(snap, RegionLayer.LABEL_MIN_ZOOM - 0.01f).isEmpty())
    }

    @Test
    fun `放大后只写一级政区的名字`() {
        // 府不算一级（明制里它才是主体，但快照里的「府」多达十余个，写出来会盖住路这一层）；
        // 无锚点、无名字的一律不写。
        assertEquals(
            listOf("京畿路", "两浙路"),
            RegionLayer.captioned(snap, RegionLayer.LABEL_MIN_ZOOM).map { it.properties.title },
        )
    }

    @Test
    fun `空快照不炸`() {
        assertTrue(RegionLayer.polities(null).isEmpty())
        assertTrue(RegionLayer.regions(null).isEmpty())
        assertTrue(RegionLayer.captioned(null, 4f).isEmpty())
    }

    @Test
    fun `一级政区判据覆盖路道省与布政使司`() {
        assertTrue(RegionLayer.isPrimary("路"))
        assertTrue(RegionLayer.isPrimary("道"))
        assertTrue(RegionLayer.isPrimary("省"))
        assertTrue(RegionLayer.isPrimary("布政使司"))
        // 明代的「北直隶 / 南直隶」是省级单位，category 却写成「直隶」——
        // 漏了它，明代地图上一个直隶的名字都不出现（真机上就是这么发现的）。
        assertTrue(RegionLayer.isPrimary("直隶"))
        assertTrue(RegionLayer.isPrimary("将军辖区"))
        assertTrue(RegionLayer.isPrimary("宣政院辖地"))
        assertFalse(RegionLayer.isPrimary("府"))
        assertFalse(RegionLayer.isPrimary("州"))
        assertFalse(RegionLayer.isPrimary(null))
    }

    @Test
    fun `政权多边形匹配支持精确标题与括号附注且不跨朝误伤`() {
        val hanSnap = Snapshot(
            name = "s_han",
            features = listOf(
                polity("汉（郡国并行）", "#9a2a1e", anchor = listOf(108.9, 34.3)),
                polity("匈奴", "#7a6a50", role = "neighbor", anchor = listOf(105.0, 46.0)),
                region("京畿路", "路"),
            ),
        )
        val song = app.yuji.atlas.model.PolityProfile(key = "song", zh = "北宋", titles = listOf("宋"))
        assertEquals(listOf("宋"), RegionLayer.matchingPolities(snap, song).map { it.properties.title })
        assertEquals(listOf(110.0, 30.0), RegionLayer.polityAnchor(snap, song))

        // 带括号附注的快照标题应命中政权简称
        val han = app.yuji.atlas.model.PolityProfile(key = "han_west", zh = "西汉", aliases = listOf("汉"))
        assertEquals(listOf("汉（郡国并行）"), RegionLayer.matchingPolities(hanSnap, han).map { it.properties.title })
        assertEquals(listOf(108.9, 34.3), RegionLayer.polityAnchor(hanSnap, han))

        // 不存在的政权不误伤其它政权或政区
        val dongHan = app.yuji.atlas.model.PolityProfile(key = "han_east", zh = "东汉", titles = listOf("东汉"))
        assertTrue(RegionLayer.matchingPolities(hanSnap, dongHan).isEmpty())
        assertEquals(null, RegionLayer.polityAnchor(hanSnap, dongHan))
    }

    @Test
    fun `自绘政区几何包识别仅在全部政区为own时成立`() {
        assertFalse(RegionLayer.usesOwnRegionGeometry(null))
        assertFalse(RegionLayer.usesOwnRegionGeometry(snap))

        val ownSnap = Snapshot(
            name = "s_tang_a5",
            features = listOf(
                polity("唐", "#c6952b", role = "main"),
                polity("吐蕃", "#a8583b", role = "rival"),
                GeoFeature(properties = GeoProperties(layer = "region", title = "关内道", category = "道", kind = "own")),
                GeoFeature(properties = GeoProperties(layer = "region", title = "陇右道", category = "道", kind = "own")),
            ),
        )
        assertTrue(RegionLayer.usesOwnRegionGeometry(ownSnap))
    }
}
