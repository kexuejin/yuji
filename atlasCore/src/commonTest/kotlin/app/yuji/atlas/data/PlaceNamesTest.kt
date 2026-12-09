package app.yuji.atlas.data

import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.Lore
import app.yuji.atlas.model.PlaceGazetteer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 地名归一（批次 H12）。
 *
 * 这批修的是「搜洛阳搜不到」——`findPlace` 原来是精确等值，而 gazetteer 的 modern
 * 带省名（`河南洛阳`）、城池表是裸名（`洛阳`），两条路都对不上，87 座城池只有 7 座搜得到。
 *
 * 单测里最要紧的两条是**反向自测**：87 城必须每一座都能自查询命中（#2），
 * 以及误配防线（#6 #7）——「漏」只是搜不到，「错」是开到别人的城。
 */
class PlaceNamesTest {

    private fun cities(): List<String> = listOf(
        "洛阳", "西安", "南京", "北京", "杭州", "开封", "成都", "广州",
        "大同", "太原", "长沙", "武汉", "重庆", "南昌", "徐州", "汉中",
        "济南", "扬州", "苏州", "大理", "和田", "敦煌", "商丘", "郑州",
        "安阳", "泉州", "福州", "沈阳", "武威", "辽阳", "荆州", "许昌",
    )

    private fun names(): PlaceNames {
        val lore = Lore(
            cities = cities().map { CityLore(modern = it, coord = emptyList(), tagZh = "", descZh = "") },
            events = emptyList(),
            gazetteer = listOf(
                // gazetteer 的 modern 带省名——旧 findPlace 对不上的根因就在这里
                PlaceGazetteer(name = "洛邑", aliases = listOf("东都洛阳", "神都洛阳"), modern = "河南洛阳"),
                PlaceGazetteer(name = "长安", aliases = listOf("西京"), modern = "陕西西安"),
                PlaceGazetteer(name = "建康", aliases = emptyList(), modern = "江苏南京"),
                PlaceGazetteer(name = "雷州", aliases = emptyList(), modern = "广东湛江雷州"),
            ),
        )
        return PlaceNames.build(lore, cities())
    }

    @Test
    fun `去行政后缀`() {
        assertEquals("西安", PlaceNames.stripAdmin("陕西西安"))
        assertEquals("洛阳", PlaceNames.stripAdmin("河南洛阳"))
        assertEquals("广西", PlaceNames.stripAdmin("广西壮族自治区"))
        assertEquals("洛阳", PlaceNames.stripAdmin("洛阳"))
        // 反复剥：先掉「市」再掉「省」
        assertEquals("南京", PlaceNames.stripAdmin("江苏省南京市"))
    }

    @Test
    fun `每一座城都能自查询命中`() {
        val n = names()
        for (c in cities()) {
            assertEquals(c, n.toCity(c), "城池「$c」搜不到自己——这是回归")
        }
    }

    @Test
    fun `古名归一到今城`() {
        val n = names()
        assertEquals("西安", n.toCity("长安"))
        assertEquals("南京", n.toCity("建康"))
        assertEquals("洛阳", n.toCity("洛邑"))
    }

    @Test
    fun `带省名的输入能命中`() {
        val n = names()
        assertEquals("洛阳", n.toCity("河南洛阳"))
        assertEquals("西安", n.toCity("陕西西安"))
    }

    @Test
    fun `前缀规则不把广州误配到雷州`() {
        val n = names()
        // gazetteer 里「雷州」的 modern 是「广东湛江雷州」，含「广州」二字——
        // 若允许任意子串匹配，搜「广州」会开到雷州去。
        assertEquals("广州", n.toCity("广州"))
    }

    @Test
    fun `不做任意子串匹配`() {
        val n = names()
        // 「长安」必须归到西安，不能因为某个 gazetteer 条目名里含「长安」就跳过去
        assertEquals("西安", n.toCity("长安"))
        // 带区县的写法也是长安 → 西安（剥掉「区」之后走别名表，这条是有意的）
        assertEquals("西安", n.toCity("长安区"))
        // 真正无关的名字必须落空：不做任意子串匹配，否则「香积寺」会因为
        // gazetteer 里写作「香积寺（陕西西安长安区）」而被归到西安
        assertNull(n.toCity("香积寺"))
        // 前缀也不能乱认：只有一个字的地名不该吞掉别的城
        assertNull(n.toCity("西"))
    }

    @Test
    fun `认不出返回 null`() {
        val n = names()
        assertNull(n.toCity("不存在的地名"))
        assertNull(n.toCity(""))
        assertNull(n.toCity("   "))
    }

    @Test
    fun `modernOf 自己就是城时不重复说今某地`() {
        val n = names()
        assertEquals("西安", n.modernOf("长安"))
        assertNull(n.modernOf("洛阳"))
    }

    @Test
    fun `别名表覆盖度不退化`() {
        val n = names()
        assertTrue(n.size() >= 5, "别名条目只有 ${n.size()} 条，推导逻辑大概率坏了")
    }

    @Test
    fun `括号后缀输入能剥掉`() {
        val n = names()
        assertEquals("洛阳", n.toCity("洛阳（河南）"))
    }
}
