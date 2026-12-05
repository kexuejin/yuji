package app.yuji.atlas.ui.components

import app.yuji.atlas.model.DynastyBriefInfo

/**
 * 批次 H19：把「这一朝是谁、都哪儿、大势如何」放回主屏。
 *
 * 网页版在时间轴上方常驻一行 `都城：长安。盛唐设安西都护府…`；移动端此前只有
 * 年份卡上的「西汉武帝 · 西汉元鼎」——知道是哪一年，不知道这一朝在干什么。
 *
 * 数据不是新编的：来自上游 `js/map_data.js` 的 `window.DYNASTY_DATA`，
 * 由 `tools/build-data/build_dynasty_briefs.py` 抽成 `dynasty_briefs.json`。
 */
object DynastyBrief {

    /** 时间窗正好等于某朝的槽位时返回该朝下标，否则 null。 */
    fun slotOfWindow(view: IntRange, global: IntRange): Int? =
        ChronicleData.dynasties.indices.firstOrNull { TimelineWindow.slotOf(it, global) == view }

    /**
     * 当年属于哪一条简介。
     *
     * 上游按「西汉 / 东汉」「北宋 / 南宋」分条（18 条），书脊只有 14 档，
     * 所以按年份区间对齐而不是按名字——这也让 111 年的汉朝说西汉、150 年说东汉。
     * 多条都包含时取最窄的一条（分段越细越贴合当下）。
     */
    fun briefAt(briefs: Collection<DynastyBriefInfo>, year: Int): DynastyBriefInfo? =
        briefs.filter { year in it.fromYear..it.toYear }
            .minByOrNull { it.toYear - it.fromYear }

    /** `都城 长安` —— 上游 seat 常写成「长安 → 洛阳」的迁都链，原样保留。 */
    fun seatLine(brief: DynastyBriefInfo): String? =
        brief.seat.trim().takeIf { it.isNotEmpty() }?.let { "都城 $it" }

    /** 摘要取前两句，够说清这一朝在干什么而不把主屏占满。 */
    fun summary(brief: DynastyBriefInfo, sentences: Int = 2): String {
        val text = brief.summary.trim()
        if (text.isEmpty()) return ""
        val parts = text.split('。').filter { it.isNotBlank() }
        return parts.take(sentences).joinToString("。") { it.trim() } + "。"
    }
}
