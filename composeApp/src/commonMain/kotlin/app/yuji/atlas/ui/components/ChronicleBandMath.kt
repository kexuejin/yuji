package app.yuji.atlas.ui.components

/**
 * 编年带的坐标算术（批次 H11）。
 *
 * 两套坐标：
 * - **脊坐标**（spine）：段高 = 在位年数比例，今天的行为，全域时必须逐像素不变；
 * - **拉伸坐标**（band）：窗口内的仿射拉伸 `top = (y - yLo) * k`，k=1 时退化为脊坐标。
 *
 * 绘制和手势必须共用这一份实现，否则「画在哪」和「点到哪」会各算各的
 * ——这正是缩放最容易出的一类 bug（拖到某年落点偏两三格）。
 */
object ChronicleBandMath {

    private val d get() = ChronicleData.dynasties

    /** 第 [index] 行的脊顶边，等价于旧绘制循环里的 `y += segH`。 */
    fun rowTop(index: Int, h: Float): Float {
        val total = TimelineWindow.totalYears()
        var y = 0f
        for (i in 0 until index.coerceIn(0, d.size)) y += (d[i].years / total) * h
        return y
    }

    /** 第 [index] 行的脊高度。 */
    fun rowHeight(index: Int, h: Float): Float {
        if (index !in d.indices) return 0f
        return (d[index].years / TimelineWindow.totalYears()) * h
    }

    /** 年份 → 脊像素（旧 `yearAt` 的反函数）。 */
    fun yOf(year: Int, yearRange: IntRange, h: Float): Float {
        val total = TimelineWindow.totalYears()
        var y = 0f
        for ((i, dd) in d.withIndex()) {
            val from = dd.fromYear
            val to = d.getOrNull(i + 1)?.fromYear ?: yearRange.last
            val segH = (dd.years / total) * h
            if (year < to || i == d.lastIndex) {
                val inSeg = if (to == from) 1f
                else ((year - from).toFloat() / (to - from)).coerceIn(0f, 1f)
                return y + inSeg * segH
            }
            y += segH
        }
        return h
    }

    /** 脊像素比例 → 年份（今天 `ChronicleBand.yearAt` 的逐字搬移，去掉视窗钳制）。 */
    fun spineYearAt(frac: Float, yearRange: IntRange): Int {
        val total = TimelineWindow.totalYears()
        var acc = 0f
        for ((i, dd) in d.withIndex()) {
            val w = dd.years / total
            if (frac <= acc + w) {
                val inSeg = ((frac - acc) / w).coerceIn(0f, 1f)
                val from = dd.fromYear
                val to = d.getOrNull(i + 1)?.fromYear ?: yearRange.last
                return (from + (to - from) * inSeg).toInt()
            }
            acc += w
        }
        return yearRange.last
    }

    /**
     * 位置 → 年份。批次H15：书脊不再随窗口拉伸，所以这里等于 spineYearAt；
     * 保留这一层是为了让点击/拖动共用同一个入口，并且把结果钳进当前窗口。
     */
    fun bandYearAt(f: Float, view: IntRange, yearRange: IntRange, h: Float): Int =
        spineYearAt(f.coerceIn(0f, 1f), yearRange).coerceIn(view.first, view.last)

    /**
     * 点击落在第几行：**包含关系**，谁在脚下就是谁（批次H16）。
     *
     * 一度试过给秦这种 9px 的窄行一条 ±12px 的最小命中带，让「指着秦点」也点得中。
     * 真机上它是错的：秦、汉共边，带子必然伸进汉里 6px，
     * 用户点在汉的最上沿却进了秦——「我明明点的是汉」比「点不中秦」更刺眼。
     * 秦、隋、民国这类窄行本来就没有字可瞄，正确的进入方式是抽屉里的「朝代视窗」
     * 和读屏的自定义操作（[ChronicleBand] 已把十四朝逐个暴露），不是在这条 26dp 的脊上赌手速。
     * 这条口径与「画不下字就不写字」是同一件事的两面：**看得见的才是能点的。**
     */
    fun rowAt(y: Float, h: Float): Int {
        if (d.isEmpty() || h <= 0f) return 0
        val yy = y.coerceIn(0f, h)
        var acc = 0f
        for (i in d.indices) {
            val segH = rowHeight(i, h)
            if (yy < acc + segH) return i
            acc += segH
        }
        return d.lastIndex
    }

}
