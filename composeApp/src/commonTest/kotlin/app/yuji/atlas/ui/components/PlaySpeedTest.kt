package app.yuji.atlas.ui.components

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 批次 H20：播倍速的四档与时长换算。 */
class PlaySpeedTest {

    @AfterTest fun cleanup() = PlaySpeed.resetForTest()

    @Test
    fun `从原速开始，循环一圈回到原速`() {
        assertEquals("1×", PlaySpeed.label())
        PlaySpeed.cycle(); assertEquals("2×", PlaySpeed.label())
        PlaySpeed.cycle(); assertEquals("4×", PlaySpeed.label())
        PlaySpeed.cycle(); assertEquals("0.5×", PlaySpeed.label())
        PlaySpeed.cycle(); assertEquals("1×", PlaySpeed.label())
    }

    @Test
    fun `倍速越大停得越短，半速更久`() {
        assertEquals(2200L, PlaySpeed.baseDelay(2200L))
        PlaySpeed.cycle()
        assertEquals(1100L, PlaySpeed.baseDelay(2200L))
        PlaySpeed.cycle()
        assertEquals(550L, PlaySpeed.baseDelay(2200L))
        PlaySpeed.cycle()
        assertEquals(4400L, PlaySpeed.baseDelay(2200L))
    }

    @Test
    fun `再快也不给零等待`() {
        // 4× 下 100ms 的间隔算出来是 25ms，真机会变成「不给看」，钳到 60ms
        PlaySpeed.cycle(); PlaySpeed.cycle()
        assertEquals(60L, PlaySpeed.baseDelay(100L))
    }
}
