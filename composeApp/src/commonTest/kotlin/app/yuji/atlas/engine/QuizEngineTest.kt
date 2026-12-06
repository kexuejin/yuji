package app.yuji.atlas.engine

import app.yuji.atlas.data.AtlasRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class QuizEngineTest {
    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s627","caption":"唐","from":618,"to":907}],
          "lore": {
            "STRATEGIC_PASSES": [
              {"key":"tongguan","ancientZh":"潼关","modernZh":"陕西潼关","coord":[110.24,34.55],"rangeZh":"关中东门","chokepointZh":"唐代安史之乱兵家必争"},
              {"key":"yumenguan","ancientZh":"玉门关","modernZh":"甘肃敦煌","coord":[93.86,40.35],"rangeZh":"丝路北道","chokepointZh":"汉武帝设关通西域"},
              {"key":"shanhaiguan","ancientZh":"山海关","modernZh":"河北秦皇岛","coord":[119.75,40.00],"rangeZh":"辽西走廊","chokepointZh":"明代长城东端雄关"}
            ]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    @Test
    fun dailyPreviewAndStartDailyAreDeterministicAndRankScales() {
        val engine = QuizEngine(repo())
        val preview = engine.dailyPreview(42)
        assertNotNull(preview)
        assertEquals(preview, engine.dailyPreview(42))

        engine.startDaily(42)
        assertEquals(1, engine.totalQuestions())
        assertEquals(preview.prompt, engine.current()?.prompt)

        val ans = engine.answer(preview.target)
        assertNotNull(ans)
        assertEquals(10, ans.points)
        assertTrue(engine.isFinished())
        assertEquals("太史令 · 舆图", engine.rank())
    }

    @Test
    fun startTangHanPrioritizesTangHanPasses() {
        val engine = QuizEngine(repo())
        engine.startTangHan(count = 2, seed = 7)
        assertEquals(2, engine.totalQuestions())
        val prompts = listOfNotNull(engine.current()?.prompt).toMutableList()
        engine.answer(listOf(110.24, 34.55))
        engine.current()?.prompt?.let { prompts += it }
        assertTrue(prompts.all { it.contains("潼关") || it.contains("玉门关") })
    }
}
