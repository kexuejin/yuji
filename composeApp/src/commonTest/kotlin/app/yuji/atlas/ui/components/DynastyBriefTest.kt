package app.yuji.atlas.ui.components

import app.yuji.atlas.model.DynastyBriefInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 批次 H19：哪个朝代算「当前这一朝」，以及这一朝的简介怎么挑。 */
class DynastyBriefTest {

    private val global = ChronicleData.dynasties.first().fromYear..1948

    // 上游原样：西汉 / 东汉 是两条，书脊只有「汉」一档
    private val briefs = listOf(
        DynastyBriefInfo("西汉", "长安", "汉承秦制，都长安。", -202, 9),
        DynastyBriefInfo("东汉", "洛阳", "光武中兴，都洛阳。", 25, 220),
        DynastyBriefInfo("中华民国", "南京", "民国肇建。", 1912, 1949),
        DynastyBriefInfo("中华人民共和国", "北京", "1949 年以后。", 1949, 2027),
    )

    @Test
    fun `全域不属于任何一朝`() {
        assertNull(DynastyBrief.slotOfWindow(global, global))
        // 随手捏合出来的区间也不属于——那时视线里不止一朝，写谁的都城都是错的
        assertNull(DynastyBrief.slotOfWindow(300..360, global))
    }

    @Test
    fun `点进汉就是汉那一朝`() {
        val han = ChronicleData.dynasties.indexOfFirst { it.name == "汉" }
        val slot = TimelineWindow.slotOf(han, global)
        assertEquals(han, DynastyBrief.slotOfWindow(slot, global))
    }

    @Test
    fun `同一朝代按年份分到对的那一段`() {
        assertEquals("西汉", DynastyBrief.briefAt(briefs, -111)?.title)
        assertEquals("西汉", DynastyBrief.briefAt(briefs, 9)?.title)
        assertEquals("东汉", DynastyBrief.briefAt(briefs, 25)?.title)
        assertEquals("东汉", DynastyBrief.briefAt(briefs, 150)?.title)
        assertEquals("中华民国", DynastyBrief.briefAt(briefs, 1948)?.title)
    }

    @Test
    fun `不在任何简介区间里就返回空`() {
        assertNull(DynastyBrief.briefAt(briefs, -300))
        // 220—1912 之间的年份这批 fixture 没覆盖，同样必须返回空而不是硬塞一条
        assertNull(DynastyBrief.briefAt(briefs, 800))
    }

    @Test
    fun `区间重叠时取最窄的一条`() {
        val wide = DynastyBriefInfo("大区", "", "宽。", 0, 2000)
        val narrow = DynastyBriefInfo("细分", "", "窄。", 900, 1000)
        assertEquals("细分", DynastyBrief.briefAt(listOf(wide, narrow), 950)?.title)
        assertEquals("大区", DynastyBrief.briefAt(listOf(wide, narrow), 300)?.title)
    }

    @Test
    fun `都城缺了就不写这一截`() {
        assertNull(DynastyBrief.seatLine(DynastyBriefInfo("元", "", "元。")))
        assertEquals(
            "都城 咸阳（秦）· 洛阳（周）· 七雄都城",
            DynastyBrief.seatLine(DynastyBriefInfo("战国", "咸阳（秦）· 洛阳（周）· 七雄都城", "战国。")),
        )
    }

    @Test
    fun `摘要只取前两句且不吞标点`() {
        val b = DynastyBriefInfo("汉", "", "汉承秦制。都长安。其后有东汉。")
        assertEquals("汉承秦制。都长安。", DynastyBrief.summary(b, sentences = 2))
        assertEquals("", DynastyBrief.summary(DynastyBriefInfo("空", "", "  ")))
    }
}
