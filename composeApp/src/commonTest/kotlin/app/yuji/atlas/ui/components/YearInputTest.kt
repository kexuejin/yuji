package app.yuji.atlas.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「跳到某一年」的解析口径。这里钉的不是实现，是**用户会怎么写年份**：
 * 有人写 755，有人写「前 755」，有人从别处粘贴「公元前 755 年」，有人手机输入法给全角数字。
 */
class YearInputTest {

    @Test
    fun `公元后直接用数字`() {
        assertEquals(755, YearInput.parse("755"))
        assertEquals(1948, YearInput.parse("1948"))
        assertEquals(755, YearInput.parse("755年"))
        assertEquals(755, YearInput.parse(" 755 "))
    }

    @Test
    fun `公元前三种写法都认`() {
        assertEquals(-755, YearInput.parse("前755"))
        assertEquals(-755, YearInput.parse("-755"))
        assertEquals(-755, YearInput.parse("－755"))
        assertEquals(-755, YearInput.parse("公元前755"))
        assertEquals(-755, YearInput.parse("公元前 755 年"))
        assertEquals(-403, YearInput.parse("公元前403年"))
    }

    @Test
    fun `公元后带前缀也认`() {
        assertEquals(755, YearInput.parse("公元755年"))
        assertEquals(1948, YearInput.parse("公元 1948 年"))
    }

    @Test
    fun `全角数字要认`() {
        assertEquals(755, YearInput.parse("７５５"))
        assertEquals(-225, YearInput.parse("前２２５"))
    }

    @Test
    fun `认不出就返回null，不猜`() {
        assertNull(YearInput.parse(""))
        assertNull(YearInput.parse("   "))
        assertNull(YearInput.parse("安史之乱"))
        assertNull(YearInput.parse("唐"))
        assertNull(YearInput.parse("前"))
        assertNull(YearInput.parse("公元前"))
    }

    @Test
    fun `挡掉不存在的年份`() {
        val range = -403..1948
        assertFalse(YearInput.isValid(0, range), "公元 0 年不存在：前 1 年之后直接是公元 1 年")
        assertFalse(YearInput.isValid(-404, range))
        assertFalse(YearInput.isValid(1949, range))
        assertTrue(YearInput.isValid(-403, range))
        assertTrue(YearInput.isValid(1948, range))
        assertTrue(YearInput.isValid(755, range))
        assertTrue(YearInput.isValid(-225, range))
    }
}
