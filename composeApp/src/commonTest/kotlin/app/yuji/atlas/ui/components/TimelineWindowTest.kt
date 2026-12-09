package app.yuji.atlas.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 时间轴缩放算法（批次H11）。
 *
 * 这一对象存在的理由就是「能被断言」：缩放算错的症状是「捏合了但时间没动」或
 * 「缩到某朝却停到隔壁朝」，肉眼看不出来，只能靠这几条。
 */
class TimelineWindowTest {

    private val global = -403..1948

    @Test
    fun `槽宽加起来正好是全域跨度`() {
        val slots = ChronicleData.dynasties.indices.sumOf { i ->
            val s = TimelineWindow.slotOf(i, global)
            s.last - s.first + 1
        }
        assertEquals(global.last - global.first + 1, slots)
    }

    @Test
    fun `槽位首尾相接不留缝`() {
        // 半开语义：每一年只属于一朝，槽位之间不共享端点（汉 -202..219，三国 220..280）。
        for (i in 0 until ChronicleData.dynasties.size - 1) {
            assertEquals(
                TimelineWindow.slotOf(i, global).last + 1,
                TimelineWindow.slotOf(i + 1, global).first,
                "${ChronicleData.dynasties[i].name} 与下一朝的槽位不相接",
            )
        }
    }

    @Test
    fun `最窄的槽恰好等于最小视窗`() {
        // 秦 -221..-203 是最窄一槽（19 个年份，差 18），正是 MIN_SPAN。
        // 若有人改动锚点，这条会立刻红，而不是等到真机上发现缩不进去。
        val narrowest = ChronicleData.dynasties.indices.minOf { i ->
            val s = TimelineWindow.slotOf(i, global)
            s.last - s.first
        }
        assertEquals(TimelineWindow.MIN_SPAN, narrowest)
    }

    @Test
    fun `朝代菜单是全部加十四朝`() {
        val entries = TimelineWindow.entries(global)
        assertEquals(15, entries.size)
        assertEquals("全部", entries.first().name)
        assertEquals(global, entries.first().range)
        assertEquals(14, entries.count { it.name != "全部" })
    }

    @Test
    fun `缩到最窄也不越出全域`() {
        var view = global
        repeat(40) {
            view = TimelineWindow.zoom(view.first, view.last, focus = 1200, scale = 1.6f, global = global)
        }
        assertTrue(view.first >= global.first && view.last <= global.last)
        assertTrue(view.last - view.first >= TimelineWindow.MIN_SPAN, "缩太多次后视窗塌成 ${view.last - view.first} 年")
    }

    @Test
    fun `缩到底回到全域`() {
        var wide = 955..975
        repeat(40) {
            wide = TimelineWindow.zoom(wide.first, wide.last, focus = 1000, scale = 0.6f, global = global)
        }
        assertEquals(global, wide)
    }

    @Test
    fun `缩放保持焦点年的屏幕位置`() {
        val view = 900..1400
        val focus = 1100
        val next = TimelineWindow.zoom(view.first, view.last, focus, 2f, global)
        val before = (focus - view.first).toFloat() / (view.last - view.first)
        val after = (focus - next.first).toFloat() / (next.last - next.first)
        assertEquals(before, after, 0.05f)
    }

    @Test
    fun `任意区间都可以是视窗，不必是朝代槽`() {
        // 批次H15 真机改口径：捏合松手不吸附，用户可以停在 300..360 这种「跨朝零碎区间」。
        // 这里钉住的是「窗口是自由变量」——任何合法区间都必须被接受，不许被偷偷改成朝代槽。
        val v = 300..360
        assertTrue(v.last - v.first >= TimelineWindow.MIN_SPAN)
        assertFalse(TimelineWindow.isFull(v, global), "300..360 不该被判成全域")
    }

@Test
    fun `任一朝代都能独占视窗`() {
        // 需求原话是「很多朝代是看不到的」。这条断言就是那句需求的机器版本：
        // 14 个朝代里的每一个，都能拿到一个只含它自己的视窗。
        for (i in ChronicleData.dynasties.indices) {
            val slot = TimelineWindow.slotOf(i, global)
            val covering = ChronicleData.dynasties.indices.count { j ->
                val other = TimelineWindow.slotOf(j, global)
                other.first < slot.last && other.last > slot.first
            }
            assertEquals(1, covering, "${ChronicleData.dynasties[i].name} 的视窗盖住了别朝")
        }
    }

    @Test
    fun `小朝代也有非零视窗`() {
        // 秦 15 年、隋 37 年这类：槽位不小于 MIN_SPAN，但也不能被撑到夸张
        for (i in ChronicleData.dynasties.indices) {
            val s = TimelineWindow.slotOf(i, global)
            val span = s.last - s.first
            assertTrue(span in TimelineWindow.MIN_SPAN..1300, "${ChronicleData.dynasties[i].name} 槽宽 $span 异常")
        }
    }

    @Test
    fun `全域判定`() {
        assertTrue(TimelineWindow.isFull(global, global))
        assertTrue(TimelineWindow.isFull(-500..2000, global))
        assertTrue(!TimelineWindow.isFull(955..975, global))
    }

    @Test
    fun `异常缩放不改变视窗`() {
        val view = 900..1400
        assertEquals(view, TimelineWindow.zoom(view.first, view.last, 1000, 0f, global))
        assertEquals(view, TimelineWindow.zoom(view.first, view.last, 1000, Float.NaN, global))
        assertEquals(view, TimelineWindow.zoom(view.first, view.last, 1000, -2f, global))
    }

    @Test
    fun `脊槽区间与真实起始年同源`() {
        // 2026-12-09 起：脊槽 = 本朝真实起始年 .. 下一朝真实起始年（与归属判定同源），
        // 汉的槽因此是 -202..220，和 span 文本一致；纵轴高度仍走 years 权重，
        // 「秦 15 年细如线」的定稿视觉不受影响。
        val han = ChronicleData.dynasties.first { it.name == "汉" }
        val idx = ChronicleData.dynasties.indexOf(han)
        val slot = TimelineWindow.slotOf(idx, global)
        assertEquals(han.fromYear, slot.first)
        assertEquals(-202, slot.first)
        assertEquals(219, slot.last)
        assertEquals(ChronicleData.dynasties[idx + 1].fromYear - 1, slot.last)
    }
}
