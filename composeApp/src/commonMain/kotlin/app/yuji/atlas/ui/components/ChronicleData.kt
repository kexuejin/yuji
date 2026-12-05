package app.yuji.atlas.ui.components

/**
 * 书衣年谱 · 编年带权威数据（14 朝）。
 *
 * 来源：design-demos/dir-5.html 的 DYN 常量（用户已确认的定稿方向）。
 * 字段语义：
 * - [year] 点段跳转的目标年 / 判断当前年归属的锚点；
 * - [span] 朝代实际区间文本（仅展示，不参与计算）；
 * - [years] 段高权重 = 该朝在位年数（秦 15 年细如线，唐/宋/明/清占大块，比例约 1:19）。
 *
 * 这些数据与仓库层 repo.eraSpans（帝王年号）不冲突：后者是"某年在位者"，
 * 本表是"时间之书"的页边索引。UI 只读这里的常量，不在组件里硬编码。
 */
data class DynastySpan(
    val year: Int,
    val name: String,
    val span: String,
    val years: Int,
)

object ChronicleData {
    val dynasties: List<DynastySpan> = listOf(
        DynastySpan(-403, "战国", "前403—前221", 182),
        DynastySpan(-225, "秦", "前221—前207", 15),
        DynastySpan(-111, "汉", "前202—220", 422),
        DynastySpan(238, "三国", "220—280", 60),
        DynastySpan(306, "晋", "265—420", 155),
        DynastySpan(553, "南北朝", "420—589", 169),
        DynastySpan(589, "隋", "581—618", 37),
        DynastySpan(692, "唐", "618—907", 289),
        DynastySpan(955, "五代", "907—960", 53),
        DynastySpan(975, "宋", "960—1279", 319),
        DynastySpan(1279, "元", "1271—1368", 97),
        DynastySpan(1407, "明", "1368—1644", 276),
        DynastySpan(1644, "清", "1636—1912", 268),
        DynastySpan(1912, "民国", "1912—1949", 37),
    )

    /** 当前年份落在哪个朝代段（与原型 dynAt 同构：取最后一个起点 <= year 的段）。 */
    fun dynastyForYear(year: Int): DynastySpan =
        dynasties.lastOrNull { it.year <= year } ?: dynasties.first()
}
