package app.yuji.atlas.voice

import app.yuji.atlas.data.EraInfo
import app.yuji.atlas.model.LandmarkEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 旁白文本的规格测试。
 *
 * 这些断言是「念出来对不对」的唯一凭据——TTS 出声在自动化里听不见，
 * 所以把「念什么」全部压到这里，平台层只剩「怎么念」。
 */
class NarrationPlanTest {

    private fun event(zh: String) = LandmarkEvent(id = "e1", year = 755, site = "范阳", zh = zh)

    @Test
    fun 年份年号大事按顺序念() {
        val segs = NarrationPlan.segments(
            year = 755,
            era = EraInfo(year = 755, era = "天宝十四载", emperorZh = "唐玄宗"),
            event = event("安禄山于范阳起兵南下"),
        )
        assertEquals(listOf("year", "era", "event"), segs.map { it.tag })
        assertEquals("公元 755 年。唐玄宗，天宝十四载。安禄山于范阳起兵南下。", NarrationPlan.line(segs))
    }

    @Test
    fun 公元前写法与年份标签一致() {
        val segs = NarrationPlan.segments(year = -206, era = null, event = null)
        assertEquals("公元前 206 年。", NarrationPlan.line(segs))
    }

    @Test
    fun 帝王与年号同值时只念一次() {
        // 早期周王没有年号，数据里 era 与 emperorZh 是同一个名字。
        val segs = NarrationPlan.segments(
            year = -403,
            era = EraInfo(year = -403, era = "周威烈王", emperorZh = "周威烈王"),
            event = null,
        )
        assertEquals(listOf("year", "era"), segs.map { it.tag })
        assertEquals("周威烈王", segs[1].text)
        assertTrue(NarrationPlan.line(segs).count { it == '周' } == 1)
    }

    @Test
    fun 没有大事就不发事件句() {
        val segs = NarrationPlan.segments(1000, EraInfo(1000, "", "宋真宗"), event = event("   "))
        assertEquals(listOf("year", "era"), segs.map { it.tag })
    }

    @Test
    fun 空片段给空串表示不出声() {
        assertEquals("", NarrationPlan.line(emptyList()))
    }

    @Test
    fun 书名号括号会被洗掉不留噪音() {
        // TTS 会把《》念成「左书名号」；（）念成「左括号」。
        assertEquals("史记、卷87 李斯列传", NarrationPlan.normalize("《史记》（卷87 李斯列传）"))
        assertEquals("甲、乙", NarrationPlan.normalize("甲「乙」"))
        assertEquals("长安 洛阳", NarrationPlan.normalize("长安\n\n  洛阳"))
    }

    @Test
    fun 长事件在句读处截断而不是拦腰切() {
        val long = "安禄山以范阳、平卢、河东三镇节度使的身份起兵，" +
            "以诛杨国忠为名，率十五万众南下，河北郡县望风而降，" +
            "旬日之间直抵黄河，天下震动，史称安史之乱，唐由盛转衰"
        val clipped = NarrationPlan.clip(long)
        assertTrue(clipped.length <= NarrationPlan.EVENT_LIMIT)
        assertTrue(long.startsWith(clipped))
        // 断点应当落在标点上，不能把「望风而降」切成「望风而」
        assertTrue(clipped.last() in "，。；、")
    }

    @Test
    fun 短事件一个字都不改() {
        assertEquals("安史之乱", NarrationPlan.clip("安史之乱"))
    }

    @Test
    fun briefOnlySaysYearAndEra_soDraggingKeepsUp() {
        val era = EraInfo(emperorZh = "汉武帝", era = "建元", year = 140)
        val ev = LandmarkEvent(id = "x", year = 140, zh = "张骞出使西域", site = "长安", dynastyKey = "xihan")
        val brief = NarrationPlan.line(NarrationPlan.segments(140, era, null))
        assertFalse("张骞出使西域" in brief, "拖动中不该念大事：$brief")
        assertTrue("140" in brief)
        val line = NarrationPlan.line(NarrationPlan.segments(140, era, ev))
        assertTrue("张骞出使西域" in line, "停稳后要单独念大事：$line")
    }

    @Test
    fun eventLineIsNullWhenNothingHappened() {
        assertNull(NarrationPlan.segments(755, null, null).firstOrNull { it.tag == "event" })
    }
}
