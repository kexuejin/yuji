package app.yuji.atlas.ui.components

import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.MilestoneSource
import app.yuji.atlas.ui.yearShortLabel

/**
 * 大事的「何时」与「据何」两行小字（批次 H18）。
 *
 * 网页版在每条大事下面写「据《资治通鉴》卷217」，并把月份写进标题
 * （「天宝十四载（755）十一月」）。移动端此前只有年份：`month` 早在 lore 里，
 * 是模型没接所以被 `ignoreUnknownKeys` 丢掉；出处索引则整个没进包。
 *
 * 这里只做格式化，不做 IO——数据由 [app.yuji.atlas.data.AtlasRepository.sourcesFor] 给。
 */
object EventWhen {

    /** 农历月名。1 月称「正月」，闰月上游没给，不臆造。 */
    private val MONTHS = listOf(
        "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "十一月", "十二月",
    )

    /**
     * 农历月名。1 月称「正月」，闰月上游没给，不臆造。
     *
     * 上游有 3 条带小数（8.5 / 1.5 / 6.5），表示「该月中段」——`八月中` 比
     * 四舍五入成「八月」或「九月」都更接近原意，也不假装自己能精确到日。
     */
    fun monthZh(month: Float?): String? {
        val m = month ?: return null
        val base = kotlin.math.floor(m).toInt()
        if (base !in 1..12) return null
        val name = MONTHS[base - 1]
        return if (m - base >= 0.25f) name + "中" else name
    }

    /**
     * 事件行里的日期：`755 年十一月` / `前 206 年` / `755 年`。
     *
     * 不写成「公元 755 年十一月」——事件行里后面紧跟地点与正文，
     * 六个字的纪元前缀会把地点挤到第二行（真机上量过：一行只放得下 34 个汉字）。
     */
    fun short(event: LandmarkEvent): String {
        val y = yearShortLabel(event.year)
        val m = monthZh(event.month) ?: return y
        return "$y 年$m"
    }

    /** 出处一行：`据《资治通鉴》卷217`；多条用「、」并列；没有出处返回 null。 */
    fun sourcesLine(sources: List<MilestoneSource>, english: Boolean = false): String? {
        if (sources.isEmpty()) return null
        if (english) {
            // 英文里《》会被读成「左书名号」，用引号；「等 N 种」写成 and N more。
            val parts = sources.take(2).map { s ->
                if (s.loc.isBlank()) "\"${s.book}\"" else "\"${s.book}\" ${s.loc}"
            }
            val more = if (sources.size > 2) " and ${sources.size - 2} more" else ""
            val head = if (sources.size > 2) "Sources: " else "Source: "
            return head + parts.joinToString("; ") + more
        }
        val parts = sources.take(2).map { s ->
            if (s.loc.isBlank()) "《${s.book}》" else "《${s.book}》${s.loc}"
        }
        val more = if (sources.size > 2) " 等 ${sources.size} 种" else ""
        return "据" + parts.joinToString("、") + more
    }
}
