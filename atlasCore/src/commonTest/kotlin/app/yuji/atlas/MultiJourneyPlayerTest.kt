package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.engine.MultiJourneyPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 多人并看：注入小样本验证解析层、交汇判定、同世交集、过滤与深链。 */
class MultiJourneyPlayerTest {
    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"a","from":700,"to":800,"features":[]}],
          "lore": {
            "PERSON_PROFILES": [
              {"key":"a","zh":"甲","span":[700,760]},
              {"key":"b","zh":"乙","span":[710,770]},
              {"key":"c","zh":"丙","span":[740,790]},
              {"key":"d","zh":"丁","span":[900,950]}
            ],
            "HISTORICAL_JOURNEYS": [{
              "key":"a","titleZh":"甲行迹","stops":[
                {"year":701,"ancientZh":"始发","coord":[100.0,30.0],"persons":["a"]},
                {"year":744,"ancientZh":"洛阳","coord":[112.0,34.0],"persons":["a","b"]},
                {"year":750,"ancientZh":"独行","coord":[120.0,30.0],"persons":["a"]}
              ]
            }],
            "PLACE_LANDMARK_EVENTS": [
              {"id":"e1","year":744,"coord":[112.0,34.0],"site":"洛阳","zh":"甲乙相遇","persons":["a","b"]},
              {"id":"e2","year":752,"coord":[104.0,30.0],"site":"成都","zh":"乙丙唱和","persons":["b","c"]},
              {"id":"e3","year":760,"coord":[90.0,40.0],"site":"孤城","zh":"无人同行","persons":["d"]}
            ]
          }
        }
        """.trimIndent()
        val r = AtlasRepository()
        check(r.loadFromJsonText(json).isSuccess)
        return r
    }

    @Test
    fun personsTagsSurviveDecoding() {
        val r = repo()
        assertTrue("b" in r.journeyForPerson("a")!!.stops[1].persons, "JourneyStop.persons 被解析层丢了")
        assertEquals(2, r.eventsForPerson("b").size)
        assertEquals(1, r.sharedEvents("a", "b").size)
    }

    @Test
    fun threeTracksMergeAndMarkMeetings() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("a", "b", "c")), "三人应能同时载入")
        assertEquals(3, p.tracks().size)
        assertTrue(p.tracks()[0].stops.size == 3 && !p.tracks()[0].fromEvents)
        assertTrue(p.tracks()[1].fromEvents, "乙无正式行迹，必须从事件标签合成轨道")
        assertTrue(p.steps().any { it.shared && "b" in it.meeting }, "744 洛阳应标记甲乙相遇")
        assertTrue(p.steps().any { it.shared && "c" in it.meeting }, "752 成都应标记乙丙相遇")
    }

    @Test
    fun sharedEpochIsIntersectionOfAll() {
        val p = MultiJourneyPlayer(repo())
        p.load(listOf("a", "b", "c"))
        assertEquals(740..760, p.sharedEpoch())
        p.load(listOf("a", "d"))
        assertEquals(null, p.sharedEpoch(), "不同世不能硬算交集")
    }

    @Test
    fun sharedOnlyFiltersAndPlaybackStopsAtEnd() {
        val p = MultiJourneyPlayer(repo())
        p.load(listOf("a", "b", "c"))
        val all = p.size()
        p.toggleSharedOnly()
        assertTrue(p.size() < all && p.size() == p.sharedCount(), "只看同途应只剩交汇站")
        p.seek(0)
        p.togglePlaying()
        var guard = 0
        while (p.autoAdvance() && guard++ < 50) { /* 推进到末尾 */ }
        assertFalse(p.isPlaying, "到末尾必须自动停播，否则年份会被后台继续推进")
        assertTrue(p.hasNext().not())
        p.togglePlaying()
        assertTrue(p.isPlaying, "到末尾再点播放应重头开始")
        assertEquals(0, p.index())
    }

    @Test
    fun fewerThanTwoPersonsIsRejected() {
        val p = MultiJourneyPlayer(repo())
        assertFalse(p.load(listOf("a")))
        assertFalse(p.load(emptyList()))
    }

    @Test
    fun deepLinkSupportsAnyNumberOfPersons() {
        val two = DeepLinkParser.parse("yuji://atlas?persons=a,b")!!
        assertTrue(two.isMulti)
        assertEquals(listOf("a", "b"), two.persons)
        val three = DeepLinkParser.parse("?persons=a,b,c")!!
        assertTrue(three.isValid && three.isMulti)
        assertEquals(3, three.persons.size)
        val link = DeepLinkParser.buildMulti(listOf("a", "b", "c"))
        assertEquals(listOf("a", "b", "c"), DeepLinkParser.parse(link)!!.persons)
        // 旧协议不能回归
        val old = DeepLinkParser.parse("?year=744&place=洛阳")!!
        assertTrue(old.isValid && !old.isMulti)
    }

    /** 图版开窗要按这条 bbox 定尺寸：甲乙两轨合并后 100→120E / 30→34N。 */
    @Test
    fun bboxCoversAllTracks() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("a", "b")))
        val b = p.bbox()
        assertEquals(4, b.size)
        assertEquals(100.0, b[0], 0.001)
        assertEquals(30.0, b[1], 0.001)
        assertEquals(120.0, b[2], 0.001)
        assertEquals(34.0, b[3], 0.001)
    }

    /** 空轨道（加载失败）不能崩，返回空 bbox 由 UI 走兜底比例。 */
    @Test
    fun bboxIsEmptyWithoutTracks() {
        assertTrue(MultiJourneyPlayer(repo()).bbox().isEmpty())
    }
}
