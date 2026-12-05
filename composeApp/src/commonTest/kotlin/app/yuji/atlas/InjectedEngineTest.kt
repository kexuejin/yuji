package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.JourneyPlayer
import app.yuji.atlas.engine.QuizEngine
import app.yuji.atlas.engine.TimelineEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 用最小样本 JSON 注入，验证引擎逻辑（不依赖 15MB 数据包）。 */
class InjectedEngineTest {
    private fun sampleRepo(): AtlasRepository {
        val json = """
        {
          "snapshots": [
            {"name":"a","from":-403,"to":-221,"caption":"战国","features":[]},
            {"name":"b","from":-221,"to":-206,"caption":"秦","features":[]},
            {"name":"c","from":-206,"to":220,"caption":"汉","features":[]}
          ],
          "lore": {
            "PERSON_PROFILES": [{"key":"sushi","zh":"苏轼","en":"Su Shi","span":[1037,1101]}],
            "HISTORICAL_JOURNEYS": [{
              "key":"sushi","titleZh":"苏轼行迹","stops":[
                {"year":1037,"ancientZh":"眉州","titleZh":"出生"},
                {"year":1080,"ancientZh":"黄州","titleZh":"贬黄州"},
                {"year":1097,"ancientZh":"儋州","titleZh":"贬海南"}
              ]
            }],
            "STRATEGIC_PASSES": [
              {"key":"yangguan","ancientZh":"阳关","modernZh":"敦煌","coord":[94.1,40.0],"appear":-100},
              {"key":"hangu","ancientZh":"函谷关","modernZh":"灵宝","coord":[110.92,34.63],"appear":-403,"vanish":200}
            ],
            "CHINESE_ERA_SPANS": [[-403,"周威烈王",23,"周威烈王","King Weilie"],[-221,"秦始皇",26,"秦始皇","Qin"]]
          }
        }
        """.trimIndent()
        val repo = AtlasRepository()
        check(repo.loadFromJsonText(json).isSuccess)
        return repo
    }

    @Test
    fun timelineSeeksAndClamps() {
        val t = TimelineEngine(sampleRepo())
        assertEquals(-403, t.year())
        assertEquals(3, t.stations().size)
        t.seek(-190)
        assertEquals("c", t.currentSnapshot()?.name) // -190 落在 c(-206..220) 范围
        t.seek(99999)
        assertEquals(220, t.year()) // 钳制到 data max（最大 toYear = 220）
    }

    @Test
    fun journeyPlayerAdvances() {
        val j = JourneyPlayer(sampleRepo())
        assertTrue(j.load("sushi"))
        assertEquals(0, j.index())
        assertEquals("眉州", j.currentStop()?.ancientZh)
        j.next(); assertEquals("黄州", j.currentStop()?.ancientZh)
        j.next(); assertEquals("儋州", j.currentStop()?.ancientZh)
        assertTrue(!j.hasNext())
    }

    @Test
    fun quizScoresByDistance() {
        val q = QuizEngine(sampleRepo())
        q.start(count = 2, seed = 1)
        assertTrue(q.totalQuestions() <= 2)
        val target = q.current()!!.target
        val ans = q.answer(target) // 正中靶心
        assertEquals(10, ans!!.points)
        assertEquals(10, q.score())
    }

    @Test
    fun quizPromptNeverRevealsModernName() {
        // 上游核心规则：题干不剧透今名，凭山河线索扎针。今名只能在 reveal 里出现。
        val q = QuizEngine(sampleRepo())
        q.start(count = 2, seed = 7)
        val question = q.current()!!
        assertTrue(!question.prompt.contains("敦煌"), "题干剧透今名：${question.prompt}")
        assertTrue(!question.prompt.contains("灵宝"), "题干剧透今名：${question.prompt}")
        assertTrue(question.prompt.contains("阳关") || question.prompt.contains("函谷关"),
            "题干应保留古名：${question.prompt}")
        assertTrue(question.reveal.contains("→"), "揭晓文案应有古今对照：${question.reveal}")
    }

    @Test
    fun quizRoundAdvancesOnRestart() {
        val q = QuizEngine(sampleRepo())
        val first = q.round
        q.start(count = 1, seed = 1)
        val second = q.round
        q.start(count = 1, seed = 2)
        assertTrue(second > first && q.round > second, "start() 每局必须递增 round：$first/$second/${q.round}")
    }

    @Test
    fun passesWithNullVanishStayVisibleInLaterYears() {
        // review P1-1 回归：直接调用生产函数 buildMarkers，不在测试里重实现过滤逻辑（否则是假绿）
        val repo = sampleRepo()
        val visible = app.yuji.atlas.map.buildMarkers(repo, 1079).map { it.id }
        assertTrue(visible.contains("pass:yangguan"), "vanish=null 的阳关应在 1079 年可见，实际=$visible")
        assertTrue(!visible.contains("pass:hangu"), "vanish=200 的函谷关不应在 1079 年可见，实际=$visible")
    }

    @Test
    fun eraFieldsHaveNoQuotes() {
        // review P1-4 回归：JsonPrimitive.toString() 带引号，必须用 content
        val era = sampleRepo().eraForYear(-300)!!
        assertEquals("周威烈王", era.emperorZh)
        assertEquals("周威烈王", era.era)
        assertTrue(!era.emperorZh.contains("\""), "帝王年号不应带引号")
    }
}
