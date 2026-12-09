package app.yuji.atlas.map

import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoProperties

/**
 * 批次3：地图分层开关。默认晕渲/疆域/残影/水系/廊道/地标/地名全开。
 * 图层开关状态由 AppState 持有，切页签不丢失。
 */
data class MapLayers(
    val relief: Boolean = true,
    val territory: Boolean = true,
    val ghost: Boolean = true,
    val hydro: Boolean = true,
    val corridors: Boolean = true,
    val markers: Boolean = true,
    val labels: Boolean = true,
    /** 批次 H17：州道政区界线（郡/州/道/路/府）。默认开——它是「这一年怎么划分」的那一层。 */
    val regions: Boolean = true,
)

/**
 * 批次3：动态图层按年可见性判定（对齐上游 app.js:3524-3535 的过滤语义）。
 * - appear/vanish：半开区间 [appear, vanish)——vanish 当年不再显示。
 * - from/to：闭区间 [from, to]——to 当年仍显示（上游 from/to 是含端点的朝代跨度）。
 * - 缺省 null = 永存，禁止 coerce 成 0（coerceInputValues 只作用于非 null 类型）。
 * 注意：关隘沿用 MapMarkers.kt:35 现有闭区间判定，不走这里，避免行为回归。
 */
fun visibleInYear(f: GeoFeature, year: Int): Boolean {
    val p: GeoProperties = f.properties
    val appear = p.appear
    val vanish = p.vanish
    val fromYear = p.fromYear
    val toYear = p.toYear
    return (appear == null || year >= appear) &&
        (vanish == null || year < vanish) &&
        (fromYear == null || year >= fromYear) &&
        (toYear == null || year <= toYear)
}
