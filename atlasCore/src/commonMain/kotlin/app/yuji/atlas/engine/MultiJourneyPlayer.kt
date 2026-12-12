package app.yuji.atlas.engine
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.JourneyStop

/**
 * 多人并看：N 条人物行迹轨道按年份合并成一条播放序列（不设固定两人上限）。
 *
 * 与单人 [JourneyPlayer] 并存，不改动既有播放器的任何字面量（门禁按字面 grep）。
 * 多数人物没有正式 Journey（144 人只有 6 条），轨道回退到
 * PLACE_LANDMARK_EVENTS 的 persons 标签合成站点——数据现成，零新增 IO。
 */

/** 一条人物轨道：slot 决定颜色槽（UI 从主题 token 取色，不在引擎里硬编码）。 */
data class JourneyTrack(
    val personKey: String,
    val nameZh: String,
    val stops: List<JourneyStop>,
    val slot: Int,
    val fromEvents: Boolean,
)

/** 合并后的一个播放步；meeting 是"在此站相遇的其他人物 key"。 */
data class JourneyStep(
    val track: Int,
    val stop: JourneyStop,
    val meeting: List<String> = emptyList(),
) {
    val shared: Boolean get() = meeting.isNotEmpty()
    /** 站点身份：同年同地不同 id 的事件（744 洛阳/睢阳）必须算两个点。 */
    val key: String get() = "$track:${stop.year}:${stop.ancientZh}:${stop.coord.joinToString(",")}"
    val year: Int get() = stop.year
}

class MultiJourneyPlayer(private val repo: AtlasRepository) {
    private var tracks by EngineState.state(emptyList<JourneyTrack>())
    private var steps by EngineState.state(emptyList<JourneyStep>())
    private var index by EngineState.state(0)

    var isPlaying: Boolean by EngineState.state(false)
        private set
    /** 只看交汇：过滤掉没有第二人到此的站点。 */
    var sharedOnly: Boolean by EngineState.state(false)
        private set

    fun toggleSharedOnly() {
        sharedOnly = !sharedOnly
        val n = visibleSteps().size
        index = if (n == 0) 0 else index.coerceIn(0, n - 1)
    }

    /** 载入任意人数（0/1 人视为无可并看内容，返回 false）。 */
    fun load(keys: List<String>): Boolean {
        val distinct = keys.mapNotNull { repo.findPerson(it)?.key }.distinct()
        if (distinct.size < 2) return false
        val built = distinct.mapIndexed { slot, key ->
            buildTrack(key, repo.findPerson(key)?.zh ?: key, slot)
        }
        if (built.count { it.stops.isNotEmpty() } < 2) return false

        tracks = built
        steps = merge(built)
        index = 0
        isPlaying = false
        sharedOnly = false
        return true
    }

    private fun buildTrack(key: String, name: String, slot: Int): JourneyTrack {
        val journey = repo.journeyForPerson(key)
        if (journey != null && journey.stops.isNotEmpty()) {
            return JourneyTrack(key, name, journey.stops, slot, false)
        }
        // 无正式行迹：按 persons 标签把事件变成同构站点，按年份排序。
        val stops = repo.eventsForPerson(key).sortedBy { it.year }.map { e ->
            JourneyStop(
                year = e.year,
                coord = e.coord,
                ancientZh = e.site,
                titleZh = e.zh,
                descZh = e.zh,
                persons = e.persons,
            )
        }
        return JourneyTrack(key, name, stops, slot, true)
    }

    /** 多人按年份升序交错；同地判定用 (year, coord, site)，同年两地不误合并。 */
    private fun merge(all: List<JourneyTrack>): List<JourneyStep> {
        val merged = buildList {
            all.forEachIndexed { ti, track ->
                track.stops.forEach { add(JourneyStep(ti, it)) }
            }
        }.sortedWith(compareBy<JourneyStep> { it.year }.thenBy { it.track })

        fun landingKey(s: JourneyStop): String =
            // 不用 String.format：它是 JVM 扩展，Kotlin/Native 编译不过（Android 全绿会掩盖）
            "${s.year}:" +
                (s.coord.getOrNull(0)?.toString() ?: "") + ":" +
                (s.coord.getOrNull(1)?.toString() ?: "") + ":" + s.ancientZh

        // 同一落点来自哪些轨道（同一轨道自身同年多事件不算相遇）。
        val byLanding = merged.groupBy { landingKey(it.stop) }
            .mapValues { (_, list) -> list.map { it.track }.distinct() }

        val keys = all.map { it.personKey }
        return merged.map { step ->
            val tagged = keys.filter { it != all[step.track].personKey && it in step.stop.persons }
            val atLanding = (byLanding[landingKey(step.stop)] ?: emptyList())
                .filter { it != step.track }
                .map { all[it].personKey }
            step.copy(meeting = (tagged + atLanding).distinct())
        }
    }

    /** 全部选中人物的生卒交集；任一人无数据或不相交则 null。 */
    fun sharedEpoch(): IntRange? {
        val spans = tracks.map { repo.findPerson(it.personKey)?.span?.takeIf { s -> s.size >= 2 } }
        if (spans.size < 2 || spans.any { it == null }) return null
        val valid = spans.filterNotNull()
        val from = valid.maxOf { it[0] }
        val to = valid.minOf { it[1] }
        return if (from <= to) from..to else null
    }

    fun tracks(): List<JourneyTrack> = tracks
    fun steps(): List<JourneyStep> = steps

    /**
     * 全部轨道的经纬包围盒 [minLon, minLat, maxLon, maxLat]，空轨道返回空列表。
     *
     * 供并看图版按路线自身宽高比开窗：竖屏整屏视口是 0.45:1，而「碎叶城→苏州」是 3.75:1，
     * 单一等比缩放下「看全路线」与「底图铺满」互斥（要全览就得把 scale 压到铺不满视口）。
     * 视口比例一旦接近路线比例（>=1:1），同一份取景既能全览、底图也天然盖满，不再露纸底。
     */
    fun bbox(): List<Double> {
        val pts = tracks.flatMap { t -> t.stops }.mapNotNull { s ->
            if (s.coord.size >= 2) s.coord[0] to s.coord[1] else null
        }
        if (pts.isEmpty()) return emptyList()
        return listOf(
            pts.minOf { it.first }, pts.minOf { it.second },
            pts.maxOf { it.first }, pts.maxOf { it.second },
        )
    }
    /**
     * 折带规划：1 条 = 不折（单带），2 条 = 折一次。
     *
     * 与 [bbox] 的区别：[bbox] 给的是「整条路线一个盒」，折带给的是「每折一个盒」。
     * 一条 44°×13° 的路线铺满 393dp 只有 118dp 高、8.9dp/°，站点糊成一根线；
     * 折成两折后每折只覆盖一半经度，同样的宽度下比例尺翻倍，地形与站距才看得出来。
     * 切分口径与护栏见 [MultiJourneyFolds]——不是等宽对折，而是按「无站点的经度空档」切。
     */
    fun folds(widthDp: Float, viewportHeightDp: Float): List<FoldPanel> {
        val pts = tracks.flatMap { t -> t.stops }.mapNotNull { s ->
            if (s.coord.size >= 2) s.coord[0] to s.coord[1] else null
        }
        return MultiJourneyFolds.plan(pts, widthDp, viewportHeightDp)
    }

    /**
     * 落在 [panel] 里的轨道副本：只保留该折范围内的站点。
     *
     * 故意不补「延伸到折边」的伪站——路线在折痕处要断开，由 UI 画「续 →」标记衔接，
     * 补点会让两折的边缘看起来像真的通到了纸边。
     */
    fun tracksIn(panel: FoldPanel): List<JourneyTrack> = tracks.mapNotNull { t ->
        val seg = t.stops.filter { s -> s.coord.size >= 2 && panel.holds(s.coord[0]) }
        if (seg.isEmpty()) null else t.copy(stops = seg)
    }

    /** 落在 [panel] 里的播放步（保持原顺序，序号在 UI 层按全局序号显示，不各自从 1 起）。 */
    fun stepsIn(panel: FoldPanel): List<JourneyStep> =
        steps.filter { s -> s.stop.coord.size >= 2 && panel.holds(s.stop.coord[0]) }

    /** 当前步在 [panel] 内的下标；不在这一折返回 -1（该折不高亮）。 */
    fun activeIndexIn(panel: FoldPanel): Int {
        val cur = current() ?: return -1
        if (cur.stop.coord.size < 2 || !panel.holds(cur.stop.coord[0])) return -1
        return stepsIn(panel).indexOfFirst { it.key == cur.key }
    }

    /** 当前可见步序（sharedOnly 打开时序号按过滤后的列表算）。 */
    fun visibleSteps(): List<JourneyStep> = if (sharedOnly) steps.filter { it.shared } else steps
    fun sharedCount(): Int = steps.count { it.shared }

    fun index(): Int = index
    fun size(): Int = visibleSteps().size
    fun current(): JourneyStep? = visibleSteps().getOrNull(index)
    fun hasNext(): Boolean = index < size() - 1
    fun hasPrev(): Boolean = index > 0

    fun togglePlaying() {
        if (!isPlaying && !hasNext() && size() > 0) seek(0)
        isPlaying = !isPlaying
    }
    fun stopPlaying() { isPlaying = false }

    fun next(): JourneyStep? {
        isPlaying = false
        if (!hasNext()) return null
        index++
        return current()
    }

    fun prev(): JourneyStep? {
        isPlaying = false
        if (!hasPrev()) return null
        index--
        return current()
    }

    /** 索引是"可见列表"下标；过滤切换后越界时收敛到末项。 */
    fun seek(i: Int) {
        if (size() == 0) return
        index = i.coerceIn(0, size() - 1)
    }

    /** 自动播放推进一步；到末尾自动停止。 */
    fun autoAdvance(): Boolean {
        if (!hasNext()) { isPlaying = false; return false }
        index++
        if (!hasNext()) isPlaying = false
        return true
    }
}
