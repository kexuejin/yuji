package app.yuji.atlas.engine

/**
 * 并看折带：把一条长路线折成 N 条「折带」（像折起来的地图册）。
 *
 * 为什么需要折：图版按路线自身宽高比开窗后不再露纸底，但代价是「放大 2 倍就得占 4 倍面积」——
 * 一条 44°×13° 的路线铺满 393dp 宽只有 118dp 高、8.9dp/°，站点挤成一根线。拆成两折后
 * 每折只覆盖一半经度，同一份宽度下 scale 翻倍，才有可读的地形与站距。
 *
 * 为什么不能「等宽对折」：真实数据不是均匀长条。李白/杜甫/高适 22 站里 21 站挤在 104°–119.4°E
 * 的 15.4° 见方框内，碎叶城 75.3°E 是唯一的极西点。按 2×22° 等分，西折只剩碎叶一城、绵州还被
 * 切到东折——几何规整但语义切错。所以要按**经度空档**切：只有两站之间真的没有站点时，
 * 那道缝才是折痕，否则等于把同一片聚落劈成两半。
 *
 * 收益护栏：折带不是免费的（总高 = 两折自然高之和）。若总高超过屏高 60%，或平均只放大 1.6 倍
 * 以下，就不折——例如苏轼+王阳明，儋州 19.5°N 把纬度撑到 20°，两折高达 1545dp，拆了反而更糟。
 */
data class FoldPanel(
    val index: Int,
    /** 含下界。 */
    val lonLo: Double,
    /** 上界（不含）；末折用 [Double.MAX_VALUE] 兜住右端，左端仍由 [lonLo] 卡住。 */
    val lonHi: Double,
    /** 带内站点的经纬包围盒 [minLon, minLat, maxLon, maxLat]。 */
    val bbox: List<Double>,
    val stopCount: Int,
) {
    /**
     * 站点是否属于这一折。**下界必须判**——只判 `lon < lonHi` 会让末折（上界 MAX_VALUE）
     * 把前一折的站点也算进来，表现是折带站数总和大于原站数、每一步在两折同时高亮。
     */
    fun holds(lon: Double): Boolean = lon >= lonLo && lon < lonHi

    private val spanLon: Double get() = (bbox.getOrElse(2) { lonHi } - bbox.getOrElse(0) { lonLo }).coerceAtLeast(2.0)
    private val spanLat: Double get() = (bbox.getOrElse(3) { 0.0 } - bbox.getOrElse(1) { 0.0 }).coerceAtLeast(2.0)

    /** 以 [widthDp] 满宽铺开时的自然高（dp）——即等比取景后这条带子应该占多高。 */
    fun naturalHeight(widthDp: Float): Float = widthDp * (spanLat / spanLon).toFloat()

    /** 满宽下的比例尺（dp/°），用来和单带基准比放大倍数。 */
    fun scale(widthDp: Float): Float = widthDp / spanLon.toFloat()
}

object MultiJourneyFolds {
    /**
     * 折痕必须落在至少这么宽的无站点空档里，否则算「劈开聚落」。
     * 定 1°：小于 1° 的缝通常是同一片地方的相邻站（成都—绵州 0.71°、长安三站 0.01°），
     * 切在那里等于把一片聚落劈成两半，读者会以为那是两个不同的地方。
     */
    const val MIN_GAP_DEG = 1.0

    /** 每折至少 3 站，且不少于总站数的 15%（防止折出一条只有一两点的空带）。 */
    const val MIN_STOPS = 3
    const val MIN_STOP_RATIO = 0.15

    /**
     * 折带总高不得超过可用高度的这个比例，否则回退单带。
     * 定 0.68：李白三人两折合计 483dp，真机（411×873、抽屉可用 750dp）占 66%，
     * 读数区还剩 255dp 可滚。压到 58% 会把 495dp 的带子裁掉一条半——真机上表现为
     * 站点圆点被齐刷刷切在边界上，看着像渲染 bug。
     */
    const val MAX_HEIGHT_RATIO = 0.68f

    /** 两折平均放大倍数下限；低于此值说明拆了也看不出差别。 */
    const val MIN_ZOOM_GAIN = 1.6f

    /**
     * 规划折带。返回 1 条 = 不折（调用方按单带渲染）。
     *
     * [points] 是全部站点 (lon, lat)；[widthDp] 是带子的满宽；[viewportHeightDp] 是可用总高
     * （手机竖屏抽屉整屏 ≈ 852dp、平板右栏更高）。纯函数，无 IO，便于单测。
     */
    fun plan(
        points: List<Pair<Double, Double>>,
        widthDp: Float,
        viewportHeightDp: Float,
        maxPanels: Int = 2,
    ): List<FoldPanel> {
        val valid = points.filter { it.first.isFinite() && it.second.isFinite() }
        if (valid.size < MIN_STOPS * 2 || maxPanels < 2) return listOf(single(valid))

        val base = single(valid)
        val baseScale = base.scale(widthDp)
        val need = maxOf(MIN_STOPS, kotlin.math.ceil(valid.size * MIN_STOP_RATIO).toInt())

        val lons = valid.map { it.first }.distinct().sorted()
        var best: Pair<Float, List<FoldPanel>>? = null
        for (i in 1 until lons.size) {
            val gap = lons[i] - lons[i - 1]
            if (gap < MIN_GAP_DEG) continue
            val cut = (lons[i - 1] + lons[i]) / 2.0
            val west = valid.filter { it.first < cut }
            val east = valid.filter { it.first >= cut }
            if (west.size < need || east.size < need) continue

            val w = panelOf(0, 0.0, cut, west)
            val e = panelOf(1, cut, Double.MAX_VALUE, east)
            val total = w.naturalHeight(widthDp) + e.naturalHeight(widthDp)
            if (total > viewportHeightDp * MAX_HEIGHT_RATIO) continue
            // 放大倍数取两折的几何均值：偏科的折（一折 1.1×、一折 8×）不算好方案
            val gain = kotlin.math.sqrt(w.scale(widthDp) * e.scale(widthDp)) / baseScale
            if (gain < MIN_ZOOM_GAIN) continue
            val currentBest = best
            if (currentBest == null || total < currentBest.first) best = total to listOf(w, e)
        }
        return best?.second ?: listOf(base)
    }

    private fun single(points: List<Pair<Double, Double>>): FoldPanel =
        panelOf(0, 0.0, Double.MAX_VALUE, points)

    private fun panelOf(index: Int, lo: Double, hi: Double, pts: List<Pair<Double, Double>>): FoldPanel {
        val bbox = if (pts.isEmpty()) listOf(75.0, 20.0, 120.0, 42.0) else listOf(
            pts.minOf { it.first }, pts.minOf { it.second },
            pts.maxOf { it.first }, pts.maxOf { it.second },
        )
        return FoldPanel(index, lo, hi, bbox, pts.size)
    }
}
