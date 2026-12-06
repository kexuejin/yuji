package app.yuji.atlas.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.StoryCamp
import app.yuji.atlas.model.StoryStop

/**
 * 事件行迹（点事溯局）：把一条故事按站点逐步推进，输出当前站与阵营。
 *
 * 与人物行迹的区别不是"多几个字段"，而是**每一站自带上一段行军几何**：
 * `fromCoord` + `via` 是这一站真正的来路，不能把同阵营的站点按时间连成一条折线
 * （唐军今天在潼关、明天在成都，中间并没有一条直线）。地图层按站点逐段画，
 * 播放器只负责当前站与年份同步。
 */
class EventJourneyPlayer(private val repo: AtlasRepository) {
    private var story: PersonProfile? by mutableStateOf(null)
    private var index by mutableStateOf(0)

    var isPlaying: Boolean by mutableStateOf(false)
        private set

    fun togglePlaying() { isPlaying = !isPlaying }
    fun stopPlaying() { isPlaying = false }
    fun clear() {
        story = null
        index = 0
        isPlaying = false
    }

    fun load(key: String): Boolean {
        val s = repo.story(key) ?: return false
        story = s
        index = 0
        isPlaying = false
        return true
    }

    fun story(): PersonProfile? = story
    fun stops(): List<StoryStop> = story?.stops ?: emptyList()
    fun camps(): List<StoryCamp> = story?.camps ?: emptyList()
    fun camp(key: String): StoryCamp? = camps().firstOrNull { it.key == key }

    fun currentStop(): StoryStop? = stops().getOrNull(index)
    fun index(): Int = index
    fun size(): Int = stops().size
    fun hasNext(): Boolean = index < size() - 1
    fun hasPrev(): Boolean = index > 0

    fun next(): StoryStop? {
        isPlaying = false
        if (!hasNext()) return null
        index++
        return currentStop()
    }

    fun prev(): StoryStop? {
        isPlaying = false
        if (!hasPrev()) return null
        index--
        return currentStop()
    }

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

    /** 整条故事（含支路）的经纬包围盒，供地图进场取景。 */
    fun bbox(): List<Double> {
        val pts = buildList {
            stops().forEach { s ->
                if (s.coord.size >= 2) add(s.coord[0] to s.coord[1])
                if (s.fromCoord.size >= 2) add(s.fromCoord[0] to s.fromCoord[1])
                s.prongs.forEach { p -> if (p.fromCoord.size >= 2) add(p.fromCoord[0] to p.fromCoord[1]) }
            }
        }
        if (pts.isEmpty()) return emptyList()
        return listOf(
            pts.minOf { it.first }, pts.minOf { it.second },
            pts.maxOf { it.first }, pts.maxOf { it.second },
        )
    }
}
