package app.yuji.atlas.engine
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop

/**
 * 人物行迹播放器：按站点逐步推进，输出当前站、序号、是否到头。
 * 供 UI 的「上一站/当前站/下一站」控制条驱动；年份由外部同步给时间轴。
 */
class JourneyPlayer(private val repo: AtlasRepository) {
    private var journey: Journey? by EngineState.state(null)
    private var index: Int by EngineState.state(0)
    // UX H3：自动播放状态（定时推进由 UI 层 LaunchedEffect 驱动）
    var isPlaying: Boolean by EngineState.state(false)
        private set

    fun togglePlaying() {
        if (!isPlaying && !hasNext() && size() > 0) seek(0)
        isPlaying = !isPlaying
    }
    fun stopPlaying() { isPlaying = false }
    fun clear() {
        journey = null
        index = 0
        isPlaying = false
    }

    fun load(key: String): Boolean {
        val j = repo.journeyForPerson(key) ?: return false
        journey = j
        index = 0
        isPlaying = false
        return true
    }

    fun load(journey: Journey) {
        this.journey = journey
        index = 0
        isPlaying = false
    }

    fun current(): Journey? = journey
    fun currentStop(): JourneyStop? = journey?.stops?.getOrNull(index)
    fun index(): Int = index
    fun size(): Int = journey?.stops?.size ?: 0
    fun hasNext(): Boolean = index < size() - 1
    fun hasPrev(): Boolean = index > 0

    fun next(): JourneyStop? {
        isPlaying = false  // 手动操作停止自动播放
        if (!hasNext()) return null
        return journey?.stops?.getOrNull(++index)
    }
    fun prev(): JourneyStop? {
        isPlaying = false
        if (!hasPrev()) return null
        return journey?.stops?.getOrNull(--index)
    }
    fun seek(i: Int) {
        // review P2：空行程 size()==0 时 coerceIn(0,-1) 会抛异常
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

    /** 全部站点（供地图上编号图钉一次性绘制）。 */
    fun allStops(): List<JourneyStop> = journey?.stops ?: emptyList()
}
