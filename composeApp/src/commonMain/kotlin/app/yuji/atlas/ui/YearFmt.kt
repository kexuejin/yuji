package app.yuji.atlas.ui

/**
 * 年份文案的唯一口径。此前「公元前 N 年」在 MapScrubber / Sheets / MapScreen / ExpandedPanes
 * 各写了一遍（四处 if (year < 0)），改文案要改四处、还容易出现「前 403 年」和「公元前 403 年」
 * 两种写法并排出现。新代码一律走这里，旧调用点按需替换。
 */
fun yearLabel(year: Int): String = if (year < 0) "公元前 ${-year} 年" else "公元 $year 年"

/**
 * 区间/视窗的紧凑写法。同为公元前时纪元只写一次：
 * 「公元前 403 – 370 年」而不是「公元前 403 年 – 公元前 370 年」；
 * 跨纪元的才写全（「公元前 2 年 – 公元 5 年」），否则读者会以为两头同一纪元。
 */
fun yearSpanLabel(start: Int, end: Int): String = when {
    start < 0 && end < 0 -> "公元前 ${-start} – ${-end} 年"
    start < 0 -> "公元前 ${-start} 年 – 公元 $end 年"
    else -> "$start – $end 年"
}

/** 卡片 chip / 轴刻度用的短写法：省掉「公元前」「年」，一格里放得下「战国 · 前 403」。 */
fun yearShortLabel(year: Int): String = if (year < 0) "前 ${-year}" else "$year"

/**
 * 行内区间的短写法（批次 G）：同为公元前时纪元只写一次，且省略第二位前缀。
 * 「前 403—331」而不是「前 403—前 331」——城市沿革一行里要塞下「政权 + 区间 + 看版图」，
 * 用 [yearSpanLabel] 的完整写法会把政权名挤成换行。
 */
fun yearSpanShort(start: Int, end: Int): String = when {
    start == end -> yearShortLabel(start)
    start < 0 && end < 0 -> "前 ${-start}—${-end}"
    start < 0 -> "前 ${-start}—$end"
    else -> "$start—$end"
}
