package app.yuji.atlas.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.EraInfo
import app.yuji.atlas.model.Snapshot

/**
 * 时间轴状态机：管理当前年份、所在朝代、在位帝王年号。
 * 纯逻辑，无 UI 依赖，可单测。
 */
class TimelineEngine(private val repo: AtlasRepository) {
    // 用 Compose 可观察状态：seek 后 UI 自动重组；逻辑仍纯（单测直接调 seek/year 即可）
    private var currentYear by mutableStateOf(0)
    private val snapshots: List<Snapshot> get() = repo.snapshots()

    init {
        val range = repo.yearRange()
        currentYear = range.first
    }

    fun year(): Int = currentYear

    /** 跳转到具体年份（钳制到数据范围）。 */
    fun seek(year: Int) {
        val r = repo.yearRange()
        currentYear = year.coerceIn(r.first, r.last)
    }

    /** 按快照在列表中的序号跳转（时间轴上的「 stations 」）。 */
    fun seekSnapshot(index: Int) {
        val s = snapshots.getOrNull(index.coerceIn(0, snapshots.lastIndex)) ?: return
        currentYear = s.fromYear ?: currentYear
    }

    fun currentSnapshot(): Snapshot? = repo.snapshotForYear(currentYear)

    fun currentEra(): EraInfo? = repo.eraForYear(currentYear)

    /** 时间轴上的快照站点（去重后的 from 年份列表，供抽屉 chips 用）。 */
    fun stations(): List<Int> = snapshots.mapNotNull { it.fromYear }.distinct().sorted()

    /** 当前处于第几个站点（用于抽屉定位）。 */
    fun stationIndex(): Int {
        val st = stations()
        var best = 0
        for (i in st.indices) if (st[i] <= currentYear) best = i
        return best
    }
}
