package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackCities
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackPolities
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.PolityProfile
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * CITIES / POLITIES 维度：此前协议标 RESERVED 且运行期完全没有 loader，
 * 包能过门禁却什么也不显示。现在按 ContentMerge 与 base 合并，卸载即整体回退。
 */
class CityPolityPackOverlayTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s_xihan_a0","from":-202,"to":8,"caption":"西汉","features":[]}],
          "lore": {
            "PLACE_LANDMARK_EVENTS": [{"id":"e1","dynastyKey":"xihan","year":-150,"zh":"张骞出使"}],
            "CITY_LORE": [{"modern":"西安","coord":[108.94,34.34],"tagZh":"长安","descZh":"汉都长安"}],
            "POLITY_PROFILES": [{"key":"xihan_state","zh":"西汉","from":-202,"to":8}]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun manifest(id: String, dimension: Dimension, merge: MergeMode = MergeMode.OVERLAY) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = listOf("xihan"), dimensions = listOf(dimension)),
        license = "GPL-3.0",
        merge = merge,
        priority = 20,
        reviewedBy = "tester",
    )

    @Test
    fun `城池包 OVERLAY 只补缺并进入地名索引`() {
        val r = repo()
        val pack = PackCities(
            manifest("xihan-cities", Dimension.CITIES),
            listOf(
                CityLore(modern = "洛阳", coord = listOf(112.45, 34.62), tagZh = "成周", descZh = "东汉都城"),
                CityLore(modern = "西安", tagZh = "不应覆盖", descZh = "不应覆盖"),
            ),
        )
        r.installPackCities(listOf(pack))
        assertEquals(2, r.cities().size)
        assertEquals("汉都长安", r.cities().first { it.modern == "西安" }.descZh)
        assertEquals("洛阳", r.resolveCityName("洛阳"))
    }

    @Test
    fun `城池包 OVERRIDE 替换同 modern 记录`() {
        val r = repo()
        val pack = PackCities(
            manifest("xihan-cities", Dimension.CITIES, MergeMode.OVERRIDE),
            listOf(CityLore(modern = "西安", tagZh = "长安", descZh = "订正后的长安沿革")),
        )
        r.installPackCities(listOf(pack))
        assertEquals(1, r.cities().size)
        assertEquals("订正后的长安沿革", r.cities().single().descZh)
    }

    @Test
    fun `卸载城池包后整体回退`() {
        val r = repo()
        r.installPackCities(listOf(PackCities(manifest("xihan-cities", Dimension.CITIES), listOf(CityLore(modern = "洛阳")))))
        assertEquals(2, r.cities().size)
        r.installPackCities(emptyList())
        assertEquals(1, r.cities().size)
        assertEquals(null, r.resolveCityName("洛阳"))
    }

    @Test
    fun `政权包按年份区间并入 politiesFor`() {
        val r = repo()
        val pack = PackPolities(
            manifest("xihan-polities", Dimension.POLITIES),
            listOf(PolityProfile(key = "nanyue", zh = "南越", from = -204, to = -111)),
        )
        r.installPackPolities(listOf(pack))
        assertEquals(listOf("nanyue", "xihan_state"), r.politiesFor("xihan").map { it.key })
        r.installPackPolities(emptyList())
        assertEquals(listOf("xihan_state"), r.politiesFor("xihan").map { it.key })
    }
}
