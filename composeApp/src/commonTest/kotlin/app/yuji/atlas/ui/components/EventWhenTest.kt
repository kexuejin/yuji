package app.yuji.atlas.ui.components

import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.MilestoneSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 批次 H18：大事的日期与出处格式化。
 *
 * 这些断言的现实来源：757 条大事里 101 条带月份、199 条有史源，
 * 其余六成没有——缺的时候必须安静地不显示，而不是写「出处不详」。
 */
class EventWhenTest {

    private fun ev(year: Int, month: Float? = null) =
        LandmarkEvent(id = "x:$year", year = year, month = month, site = "范阳")

    @Test
    fun `没有月份就只写年份`() {
        assertEquals("755", EventWhen.short(ev(755)))
        assertEquals("前 206", EventWhen.short(ev(-206)))
    }

    @Test
    fun `一月称正月，十一月不是十一月十五`() {
        assertEquals("正月", EventWhen.monthZh(1f))
        assertEquals("十一月", EventWhen.monthZh(11f))
        assertEquals("755 年十一月", EventWhen.short(ev(755, 11f)))
        assertEquals("前 206 年十月", EventWhen.short(ev(-206, 10f)))
        // 上游用 8.5 表示八月中段（秋汛），别四舍五入成别的月
        assertEquals("八月中", EventWhen.monthZh(8.5f))
        assertEquals("正月中", EventWhen.monthZh(1.5f))
    }

    @Test
    fun `越界月份当没有月份`() {
        assertNull(EventWhen.monthZh(0f))
        assertNull(EventWhen.monthZh(13f))
        assertEquals("755", EventWhen.short(ev(755, 13f)))
    }

    @Test
    fun `出处按书名与卷次写`() {
        assertEquals(
            "据《资治通鉴》卷217",
            EventWhen.sourcesLine(listOf(MilestoneSource(book = "资治通鉴", loc = "卷217"))),
        )
        // 没有卷次只写书名；两条并列；第三条起折成「等 N 种」
        assertEquals("据《史记》", EventWhen.sourcesLine(listOf(MilestoneSource(book = "史记"))))
        assertEquals(
            "据《史记》卷7、《资治通鉴》卷10",
            EventWhen.sourcesLine(
                listOf(
                    MilestoneSource(book = "史记", loc = "卷7"),
                    MilestoneSource(book = "资治通鉴", loc = "卷10"),
                ),
            ),
        )
        assertEquals(
            "据《史记》卷7、《汉书》卷1 等 3 种",
            EventWhen.sourcesLine(
                listOf(
                    MilestoneSource(book = "史记", loc = "卷7"),
                    MilestoneSource(book = "汉书", loc = "卷1"),
                    MilestoneSource(book = "资治通鉴", loc = "卷2"),
                ),
            ),
        )
    }

    @Test
    fun `没有出处就返回空，不编造`() {
        assertNull(EventWhen.sourcesLine(emptyList()))
    }
}
