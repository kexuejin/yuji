package app.yuji.atlas.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 批次 E2：「此地历代归属」的两件纯逻辑——跨期折叠与年份文案。
 * 这两块错了不会崩，只会让卡片说假话（把「一直属楚」写成三次易主，或把公元前写成公元）。
 */
class PolityHistoryTest {

    private fun own(year: Int, era: String, polity: String?) =
        EraOwnership(year = year, eraZh = era, polityZh = polity, regionZh = null)

    @Test
    fun `连续同一政权只留第一期`() {
        val rows = listOf(
            own(-403, "战国", "楚"),
            own(-221, "秦", "秦"),
            own(-202, "西汉", "楚"),
        )
        val t = ownershipTransitions(rows)
        assertEquals(3, t.size)
        assertEquals("楚", t[0].polityZh)
        assertEquals("秦", t[1].polityZh)
        // 兜回来仍算一次易主：西汉的「楚」是诸侯国，与战国的楚不是一回事
        assertEquals("楚", t[2].polityZh)
    }

    @Test
    fun `无载年份不占行也不打断连续性`() {
        val rows = listOf(
            own(-403, "战国", "楚"),
            own(-221, "秦", null),        // 这一年此处不在疆域内（例如海上）
            own(-202, "西汉", "楚"),
        )
        val t = ownershipTransitions(rows)
        assertEquals(1, t.size)
        assertEquals("战国", t[0].eraZh)
    }

    @Test
    fun `全无载返回空表`() {
        val rows = listOf(
            own(-403, "战国", null),
            own(-221, "秦", null),
        )
        assertTrue(ownershipTransitions(rows).isEmpty())
    }

    @Test
    fun `代表年份都取自真实分片`() {
        // 分片名由数据管线生成；写死是有意的——改名时这条会红，而不是静默少答几期
        assertEquals(15, PolityHistory.ANCHORS.size)
        val names = PolityHistory.ANCHORS.map { it.first }
        assertEquals(names.size, names.distinct().size)
    }

    @Test
    fun `年份文案口径统一`() {
        assertEquals("公元前 403 年", app.yuji.atlas.ui.yearLabel(-403))
        assertEquals("公元 1127 年", app.yuji.atlas.ui.yearLabel(1127))
        assertEquals("前 403", app.yuji.atlas.ui.yearShortLabel(-403))
        assertEquals("1127", app.yuji.atlas.ui.yearShortLabel(1127))
        // 区间：同为公元前只写一次纪元；跨纪元才写全
        assertEquals("公元前 403 – 221 年", app.yuji.atlas.ui.yearSpanLabel(-403, -221))
        assertEquals("公元前 2 年 – 公元 5 年", app.yuji.atlas.ui.yearSpanLabel(-2, 5))
        assertEquals("1127 – 1141 年", app.yuji.atlas.ui.yearSpanLabel(1127, 1141))
    }

    // ---------- 批次 G1：当前年份落在哪一片 ----------

    @Test
    fun `当前年份取它之前最近的一片`() {
        val rows = listOf(
            own(-403, "战国", "楚"),
            own(-221, "秦", "秦"),
            own(679, "唐", "唐"),
            own(1038, "北宋", "宋"),
        )
        assertEquals("唐", latestEraAt(rows, 900)?.polityZh)
        assertEquals("宋", latestEraAt(rows, 1120)?.polityZh)
        // 正落在片内也取这一片（边界含端点）
        assertEquals("宋", latestEraAt(rows, 1038)?.polityZh)
        assertEquals("楚", latestEraAt(rows, -403)?.polityZh)
    }

    @Test
    fun `早于最早一片时没有答案`() {
        val rows = listOf(own(-403, "战国", "楚"))
        assertTrue(latestEraAt(rows, -500) == null)
    }

    @Test
    fun `最近一片无载时答无载而不是回退到更早的政权`() {
        // 这座城在北宋已不在载籍：折叠后的换手行只剩战国，若只在换手行里找，
        // 「1120 年」会被答成战国/楚——比不答更错。latestEraAt 必须看未折叠的全表。
        val rows = listOf(
            own(-403, "战国", "楚"),
            own(1038, "北宋", null),
        )
        val at = latestEraAt(rows, 1120)
        assertEquals(1038, at?.year)
        assertTrue(at?.polityZh == null)
    }

    @Test
    fun `片覆盖区间的短写法`() {
        assertEquals("679—685", app.yuji.atlas.ui.yearSpanShort(679, 685))
        assertEquals("前 403—331", app.yuji.atlas.ui.yearSpanShort(-403, -331))
        assertEquals("前 2—5", app.yuji.atlas.ui.yearSpanShort(-2, 5))
        // 单片只有一年时不写一个重复的区间
        assertEquals("1407", app.yuji.atlas.ui.yearSpanShort(1407, 1407))
    }

    // ---------- 批次 H2：同年片 ----------

    @Test
    fun `当前答案指向清单里代表该政权的那一行`() {
        val rows = listOf(
            own(679, "唐", "唐"),
            own(951, "五代", "后周"),
            own(1038, "北宋", "宋"),
        )
        // 清单里代表「后周」的是 951 那一行——即便答案来自 947 年的同年片
        val answer = EraOwnership(year = 947, eraZh = "", polityZh = "后周", regionZh = "关内道", toYear = 950)
        assertEquals(951, rowForAnswer(rows, answer)?.year)
    }

    @Test
    fun `清单里没有这个政权时不垫底`() {
        val rows = listOf(own(679, "唐", "唐"), own(1407, "明", "明"))
        // 1643 年的同年片答「大顺」：十五片代表疆域里没有它，不能随便指一行糊弄
        assertNull(rowForAnswer(rows, EraOwnership(1643, "", "大顺（李自成）", "陕西", 1643)))
        // 无载 / 没有答案 → 同样不垫底
        assertNull(rowForAnswer(rows, EraOwnership(1643, "", null, null, 1643)))
        assertNull(rowForAnswer(rows, null))
    }

    @Test
    fun `同年片的年份区间就是那片自己的覆盖范围`() {
        // 同一年只覆盖一年时（1643 → 1643），文案不能写成「1643—1643」
        val one = EraOwnership(year = 1643, eraZh = "", polityZh = "大顺", regionZh = null, toYear = 1643)
        assertEquals("1643", app.yuji.atlas.ui.yearSpanShort(one.year, one.toYear))
    }

    // ---------- 批次 H4：长按卡展开段接同年片 ----------

    private fun slice(from: Int, to: Int, era: String, polity: String?, name: String) =
        EraOwnership(year = from, eraZh = era, polityZh = polity, regionZh = null, toYear = to, sliceName = name)

    @Test
    fun `同年片正好在清单里时只描边不重复列`() {
        val rows = listOf(
            slice(679, 685, "唐", "唐", "s_tang_a"),
            slice(1038, 1048, "北宋", "宋", "s_beisong_b"),
        )
        // 683 年落在唐 679—685 里：清单里已经有这一片，再插一枚就是同一期出现两次
        val chips = eraChips(rows, slice(679, 685, "", "唐", "s_tang_a"))
        assertEquals(2, chips.size)
        assertTrue(chips[0].current)
        assertFalse(chips[0].jumps)
        assertFalse(chips[1].current)
        assertTrue(chips[1].jumps)
    }

    @Test
    fun `同年片不在清单里时插到该在的年份位置`() {
        val rows = listOf(
            slice(679, 685, "唐", "唐", "s_tang_a"),
            slice(951, 959, "五代", "后周", "s_wudai_e"),
            slice(1038, 1048, "北宋", "宋", "s_beisong_b"),
        )
        // 950 年的同年片是 947—951 的后汉：锚片里代表五代的是 951 的后周，两者对不上，
        // 所以既不能拿后周顶替，也不能放到最前（那样「当前」会排在 679 之前 = 时间倒流）。
        val chips = eraChips(rows, slice(947, 951, "", "后汉", "s_wudai_c"))
        assertEquals(4, chips.size)
        assertEquals(
            listOf("唐", "后汉", "后周", "宋"),
            chips.map { it.row.polityZh },
        )
        assertTrue(chips[1].current)
        assertFalse(chips[1].jumps)
        assertEquals(1, chips.indexOfFirst { it.current })
    }

    @Test
    fun `比清单最后一片还晚时兜在末尾`() {
        val rows = listOf(
            slice(679, 685, "唐", "唐", "s_tang_a"),
            slice(1407, 1424, "明", "明", "s_ming_a"),
        )
        // 1643 的同年片答「大顺」：十五片代表疆域里没有它，但它是这一年唯一的真话
        val chips = eraChips(rows, slice(1643, 1643, "", "大顺（李自成）", "s_qing_f"))
        assertEquals(3, chips.size)
        assertEquals("大顺（李自成）", chips.last().row.polityZh)
        assertTrue(chips.last().current)
        assertEquals(2, chips.indexOfFirst { it.current })
    }

    @Test
    fun `没有同年片时原样返回且一枚都不标当前`() {
        val rows = listOf(slice(679, 685, "唐", "唐", "s_tang_a"), slice(1038, 1048, "北宋", "宋", "s_beisong_b"))
        // 数据边界外 / 读片失败：宁可一枚都不标，也不能把相邻的锚片当成「当前」
        val chips = eraChips(rows, null)
        assertEquals(rows.size, chips.size)
        assertTrue(chips.none { it.current })
        assertTrue(chips.all { it.jumps })
    }

    @Test
    fun `同年片无载也照样插进清单`() {
        val rows = listOf(slice(679, 685, "唐", "唐", "s_tang_a"))
        val chips = eraChips(rows, slice(1120, 1126, "", null, "s_beisong_e"))
        assertEquals(2, chips.size)
        assertNull(chips.last().row.polityZh)
        assertTrue(chips.last().current)
    }

    @Test
    fun `空清单接同年片就是那一枚`() {
        // 折叠后没有换手行时卡片不画 chip 行，但函数本身不该把它吞掉
        val chips = eraChips(emptyList(), slice(1643, 1643, "", "大顺", "s_qing_f"))
        assertEquals(1, chips.size)
        assertTrue(chips.single().current)
    }
}
