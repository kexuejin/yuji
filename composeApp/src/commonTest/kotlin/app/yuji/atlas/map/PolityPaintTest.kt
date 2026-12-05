package app.yuji.atlas.map

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * PolityPaint 反向钉：颜色解析与分级都有唯一正确答案，靠截图判定会假绿
 * （整图换色但断言只比平均色差也能过）。每条钉都对准一个具体失败模式。
 */
class PolityPaintTest {

    @Test
    fun `parse six digit tint with and without hash`() {
        val a = parseTint("#7a4988")
        val b = parseTint("7a4988")
        assertEquals(a, b, "带不带 # 必须等价")
        // 不能比 Color.value：它按 ColorSpace 打包，与 0xFFRRGGBB 字面量不等价（假绿/假红陷阱）
        assertEquals(0x7A / 255f, a!!.red, 1e-4f)
        assertEquals(0x49 / 255f, a.green, 1e-4f)
        assertEquals(0x88 / 255f, a.blue, 1e-4f)
        assertEquals(1f, a.alpha, 1e-4f, "6 位必须补满 alpha=FF")
    }

    @Test
    fun `parse eight digit tint keeps alpha`() {
        val c = parseTint("#807a4988")!!
        assertEquals(0x80 / 255f, c.alpha, 1e-4f, "8 位必须原样保留 alpha，不能被 FF 覆盖")
        assertEquals(0x7A / 255f, c.red, 1e-4f)
        assertEquals(0x88 / 255f, c.blue, 1e-4f)
    }

    @Test
    fun `illegal tint returns null so caller falls back`() {
        // 回退语义必须靠 null 表达：返回黑色会成为「看得见的错误色」，比不解析更糟
        assertNull(parseTint(null))
        assertNull(parseTint(""))
        assertNull(parseTint("  "))
        assertNull(parseTint("#12345"))      // 位数不对
        assertNull(parseTint("#GGGGGG"))     // 非十六进制
        assertNull(parseTint("#7a49889"))    // 7 位
    }

    @Test
    fun `territory fill is lighter than raw tint and main is heavier than rival`() {
        val tint = Color(0xFF7A4988)
        val paper = Color(0xFFEDE3CF)
        val main = territoryFill(tint, paper, isMain = true)
        val rival = territoryFill(tint, paper, isMain = false)
        // 与纸色混合后必须比原 tint 更接近纸（明度抬升），否则叠在晕渲上就是脏灰
        assertTrue(luminance(main) > luminance(tint), "主角填充必须比原 tint 亮")
        assertTrue(luminance(rival) > luminance(main), "配角混合比例更高，应更淡")
        assertTrue(territoryFillAlpha("main") > territoryFillAlpha(null))
        assertTrue(territoryFillAlpha("rival") < territoryFillAlpha("main"))
        assertEquals(0.82f, territoryFillAlpha("rival"))
        assertEquals(0.82f, territoryFillAlpha(null), "未标 role 与 rival 同档")
    }

    @Test
    fun `river width is graded by rank and defaults to tributary`() {
        assertEquals(1.9f, riverWidth(5))
        assertEquals(1.9f, riverWidth(4))
        assertEquals(1.35f, riverWidth(3))
        assertEquals(0.95f, riverWidth(2))
        assertEquals(0.95f, riverWidth(1))
        assertEquals(0.95f, riverWidth(null), "缺 rank 不能变粗主干")
        // 单调性：主干必须严格粗于次干、次干严格粗于支流（否则分级等于没做）
        assertTrue(riverWidth(4) > riverWidth(3))
        assertTrue(riverWidth(3) > riverWidth(2))
    }

    @Test
    fun `lake alpha only deepens for big lakes`() {
        assertEquals(0.26f, lakeFillAlpha(3))
        assertEquals(0.26f, lakeFillAlpha(5))
        assertEquals(0.18f, lakeFillAlpha(2))
        assertEquals(0.18f, lakeFillAlpha(null))
    }

    private fun luminance(c: Color): Float = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
}
