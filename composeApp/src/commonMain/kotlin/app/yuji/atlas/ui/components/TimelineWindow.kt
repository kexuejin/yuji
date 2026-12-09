package app.yuji.atlas.ui.components

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 时间轴缩放的唯一权威（批次 H11）。
 *
 * 为什么单独抽一个对象：缩放的算术（捏合、吸附、槽位）原本无处可放——
 * `ChronicleBand.yearAt` 是 Composable 内部的局部函数，`MapScrubber.yearAt` 是
 * private 顶层函数，两者一行都测不到。缩放一旦算错，表现是「捏合了但时间没动」
 * 或「缩到某朝却停到隔壁朝」，这类错只能靠断言抓，不能靠肉眼。
 *
 * 纯函数、无 Compose 依赖，commonTest 直接调。
 */
object TimelineWindow {
    /**
     * 最窄视窗（年）。与 [app.yuji.atlas.ui.AppState.setTimelineRange] 的钳制同值，
     * 由门禁 `zoom-keeps-min-span` 盯着两处不分叉。
     *
     * 取值 18 是被数据逼出来的：秦的窗口是前221—前203（19 个年份，按本文件的
     * 「结束年 − 起始年」度量是 18），若仍按旧的 20，`previewWindow` 会把窗口撑到
     * -221..-201，盖住汉的第一年（前202）——与 2026-12-09 的归属 bug 同源。
     */
    const val MIN_SPAN = 18

    fun totalYears(): Float = ChronicleData.dynasties.sumOf { it.years }.toFloat()

    /** 吸附点：14 个朝代锚点 + 全域两端（去重升序）。 */
    fun anchors(global: IntRange): List<Int> =
        (ChronicleData.dynasties.map { it.fromYear } + listOf(global.first, global.last))
            .distinct()
            .sorted()

    /**
     * 第 [index] 个朝代的「脊槽」：真实起始年到下一朝起始年，最后一槽到全域末。
     *
     * 槽边界与归属判定同源（都取 [DynastySpan.fromYear]），所以「点明=进 1368—1644」
     * 与「1368 年标为明」永远一致；纵轴高度仍由 [DynastySpan.years] 决定，
     * 「秦 15 年细如线」的定稿视觉不受影响。
     */
    fun slotOf(index: Int, global: IntRange): IntRange {
        val d = ChronicleData.dynasties
        if (index !in d.indices) return global
        val lo = d[index].fromYear
        val hi = (ChronicleData.realRangeOf(index, global).last)
            .coerceAtMost(global.last)
            .coerceAtLeast(lo)
        return lo..hi
    }

    /**
     * 捏合缩放：保持 [focus] 年在屏幕上的相对位置不动，窗口按 [scale] 收放。
     *
     * @param scale > 1 放大（窗口变窄），< 1 缩小（窗口变宽）。
     */
    fun zoom(lo: Int, hi: Int, focus: Int, scale: Float, global: IntRange): IntRange {
        if (!scale.isFinite() || scale <= 0f) return lo..hi
        val oldSpan = (hi - lo).coerceAtLeast(MIN_SPAN)
        val maxSpan = (global.last - global.first).coerceAtLeast(MIN_SPAN)
        val target = (oldSpan / scale).roundToInt().coerceIn(MIN_SPAN, maxSpan)
        val f = focus.coerceIn(global.first, global.last)
            .coerceIn(lo.coerceAtMost(focus), hi.coerceAtLeast(focus))
        val ratio = target.toFloat() / oldSpan
        val start = (f - (f - lo) * ratio).roundToInt()
            .coerceIn(global.first, global.last - target)
        return start..(start + target)
    }

            fun isFull(view: IntRange, global: IntRange): Boolean =
        view.first <= global.first && view.last >= global.last

    /** 「朝代」菜单的一条：名称只做标签，区间取真实脊槽（不撒谎）。 */
    data class WindowEntry(val name: String, val range: IntRange, val anchor: Int)

    /** 菜单内容：全部 + 14 朝。 */
    fun entries(global: IntRange): List<WindowEntry> =
        // name 渲染处（Sheets.kt / ExpandedPanes.kt）走会翻译的 Text，门禁按 WindowEntry 认领。
        listOf(WindowEntry(name = "全部", global, global.first)) +
            ChronicleData.dynasties.indices.map { i ->
                WindowEntry(
                    name = ChronicleData.dynasties[i].name,
                    range = slotOf(i, global),
                    anchor = ChronicleData.dynasties[i].fromYear,
                )
            }
}
