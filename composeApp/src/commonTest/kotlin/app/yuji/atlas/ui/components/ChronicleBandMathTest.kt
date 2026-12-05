package app.yuji.atlas.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 编年带的坐标算术（批次H11）。
 *
 * 批次H15 真机判定后，书脊不再随窗口拉伸（用户：「缩了之后难看/没用」），
 * 于是这里的 stretch 用例随实现一起删掉；留下的三条是书脊自己的几何：
 * 全域取年与旧口径逐位相等、yOf 与 spineYearAt 互逆、行高按在位年数排布。
 */
class ChronicleBandMathTest {

    private val global = -403..1948
    private val h = 1800f

    @Test
    fun `全域下取年与旧的线性插值一致()`() {
        // 旧 yearAt(frac) = 段内线性插值再 clamp；全域时新实现必须逐位相等
        for (step in 0..100) {
            val f = step / 100f
            val viaNew = ChronicleBandMath.bandYearAt(f, global, global, h)
            val viaOld = ChronicleBandMath.spineYearAt(f, global)
            assertEquals(viaOld, viaNew, "f=$f 处新旧取年不一致")
        }
    }

    @Test
    fun `yOf 与 spineYearAt 互为反函数()`() {
        for (year in listOf(-403, -225, -111, 238, 589, 955, 975, 1279, 1644, 1912, 1948)) {
            val y = ChronicleBandMath.yOf(year, global, h)
            val back = ChronicleBandMath.spineYearAt((y / h).coerceIn(0f, 1f), global)
            assertTrue(kotlin.math.abs(back - year) <= 2, "$year 往返成了 $back")
        }
    }

    @Test
    fun `缩到最窄朝代后手指位置仍落在视窗内()`() {
        val fiver = ChronicleData.dynasties.indexOfFirst { it.name == "五代" }
        val slot = TimelineWindow.slotOf(fiver, global)
        for (step in 0..10) {
            val y = ChronicleBandMath.bandYearAt(step / 10f, slot, global, h)
            assertTrue(y in slot, "五代视窗里点第 $step 格取到 $y，跑到窗外了")
        }
    }

    @Test
    fun `行高按在位年数排布`() {
        val total = ChronicleBandMath.rowTop(ChronicleData.dynasties.size, h)
        assertEquals(h, total, 1f)
        // 秦 15 年 vs 汉 422 年，比例约 1:28
        val qinH = ChronicleBandMath.rowHeight(ChronicleData.dynasties.indexOfFirst { it.name == "秦" }, h)
        val hanH = ChronicleBandMath.rowHeight(ChronicleData.dynasties.indexOfFirst { it.name == "汉" }, h)
        assertEquals(422f / 15f, hanH / qinH, 0.5f)
    }

    @Test
    fun `点击命中用包含关系，窄行不抢邻行的点击`() {
        val qin = ChronicleData.dynasties.indexOfFirst { it.name == "秦" }
        val han = ChronicleData.dynasties.indexOfFirst { it.name == "汉" }
        val qinTop = ChronicleBandMath.rowTop(qin, h)
        val qinH = ChronicleBandMath.rowHeight(qin, h)
        val hanTop = ChronicleBandMath.rowTop(han, h)
        // 落在秦自己那 11px 里就是秦
        assertEquals(qin, ChronicleBandMath.rowAt(qinTop + 1f, h))
        assertEquals(qin, ChronicleBandMath.rowAt(qinTop + qinH / 2f, h))
        assertEquals(qin, ChronicleBandMath.rowAt(hanTop - 1f, h))
        // 汉的最上沿必须是汉：曾经给秦加 ±12px 命中带，这里会错答秦（用户：「我点的是汉」）
        assertEquals(han, ChronicleBandMath.rowAt(hanTop + 1f, h))
        for (dy in listOf(2f, 20f, 60f, ChronicleBandMath.rowHeight(han, h) - 2f)) {
            assertEquals(han, ChronicleBandMath.rowAt(hanTop + dy, h), "汉行 +$dy 处判错")
        }
        // 上下越界钳到首尾
        assertEquals(0, ChronicleBandMath.rowAt(-40f, h))
        assertEquals(ChronicleData.dynasties.lastIndex, ChronicleBandMath.rowAt(h + 40f, h))
    }

}
