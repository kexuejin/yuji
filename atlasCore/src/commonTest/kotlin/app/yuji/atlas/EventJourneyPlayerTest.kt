package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.engine.EventJourneyPlayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 事件行迹：故事与人物共用 PERSON_PROFILES，必须按 isStory 分流，不能把故事当人物播放。 */
class EventJourneyPlayerTest {
    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"a","from":700,"to":760,"features":[]}],
          "lore": {
            "PERSON_PROFILES": [
              {"key":"someone","zh":"某人","span":[700,760]},
              {"key":"war","zh":"测试战事","isStory":true,"courtesyZh":"700—702","camps":[
                {"key":"red","zh":"甲军","color":"#b53826"},
                {"key":"blue","zh":"乙军","color":"#2b5b84"}
              ],"stops":[
                {"year":700,"camp":"red","ancientZh":"甲城","coord":[100.0,30.0],"titleZh":"起兵",
                 "descZh":"甲军起兵","actors":[{"zh":"甲将","key":"a","camp":"red"}]},
                {"year":701,"camp":"blue","ancientZh":"乙城","coord":[110.0,35.0],"fromCoord":[100.0,30.0],
                 "via":[[105.0,33.0]],"titleZh":"迎战","descZh":"乙军迎战",
                 "prongs":[{"fromCoord":[112.0,31.0],"camp":"blue"}]},
                {"year":702,"camp":"red","ancientZh":"甲城","coord":[100.0,30.0],"fromCoord":[110.0,35.0],
                 "titleZh":"还师","descZh":"甲军还师","isMapChange":true}
              ]}
            ],
            "HISTORICAL_JOURNEYS": []
          }
        }
        """.trimIndent()
        val r = AtlasRepository()
        check(r.loadFromJsonText(json).isSuccess)
        return r
    }

    @Test
    fun storiesAreSeparatedFromPersonsAndKeepStops() {
        val r = repo()
        assertEquals(listOf("someone"), r.persons().map { it.key }, "isStory 档案不能混进人物列表")
        assertEquals(listOf("war"), r.stories().map { it.key })
        assertEquals(3, r.story("war")!!.stops.size)
        assertEquals(2, r.story("war")!!.camps.size)
        assertTrue(r.story("war")!!.stops[1].fromCoord.isNotEmpty(), "行军来路必须接住")
        assertTrue(r.story("war")!!.stops[1].via.isNotEmpty(), "行军折点必须接住")
        assertTrue(r.story("war")!!.stops[1].prongs.isNotEmpty(), "合围支路必须接住")
    }

    @Test
    fun playerWalksStopsAndBboxCoversProngs() {
        val p = EventJourneyPlayer(repo())
        assertTrue(p.load("war"))
        assertEquals(3, p.size())
        assertTrue(p.currentStop()?.ancientZh == "甲城")
        assertTrue(p.next()?.ancientZh == "乙城")
        p.seek(2)
        assertTrue(p.currentStop()!!.isMapChange)
        assertFalse(p.hasNext())
        // bbox 必须含 100/110 的站点与 112 的合围起点
        val b = p.bbox()
        assertEquals(100.0, b[0], 0.001)
        assertEquals(112.0, b[2], 0.001)
    }

    @Test
    fun loadRejectsPersonAndUnknownKey() {
        val p = EventJourneyPlayer(repo())
        assertFalse(p.load("someone"), "人物不是事件故事")
        assertFalse(p.load("missing"))
    }

    @Test
    fun eventDeepLinkRoundtrip() {
        val t = DeepLinkParser.parse("yuji://atlas?event=anshi")!!
        assertTrue(t.isEvent && t.isValid)
        assertEquals("anshi", t.eventKey)
        assertFalse(t.isMulti)
        assertEquals("anshi", DeepLinkParser.parse(DeepLinkParser.buildEvent("anshi"))!!.eventKey)
    }

    @Test
    fun togglePlayingAtEndRewindsToStart() {
        val p = EventJourneyPlayer(repo())
        assertTrue(p.load("war"))
        p.seek(p.size() - 1)
        assertFalse(p.hasNext())
        assertFalse(p.isPlaying)
        p.togglePlaying()
        assertTrue(p.isPlaying)
        assertEquals(0, p.index())
    }
}
