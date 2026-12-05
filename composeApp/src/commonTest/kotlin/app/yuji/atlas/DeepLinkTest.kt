package app.yuji.atlas

import app.yuji.atlas.engine.DeepLinkParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeepLinkTest {
    @Test
    fun parseSinglePoint() {
        val t = DeepLinkParser.parse("yuji://atlas?year=819&place=%E8%93%9D%E5%85%B3")!!
        assertEquals(listOf(819), t.years)
        assertEquals(listOf("蓝关"), t.places) // review P1-2：修复前这里会得到乱码（假绿只断言 years）
        assertTrue(t.isValid)
    }

    @Test
    fun parseMultiYearRoute() {
        val t = DeepLinkParser.parse("?year=1079,1080,1094,1097&place=湖州,黄州,惠州,儋州")!!
        assertEquals(4, t.years.size)
        assertEquals(listOf("湖州", "黄州", "惠州", "儋州"), t.places)
        assertTrue(t.isValid)
    }

    @Test
    fun rejectMismatched() {
        assertNull(DeepLinkParser.parse("?year=1079,1080&place=黄州")) // 2 年 1 地
    }

    @Test
    fun rejectEmpty() {
        assertNull(DeepLinkParser.parse(""))
        assertNull(DeepLinkParser.parse("yuji://atlas"))
    }

    @Test
    fun parseSinglePersonAndWebStyleMultiPerson() {
        val one = DeepLinkParser.parse("yuji://atlas?person=sushi")!!
        assertTrue(one.isValid && one.isPerson)
        assertEquals("sushi", one.personKey)
        // 网页端 ?person=a,b 是多人并看，不能退化成单人
        val many = DeepLinkParser.parse("?person=libai,dufu")!!
        assertTrue(many.isMulti)
        assertEquals(listOf("libai", "dufu"), many.persons)
        assertEquals("sushi", DeepLinkParser.parse(DeepLinkParser.buildPerson("sushi"))!!.personKey)
    }

    @Test
    fun buildRoundtrip() {
        val link = DeepLinkParser.build(listOf(819), listOf("蓝关"))
        val t = DeepLinkParser.parse(link)!!
        assertEquals(listOf(819), t.years)
        assertEquals(listOf("蓝关"), t.places)
    }

    // ---------- 批次 H5：坐标探询 ?probe= ----------

    @Test
    fun parseProbeWithAndWithoutYear() {
        val bare = DeepLinkParser.parse("yuji://atlas?probe=108.94,34.34")!!
        assertTrue(bare.isValid && bare.isProbe)
        assertEquals(108.94, bare.probeLon)
        assertEquals(34.34, bare.probeLat)
        assertEquals(emptyList(), bare.years)

        val dated = DeepLinkParser.parse("?probe=108.94,34.34&year=950")!!
        assertEquals(listOf(950), dated.years)
        // 只有坐标、没有 place：不能落进「年份/地点一一对应」那条分支
        assertTrue(dated.isValid && dated.isProbe)
        assertEquals(emptyList(), dated.places)
    }

    @Test
    fun probeRejectsBadCoordinates() {
        // 少一个数、多一个数、不认识的文字、越界——一律判无效，绝不夹到边界上再假装成功
        assertNull(DeepLinkParser.parse("?probe=108.94"))
        assertNull(DeepLinkParser.parse("?probe=108.94,34.34,5"))
        assertNull(DeepLinkParser.parse("?probe=长安"))
        assertNull(DeepLinkParser.parse("?probe=200,34.34"))
        assertNull(DeepLinkParser.parse("?probe=-181,34.34"))
        assertNull(DeepLinkParser.parse("?probe=108.94,-91"))
    }

    @Test
    fun buildProbeRoundtrip() {
        val t = DeepLinkParser.parse(DeepLinkParser.buildProbe(108.94, -34.3, 950))!!
        assertTrue(t.isProbe)
        assertEquals(108.94, t.probeLon)
        assertEquals(-34.3, t.probeLat)
        assertEquals(listOf(950), t.years)
        // 两位小数固定格式：负经度不能丢掉符号
        assertEquals("yuji://atlas?probe=108.94,-34.30", DeepLinkParser.buildProbe(108.94, -34.3))
    }

    // ---------- 批次 H8：城市卡的 ?place= 链接（复制出去，得能走回来） ----------

    private fun loreRepo(): app.yuji.atlas.data.AtlasRepository {
        val json = """
        {
          "lore": {
            "CITY_LORE": [{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}],
            "PLACE_GAZETTEER": [{"name":"黄州","modern":"黄冈","aliases":["齐安"],"coord":[114.87,30.45]}]
          }
        }
        """.trimIndent()
        return app.yuji.atlas.data.AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    @Test
    fun cityCardLinkComesBackToSameCity() {
        // 城市卡标题上写的是古名，链接里必须是 modern：cities 里只有「西安」这一条，
        // 拿标题拼链接会在回来时落到「暂无沿革资料」——复制出去却打不开同一页，比不给更差
        val link = DeepLinkParser.build(listOf(950), listOf("西安"))
        assertEquals("yuji://atlas?year=950&place=西安", link)
        val t = DeepLinkParser.parse(link)!!
        assertTrue(t.isValid)
        assertFalse(t.isProbe) // 别落进坐标探询那条分支
        assertEquals(listOf(950), t.years)
        assertEquals("西安", app.yuji.atlas.ui.resolvePlaceTarget(loreRepo(), t.places.first()))
    }

    @Test
    fun cityCardLinkHandlesAncientNameAndUnknown() {
        val repo = loreRepo()
        // 卡片是从 gazetteer 兜底开的（黄州只存在于 gazetteer），链接回到的是它的今名
        assertEquals("黄冈", app.yuji.atlas.ui.resolvePlaceTarget(repo, "黄州"))
        // 批次 H12：长安现在有别名归一（→ 西安），不再走「原样带回」那条路。
        assertEquals("西安", app.yuji.atlas.ui.resolvePlaceTarget(repo, "长安"))
        // 认不出来就原样带回：宁可开一张空卡、标题写着用户点的名字，也不悄悄换到别处
        assertEquals("广寒宫", app.yuji.atlas.ui.resolvePlaceTarget(repo, "广寒宫"))
    }

    // ---------- 批次 H9：关隘 ?pass= ----------

    @Test
    fun parseAndBuildPass() {
        val t = DeepLinkParser.parse(DeepLinkParser.buildPass("hangu"))!!
        assertTrue(t.isValid && t.isPass)
        assertEquals("hangu", t.passKey)
        assertTrue(t.years.isEmpty(), "关隘链接不带年份：这张卡不看年，落点由 focusYear 定")
        // 键两端空白要修掉，中间的空格留着——那是「不认识的 key」，不该被拼成另一个
        assertEquals("yuji://atlas?pass=hangu", DeepLinkParser.buildPass(" hangu "))
    }

    @Test
    fun passRejectsNamesAndEmpty() {
        assertNull(DeepLinkParser.parse("?pass="))
        // 中文名不是 key：名字会重、会改，猜「大概是这座关」等于答错一处地方
        assertNull(DeepLinkParser.parse("?pass=函谷关"))
        assertNull(DeepLinkParser.parse("?pass=hangu,wu"))
    }
}
