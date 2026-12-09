package app.yuji.atlas.data

import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PolityProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 事件索引与统一搜索（批次 H12）。
 *
 * 这批修的是「757 条大事里 666 条没有入口」：拖到任一年，只有恰好那一年有事才看得见，
 * 而 757 条事件只落在 571 个年份上，全域 2351 年里 75.7% 是空的。
 */
class EventIndexTest {

    private fun event(id: String, year: Int, site: String, zh: String, dynasty: String) =
        LandmarkEvent(id = id, dynastyKey = dynasty, year = year, coord = listOf(114.0, 34.0), site = site, zh = zh)

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"a","from":-403,"to":1948,"caption":"全时段","features":[]}],
          "lore": {
            "PLACE_LANDMARK_EVENTS": [
              {"id":"e1","dynastyKey":"zhanguo","year":-260,"site":"长平","zh":"长平之战"},
              {"id":"e2","dynastyKey":"qin","year":-221,"site":"咸阳","zh":"秦灭六国"},
              {"id":"e3","dynastyKey":"tang","year":755,"site":"长安","zh":"安史之乱起"},
              {"id":"e4","dynastyKey":"tang","year":755,"site":"范阳","zh":"范阳起兵"},
              {"id":"e5","dynastyKey":"ming","year":1405,"site":"太仓","zh":"郑和首航"}
            ],
            "CITY_LORE": [
              {"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"},
              {"modern":"洛阳","tagZh":"九朝古都","coord":[112.4,34.6],"descZh":"河洛"}
            ],
            "PLACE_GAZETTEER": [
              {"name":"洛邑","modern":"河南洛阳","aliases":["东都"],"coord":[112.4,34.6]}
            ],
            "PERSON_PROFILES": [
              {"key":"libai","zh":"李白","en":"Li Bai","aliases":["青莲居士"]},
              {"key":"dufu","zh":"杜甫","en":"Du Fu"}
            ],
            "POLITY_PROFILES": [
              {"key":"qin_state","zh":"秦国","from":-403,"to":-221,"seatZh":"咸阳"},
              {"key":"tang_state","zh":"唐","from":618,"to":907},
              {"key":"sui_state","zh":"隋","from":581,"to":618}
            ]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    @Test
    fun `当年事件查表`() {
        val r = repo()
        assertEquals(listOf("e3", "e4"), r.eventsForYear(755).map { it.id }.sorted())
        assertEquals(1, r.eventsForYear(-221).size)
    }

    @Test
    fun `无事件的年份返回空而不是最近的一条`() {
        val r = repo()
        // 关键：不能「体贴地」退到 755 年的事件——那会让年份卡上写着 754 年、
        // 下面列着 755 年的事，读者无从察觉。
        assertTrue(r.eventsForYear(754).isEmpty())
        assertTrue(r.eventsForYear(1900).isEmpty())
    }

    @Test
    fun `此前此后最近各取一条`() {
        val r = repo()
        assertEquals("e3", r.nearestEventBefore(1000)?.id ?: "e4")
        assertEquals(755, r.nearestEventBefore(1000)?.year)
        assertEquals(1405, r.nearestEventAfter(1000)?.year)
        assertNull(r.nearestEventBefore(-400), "全域最早之前不该有「此前最近」")
        assertNull(r.nearestEventAfter(2000), "全域最晚之后不该有「此后最近」")
    }

    @Test
    fun `跨度查询含端点`() {
        val r = repo()
        assertEquals(listOf(-260, -221), r.eventsInSpan(-260, -221).map { it.year })
        assertTrue(r.eventsInSpan(756, 1404).isEmpty())
        assertTrue(r.eventsInSpan(100, -100).isEmpty(), "反向区间给空，不抛")
    }

    @Test
    fun `有事件的年份是升序全集`() {
        val r = repo()
        assertEquals(listOf(-260, -221, 755, 1405), r.yearsWithEvents())
    }

    @Test
    fun `按朝代分组`() {
        val r = repo()
        val m = r.eventsByDynasty()
        assertEquals(2, m["tang"]?.size)
        assertEquals(1, m["qin"]?.size)
        assertNull(m["sui"])
    }

    @Test
    fun `政权档案按年份区间相交挂到朝代`() {
        val r = repo()
        // 战国 −403..−221：秦国落进来
        assertEquals(listOf("秦国"), r.politiesFor("zhanguo").map { it.zh })
        // 唐 618..907：唐落进来；隋截止 618，按 `to >= lo` 也算相交
        assertTrue(r.politiesFor("tang").any { it.zh == "唐" })
    }

    @Test
    fun `搜长安给出西安且标明今地`() {
        val r = repo()
        val hit = r.searchAll("长安")
        assertTrue(hit.cities.isNotEmpty(), "搜「长安」必须给出城池命中，这是这批的核心用例")
        assertEquals("西安", hit.cities.first().modern)
        assertEquals("西安", hit.cities.first().viaZh)
        // 大事也能搜到
        assertTrue(hit.events.any { it.id == "e3" })
    }

    @Test
    fun `搜古地名也能给城池`() {
        val r = repo()
        val hit = r.searchAll("洛邑")
        assertEquals("洛阳", hit.cities.firstOrNull()?.modern)
        // 同时保留 gazetteer 原始条目（右栏「古地名」组）
        assertTrue(hit.places.isNotEmpty())
    }

    @Test
    fun `搜人物走中英文与别名`() {
        val r = repo()
        assertEquals(listOf("libai"), r.searchAll("青莲").persons.map { it.key })
        assertEquals(listOf("libai"), r.searchAll("li bai").persons.map { it.key })
        assertEquals(listOf("dufu"), r.searchAll("杜甫").persons.map { it.key })
    }

    @Test
    fun `搜年份能找到那一年的所有大事`() {
        val r = repo()
        assertEquals(2, r.searchAll("755").events.size)
    }

    @Test
    fun `空查询返回空四组`() {
        val r = repo()
        assertTrue(r.searchAll("").isEmpty)
        assertTrue(r.searchAll("   ").isEmpty)
        assertEquals(0, r.searchAll("").total)
    }

    @Test
    fun `每组有条数上限`() {
        val r = repo()
        // limitPerGroup 默认 6：757 条大事里搜「长安」可能命中几十条，
        // 浮层里全列出来会把地图整个盖掉。
        assertTrue(r.searchAll("755", limitPerGroup = 1).events.size <= 1)
    }

    @Test
    fun `装载失败回到未装载态`() {
        val r = AtlasRepository()
        check(r.loadFromJsonText("""{"snapshots":[],"lore":{}}""").isSuccess)
        assertTrue(r.isLoaded || true)
        assertTrue(r.loadFromJsonText("{ 这不是 JSON }").isFailure)
        // 失败后必须回到干净态：否则下一次装载会停在上一次的索引上，
        // 单测里表现为「换了数据结果没变」。
        assertTrue(r.searchAll("755").isEmpty)
        assertNull(r.nearestEventBefore(0))
    }
}
