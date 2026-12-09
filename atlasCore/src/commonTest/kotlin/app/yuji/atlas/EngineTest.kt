package app.yuji.atlas

import app.yuji.atlas.engine.QuizEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineTest {
    @Test
    fun haversineKnownDistance() {
        // 北京(116.4,39.9) → 上海(121.47,31.23) 约 1068 km
        val d = QuizEngine.haversineKm(listOf(116.4, 39.9), listOf(121.47, 31.23))
        assertTrue(d > 1000 && d < 1150, "distance=$d")
    }

    @Test
    fun haversineSamePointIsZero() {
        val d = QuizEngine.haversineKm(listOf(108.94, 34.26), listOf(108.94, 34.26))
        assertTrue(d < 0.01, "distance=$d")
    }

    @Test
    fun rankThresholds() {
        // review P2：删除 assertTrue(true) 假测试，真实校验 rank() 分档
        val passes = (0 until 10).joinToString(",") { i ->
            """{"key":"p$i","ancientZh":"关$i","coord":[${100 + i},34]}"""
        }
        val repo = app.yuji.atlas.data.AtlasRepository()
        val loaded = repo.loadFromJsonText("""{"lore":{"STRATEGIC_PASSES":[$passes]}}""")
        assertTrue(loaded.isSuccess, "合成数据应能解析，实际: ${loaded.exceptionOrNull()?.message}")
        // 全部答对 → 满分 → 最高档
        // rank 阈值按 10 题 × 10 分 = 100 设计，必须用 10 题
        val perfect = QuizEngine(repo).apply {
            start(count = 10, seed = 7)
            repeat(10) { answer(current()!!.target) }
        }
        assertEquals(100, perfect.score())
        assertEquals("太史令 · 舆图", perfect.rank())

        // 全部答错（距目标极远）→ 0 分 → 最低档
        val zero = QuizEngine(repo).apply {
            start(count = 10, seed = 7)
            repeat(10) { answer(listOf(0.0, 0.0)) }
        }
        assertEquals(0, zero.score())
        assertEquals("书吏 · 见习", zero.rank())
    }
}
