package app.yuji.atlas

import app.yuji.atlas.engine.MultiJourneyFolds
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 折带切分口径：折痕只能落在「真的没有站点的经度空档」里，且必须在高度/放大护栏之内。
 * 用合成数据钉住规则，真实数据的表现另见 jvmTest 的 MultiJourneyFoldRealDataTest。
 */
class MultiJourneyFoldTest {
    private val w = 393f
    private val h = w * 2.17f

    /** 等间距长条：折痕应该落在中线附近，两折站数相当。 */
    @Test
    fun `even strip folds once near the middle`() {
        val pts = (0 until 20).map { i -> (75.0 + i * 2.34) to (30.0 + (i % 6)) }
        val panels = MultiJourneyFolds.plan(pts, w, h)
        assertEquals(2, panels.size, "20 站等距长条应折成两折，实际 ${panels.map { it.stopCount }}")
        assertEquals(20, panels.sumOf { it.stopCount }, "两折站数应恰好覆盖全部站点")
        assertEquals(10, panels[0].stopCount, "两折应当均分")
        val cut = panels[0].lonHi
        assertTrue(cut in 95.0..100.0, "切点应在中线附近，实际 $cut")
        assertTrue(panels[0].bbox[2] < cut && panels[1].bbox[0] > cut, "两折经度范围不得交叠")
    }

    /** 密集聚落 + 一个孤悬远点：没有 1° 以上的空档，不许切（否则孤立点占掉一整折）。 */
    @Test
    fun `single outlier does not earn its own panel`() {
        val cluster = (0 until 19).map { i -> (104.0 + i * 0.5) to (30.0 + (i % 7)) }
        val pts = cluster + ((75.0 to 42.8))
        val panels = MultiJourneyFolds.plan(pts, w, h)
        assertEquals(1, panels.size, "只有孤点与聚落时不该折，实际 ${panels.map { it.stopCount }}")
    }

    /** 纬度被撑开时两折都会变高：总高超过视口 60% 就回退单带。 */
    @Test
    fun `tall latitude span falls back to a single band`() {
        val pts = (0 until 20).map { i -> (75.0 + i * 2.34) to if (i % 2 == 0) 19.5 else 42.0 }
        val panels = MultiJourneyFolds.plan(pts, w, h)
        assertEquals(1, panels.size, "纬度 22.5° 撑高后单折就超预算，应回退单带")
    }

    /** maxPanels=1 是显式的「不折」开关。 */
    @Test
    fun `maxPanels one disables folding`() {
        val pts = (0 until 20).map { i -> (75.0 + i * 2.34) to (30.0 + (i % 6)) }
        assertEquals(1, MultiJourneyFolds.plan(pts, w, h, maxPanels = 1).size)
    }

    /** 自然高与比例尺自洽：h = w / aspect，且两折相加等于总高。 */
    @Test
    fun `natural height matches aspect ratio`() {
        val pts = (0 until 20).map { i -> (75.0 + i * 2.34) to (30.0 + (i % 6)) }
        val panels = MultiJourneyFolds.plan(pts, w, h)
        assertEquals(2, panels.size)
        panels.forEach { p ->
            val spanLon = p.bbox[2] - p.bbox[0]
            val spanLat = p.bbox[3] - p.bbox[1]
            assertTrue(abs(p.naturalHeight(w) - w * (spanLat / spanLon).toFloat()) < 0.01f)
            assertTrue(abs(p.scale(w) - (w / spanLon).toFloat()) < 0.01f)
        }
        assertTrue(panels.sumOf { it.naturalHeight(w).toDouble() } <= (h * MultiJourneyFolds.MAX_HEIGHT_RATIO).toDouble() + 0.01)
    }
}
