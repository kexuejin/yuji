package app.yuji.atlas.ui.components

/**
 * 书衣年谱 · 编年带权威数据（14 朝）。
 *
 * 来源：design-demos/dir-5.html 的 DYN 常量（用户已确认的定稿方向）。
 * 字段语义：
 * - [fromYear] **真实起始年**：当前年归属哪一朝、脊槽边界、插值起点都用它。
 *   取值与 `snapshots/index.json.gz` 里该朝第一张快照的 `from` 对齐（战国 前403、
 *   秦 前221、汉 前202、三国 220、晋 280、南北朝 420、隋 581、唐 618、五代 907、
 *   宋 960、元 1279、明 1368、清 1644、民国 1912），否则会出现「跳到 1368 年
 *   （太祖建明）却标成元」这类错位——2026-12-09 真机实测到的 bug。
 * - [span] 朝代实际区间文本（仅展示，不参与计算）；
 * - [years] 段高权重 = 该朝在位年数（秦 15 年细如线，唐/宋/明/清占大块，比例约 1:19）。
 *
 * 注意 [years] 与 `相邻 fromYear 之差` 不必相等（如晋的权重 155 覆盖 265—420，
 * 而快照把 280 年才划进晋）：权重只负责书脊上的视觉高度，归属一律看 [fromYear]。
 *
 * 这些数据与仓库层 repo.eraSpans（帝王年号）不冲突：后者是"某年在位者"，
 * 本表是"时间之书"的页边索引。UI 只读这里的常量，不在组件里硬编码。
 */
data class DynastySpan(
    val fromYear: Int,
    val name: String,
    val span: String,
    val years: Int,
)

object ChronicleData {
    val dynasties: List<DynastySpan> = listOf(
        DynastySpan(-403, "战国", "前403—前221", 182),
        DynastySpan(-221, "秦", "前221—前207", 15),
        DynastySpan(-202, "汉", "前202—220", 422),
        DynastySpan(220, "三国", "220—280", 60),
        DynastySpan(280, "晋", "265—420", 155),
        DynastySpan(420, "南北朝", "420—589", 169),
        DynastySpan(581, "隋", "581—618", 37),
        DynastySpan(618, "唐", "618—907", 289),
        DynastySpan(907, "五代", "907—960", 53),
        DynastySpan(960, "宋", "960—1279", 319),
        DynastySpan(1279, "元", "1271—1368", 97),
        DynastySpan(1368, "明", "1368—1644", 276),
        DynastySpan(1644, "清", "1636—1912", 268),
        DynastySpan(1912, "民国", "1912—1949", 37),
    )

    /** 第 [index] 朝的真实结束年（下一起始年；最后一朝到全域末）。 */
    fun endOf(index: Int, global: IntRange = -403..1948): Int {
        if (index !in dynasties.indices) return global.last
        return dynasties.getOrNull(index + 1)?.fromYear ?: global.last
    }

    /** 第 [index] 朝的真实区间（闭区间；最后一朝收到全域末，其余收到下一朝起始年的前一年）。 */
    fun realRangeOf(index: Int, global: IntRange = -403..1948): IntRange {
        if (index !in dynasties.indices) return global
        val lo = dynasties[index].fromYear
        val isLast = index == dynasties.lastIndex
        return if (isLast) lo..global.last else lo..(endOf(index, global) - 1)
    }

    /** 当前年份落在哪个朝代段（取最后一个起始年 <= year 的段）。 */
    fun dynastyForYear(year: Int): DynastySpan =
        dynasties.lastOrNull { it.fromYear <= year } ?: dynasties.first()
}
