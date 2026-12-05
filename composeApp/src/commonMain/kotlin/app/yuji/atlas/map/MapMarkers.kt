package app.yuji.atlas.map

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.LandmarkEvent
import kotlin.math.abs

/** 地图上一个可点击的地标。 */
data class MapMarker(
    val id: String,
    val label: String,
    val lon: Double,
    val lat: Double,
    val kind: Kind,
    val detail: String = "",
    val year: Int? = null,
) {
    enum class Kind { CITY, PASS, EVENT }
}

/**
 * 构建当前年份地图上应显示的地标：
 * - 城市：常驻（有 coord 的城市沿革）
 * - 关隘：出现在 [appear, vanish] 区间
 * - 事件：仅当前年份（避免 755 个一次性铺满）
 */
fun buildMarkers(repo: AtlasRepository, year: Int): List<MapMarker> {
    val b = repo.bundleForMeta()
    val out = mutableListOf<MapMarker>()

    b.lore.cities.filter { it.coord.size >= 2 }.forEach { c ->
        out.add(MapMarker("city:${c.modern}", c.modern, c.coord[0], c.coord[1], MapMarker.Kind.CITY, c.tagZh))
    }
    // review P1-1：vanish 为 null 表示延续至今/无明确终点，用 Int.MAX_VALUE 而非被 coerce 成的 0
    b.lore.passes.filter { p ->
        p.coord.size >= 2 && year >= (p.appear ?: Int.MIN_VALUE) && year <= (p.vanish ?: Int.MAX_VALUE)
    }.forEach { p ->
        out.add(MapMarker("pass:${p.key}", p.ancientZh, p.coord[0], p.coord[1], MapMarker.Kind.PASS, p.modernZh))
    }
    b.lore.events.filter { it.year == year && it.coord.size >= 2 }.forEach { e ->
        out.add(MapMarker("event:${e.id}", e.site, e.coord[0], e.coord[1], MapMarker.Kind.EVENT, e.zh, e.year))
    }
    return out
}

/** 命中测试：返回离点击点最近、且落在半径内的地标。纯逻辑可单测。 */
fun hitTestMarker(
    markers: List<MapMarker>,
    vp: Viewport,
    tapX: Float,
    tapY: Float,
    radiusPx: Float = 56f,
): MapMarker? {
    var best: MapMarker? = null
    var bestD = radiusPx * radiusPx
    for (m in markers) {
        val (x, y) = vp.toScreen(m.lon, m.lat)
        val d = (x - tapX) * (x - tapX) + (y - tapY) * (y - tapY)
        if (d <= bestD) {
            bestD = d
            best = m
        }
    }
    return best
}

/** 依地标类型映射到要打开的抽屉 —— 供 UI 层调用，保持路由单一。 */
fun MapMarker.toSheet(): app.yuji.atlas.ui.Sheet = when (kind) {
    MapMarker.Kind.CITY -> app.yuji.atlas.ui.Sheet.City(label)
    MapMarker.Kind.PASS -> app.yuji.atlas.ui.Sheet.PassDetail(id.removePrefix("pass:"))
    MapMarker.Kind.EVENT -> app.yuji.atlas.ui.Sheet.Event(id.removePrefix("event:"))
}
