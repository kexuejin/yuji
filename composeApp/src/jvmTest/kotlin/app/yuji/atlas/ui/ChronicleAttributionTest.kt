package app.yuji.atlas.ui

import app.yuji.atlas.ui.components.ChronicleData
import app.yuji.atlas.ui.components.TimelineWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 编年带「归属年」回归（2026-12-09 真机 bug 的钉子）。
 *
 * 现场：从明包点「去逛此包」跳到 1368 年（太祖建明），时间轴胶囊却显示「元 · 97年」，
 * 而同一栏的视窗是 1368—1644。根因是 [ChronicleData.dynasties] 里存的年份当时是
 * **跳转锚点**（明 = 1407），却被 `dynastyForYear` 当成归属边界，1368—1406 全被判成元；
 * 脊槽 `TimelineWindow.slotOf` 也用同一批锚点，于是「点明进 1407—1644」与「1368 标为元」
 * 互相咬死，任何一处单独改都会更乱。
 *
 * 现在 [app.yuji.atlas.ui.components.DynastySpan.fromYear] 统一承担「真实起始年」，
 * 归属、脊槽、插值起点全部同源；[app.yuji.atlas.ui.components.DynastySpan.years] 只决定
 * 书脊的视觉高度。本文件把这些边界逐个钉死，防止以后又有人把锚点塞回 fromYear。
 */
class ChronicleAttributionTest {

    @Test
    fun everyDynastyStartsAtItsOwnFromYear() {
        ChronicleData.dynasties.forEachIndexed { index, d ->
            assertEquals(d, ChronicleData.dynastyForYear(d.fromYear), "${d.name} 的起始年应归属自己")
            if (index > 0) {
                val prev = ChronicleData.dynasties[index - 1]
                assertEquals(prev, ChronicleData.dynastyForYear(d.fromYear - 1), "${d.name} 起始年的前一年应仍归 ${prev.name}")
            }
        }
    }

    /** 真机复现的那条：1368 建明、1367 仍是元；1643 明、1644 清。 */
    @Test
    fun mingAndQingTransitionYearsAreAttributedCorrectly() {
        assertEquals("元", ChronicleData.dynastyForYear(1367).name)
        assertEquals("明", ChronicleData.dynastyForYear(1368).name)
        assertEquals("明", ChronicleData.dynastyForYear(1406).name)
        assertEquals("明", ChronicleData.dynastyForYear(1643).name)
        assertEquals("清", ChronicleData.dynastyForYear(1644).name)
        assertEquals("民国", ChronicleData.dynastyForYear(1948).name)
    }

    /** 脊槽边界必须等于真实起始年，否则「点某朝」与「某年归属」又会各说各话。 */
    @Test
    fun slotsMatchRealDynastyStarts() {
        val global = -403..1948
        val d = ChronicleData.dynasties
        d.forEachIndexed { index, span ->
            val slot = TimelineWindow.slotOf(index, global)
            assertEquals(span.fromYear, slot.first, "${span.name} 的脊槽起点应为真实起始年")
            val expectedEnd = if (index == d.lastIndex) global.last
            else (d[index + 1].fromYear - 1)
            assertEquals(expectedEnd, slot.last, "${span.name} 的脊槽终点应为下一朝起始年的前一年")
        }
    }

    @Test
    fun realRangesAreContiguousAndCoverGlobalSpan() {
        val global = -403..1948
        val d = ChronicleData.dynasties
        assertEquals(global.first, d.first().fromYear)
        d.zipWithNext().forEach { (a, b) ->
            assertTrue(b.fromYear > a.fromYear, "${b.name} 必须晚于 ${a.name}")
            val ai = d.indexOf(a)
            assertEquals(b.fromYear, ChronicleData.endOf(ai, global), "${a.name} 的真实结束年应接上 ${b.name}")
            assertEquals(a.fromYear, ChronicleData.realRangeOf(ai, global).first)
            assertEquals(b.fromYear - 1, ChronicleData.realRangeOf(ai, global).last)
        }
        // 民国收在全域末：1948 是疆域最后一年。
        assertEquals(global.last, ChronicleData.realRangeOf(d.lastIndex, global).last)
    }

    /** 时间轴吸附点必须包含全部真实起始年（否则拖到边界会吸不准）。 */
    @Test
    fun snapAnchorsContainEveryRealStart() {
        val global = -403..1948
        val anchors = TimelineWindow.anchors(global)
        ChronicleData.dynasties.forEach { span ->
            assertTrue(span.fromYear in anchors, "吸附点缺 ${span.name} 的起始年 ${span.fromYear}")
        }
    }
}
