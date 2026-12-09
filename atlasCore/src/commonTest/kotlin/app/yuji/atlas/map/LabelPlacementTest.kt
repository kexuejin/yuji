package app.yuji.atlas.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * review-map P2 地名避让反向钉。每条都验证一个「量具可能假绿」的具体失败模式，
 * 不是只测 happy path——改成禁用避让（直接全返回一个位置）必然有钉变红。
 *
 * 2026-12-01 补钉：盒高曾硬编码 19px（11.sp 中文在 420dpi 实测约 40px），
 * 文字被裁成横条、地名读不出来，而 golden 只比像素把裁字冻结成基准。
 * 现在盒高必须跟随 [LabelAnchor.textHeight]，`label height follows measured text` 专门钉这条。
 */
class LabelPlacementTest {

    /** 11.sp 中文在 420dpi 的实测盒：宽 90、高 40（真机 textMeasurer 出来的量级）。 */
    private fun anchor(x: Float, y: Float, prio: Int = 1, w: Float = 90f, h: Float = 40f) =
        LabelAnchor(x, y, 7f, prio, w, h)

    @Test
    fun `overlapping labels relocate instead of stacking`() {
        // 两个锚点几乎同位置：4 候选位机制应让第二个换边（都保留），而不是叠字
        val anchors = listOf(anchor(100f, 100f), anchor(104f, 101f))
        val result = resolveLabelBoxes(anchors, 1000f, 800f)
        val boxes = result.filterNotNull()
        assertEquals(2, boxes.size, "两个重叠锚点应各自换位、都保留，实际=${boxes.size}")
        assertTrue(!boxes[0].intersects(boxes[1]), "换位后两盒不得重叠：${boxes[0]} / ${boxes[1]}")
    }

    @Test
    fun `label height follows measured text not a hardcoded constant`() {
        // 反向钉：盒高必须 = 实测文字高 + 上下 padding；写死 19f 会让这条翻红
        val tall = resolveLabelBoxes(listOf(anchor(300f, 300f, h = 40f)), 1000f, 800f)[0]
        val short = resolveLabelBoxes(listOf(anchor(300f, 300f, h = 20f)), 1000f, 800f)[0]
        assertNotNull(tall); assertNotNull(short)
        assertEquals(40f + LABEL_PAD_Y * 2, tall.h, "盒高应等于实测文字高 + padding")
        assertTrue(tall.h > short.h, "文字更高的标签必须得到更高的盒（常量会两者相等）")
    }

    @Test
    fun `long polity name is not clipped by the safety cap`() {
        // 反向钉：政权名 6-8 字（如「大越（安南）」）在 density=3 下宽约 260-330px。
        // 旧护栏 200f 会把盒宽切到 200，绘制处再减 padding → 真机读成「大越（安」。
        val w = 300f
        val box = resolveLabelBoxes(listOf(anchor(400f, 400f, prio = -1, w = w)), 1200f, 900f)[0]
        assertNotNull(box)
        assertEquals(w, box.w, "盒宽必须原样保留实测文字宽（旧 200f 护栏会在这里翻红）")
        assertTrue(box.w > 200f, "护栏不得低于常见政权名宽度")
    }

    @Test
    fun `runaway text width still guarded`() {
        // 护栏本身不能拆掉：脏数据里出现超长标题时必须有上界，否则一次 drawText 吃掉整个画布
        val box = resolveLabelBoxes(listOf(anchor(400f, 400f, prio = 0, w = 9999f)), 2000f, 900f)[0]
        assertNotNull(box)
        assertEquals(LABEL_MAX_TEXT_WIDTH, box.w)
    }

    @Test
    fun `out of canvas anchor is dropped`() {
        // 窄画布 + 宽标签：右/左/下/上 4 候选位全部越界，必须放弃而不是画出非法 Constraints
        val anchors = listOf(anchor(100f, 10f, prio = 0, w = 120f))
        val result = resolveLabelBoxes(anchors, 200f, 800f)
        assertNull(result[0], "所有候选位都越界时锚点必须返回 null 放弃")
    }

    @Test
    fun `higher priority wins the overlapping slot`() {
        // 事件（prio 0）与城池（prio 1）重叠：事件先占位，城池让位或另寻位置
        val anchors = listOf(
            anchor(300f, 300f, prio = 1),   // 城池（低优先，排后）
            anchor(304f, 302f, prio = 0),   // 事件（高优先，排前）
        )
        val result = resolveLabelBoxes(anchors, 1000f, 800f)
        assertNotNull(result[1], "高优先事件必须被放置")
        // 城池要么放弃，要么被推到不重叠的位置；无论哪种都不能与事件盒相交
        result[0]?.let { city ->
            val event = result[1]!!
            assertTrue(
                !city.intersects(event),
                "城池盒不得与事件盒相交，city=$city event=$event"
            )
        }
    }

    @Test
    fun `boxes never mutually intersect`() {
        // 一排密集城池：所有被放置的盒必须两两不相交（核心不变量）
        val anchors = (0 until 40).map { i -> anchor(200f + i * 3f, 400f + (i % 2) * 2f) }
        val result = resolveLabelBoxes(anchors, 1000f, 800f)
        val boxes = result.filterNotNull()
        for (i in boxes.indices) {
            for (j in i + 1 until boxes.size) {
                assertTrue(!boxes[i].intersects(boxes[j]), "盒 $i 与 $j 相交：${boxes[i]} / ${boxes[j]}")
            }
        }
        assertTrue(boxes.isNotEmpty(), "密集场景仍应保住至少一个标签")
    }

    @Test
    fun `labels yield to chrome obstacles`() {
        // 浮层避让：锚点在搜索框右边缘附近，右侧位置会被浮层挡住 → 必须换位或放弃，绝不压在浮层上
        val obstacle = LabelBox(0f, 0f, 300f, 300f)
        val result = resolveLabelBoxes(listOf(anchor(290f, 150f)), 1000f, 800f, listOf(obstacle))
        val box = result[0]
        if (box != null) {
            assertTrue(!box.intersects(obstacle), "标签不得压在浮层上：box=$box obstacle=$obstacle")
        }
        // 反向证明这条钉子有效：不给浮层时同一锚点会被放在右侧（与浮层相交）
        val free = resolveLabelBoxes(listOf(anchor(290f, 150f)), 1000f, 800f)[0]
        assertNotNull(free)
        assertTrue(free.intersects(obstacle), "对照组应压在浮层上，否则本测试无意义")
    }

    @Test
    fun `label box intersection is symmetric and strict`() {
        val a = LabelBox(0f, 0f, 10f, 10f)
        val b = LabelBox(9f, 9f, 10f, 10f)   // 交叠 1px
        val c = LabelBox(10f, 0f, 10f, 10f)  // 恰好贴边，不算相交
        assertTrue(a.intersects(b) && b.intersects(a), "相交必须对称")
        assertTrue(!a.intersects(c), "恰好贴边不算相交（严格不等式）")
    }
}
