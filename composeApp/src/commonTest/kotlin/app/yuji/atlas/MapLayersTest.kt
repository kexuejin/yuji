package app.yuji.atlas

import app.yuji.atlas.map.visibleInYear
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoProperties
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 批次3 分层管线门禁：动态图层按年过滤的边界语义。
 * 对齐上游 app.js:3524-3535：appear/vanish 半开 [appear, vanish)，from/to 闭 [from, to]，null 永存。
 * 不测这些边界，图层就会在起始/终止年错位一整年（且反向自测要能翻红）。
 */
class MapLayersTest {
    private fun feat(
        appear: Int? = null, vanish: Int? = null,
        fromYear: Int? = null, toYear: Int? = null,
    ) = GeoFeature(properties = GeoProperties(appear = appear, vanish = vanish, fromYear = fromYear, toYear = toYear))

    @Test
    fun permanentLayerIsAlwaysVisible() {
        // 全 null = 永存，不能被 coerce 成 0 造成空区间
        val f = feat()
        for (y in listOf(-500, 0, 1, 403, 1644, 1946)) {
            assertTrue(visibleInYear(f, y), "永存图层在 $y 年不应消失")
        }
    }

    @Test
    fun appearVanishAreHalfOpen() {
        val f = feat(appear = 1000, vanish = 1100)
        assertFalse(visibleInYear(f, 999), "appear 前一年不可见")
        assertTrue(visibleInYear(f, 1000), "appear 当年可见（闭）")
        assertTrue(visibleInYear(f, 1099), "vanish 前一年可见")
        assertFalse(visibleInYear(f, 1100), "vanish 当年不可见（开）——反向自测翻红点")
        assertFalse(visibleInYear(f, 1101), "vanish 后不可见")
    }

    @Test
    fun fromToAreClosed() {
        val f = feat(fromYear = 618, toYear = 907)
        assertFalse(visibleInYear(f, 617), "from 前一年不可见")
        assertTrue(visibleInYear(f, 618), "from 当年可见（闭）")
        assertTrue(visibleInYear(f, 907), "to 当年仍可见（闭）——反向自测翻红点")
        assertFalse(visibleInYear(f, 908), "to 后一年不可见")
    }

    @Test
    fun combinedIntervalsIntersect() {
        // 廊道同时带 from/to 与 appear/vanish：两者必须同时满足（交集）
        val f = feat(appear = 600, vanish = 800, fromYear = 700, toYear = 900)
        assertFalse(visibleInYear(f, 650), "满足 appear 但未到 from，不可见")
        assertTrue(visibleInYear(f, 750), "两区间交集内可见")
        assertFalse(visibleInYear(f, 850), "已过 vanish，即使未到 to 也不可见")
    }
}
