package app.yuji.atlas.data

/** 一条城池命中。[viaZh] 是「（今 X）」那半句的原料，自己就是城时为 null。 */
data class CityHit(val modern: String, val viaZh: String? = null)

/**
 * 一次搜索的全部结果（批次 H12）。
 *
 * 手机与平板共用这一个结构、只换渲染：平板右栏只认 `Selection`，
 * 列表类 Sheet 在平板上没有位子，所以搜索必须是「数据同一份、容器各一套」。
 */
data class SearchResults(
    val query: String,
    val cities: List<CityHit> = emptyList(),
    val places: List<app.yuji.atlas.model.PlaceGazetteer> = emptyList(),
    val persons: List<app.yuji.atlas.model.PersonProfile> = emptyList(),
    val events: List<app.yuji.atlas.model.LandmarkEvent> = emptyList(),
    /** 成语/典故：IDIOMS 维度来自扩展包，base 没有，所以列表可能长期为空。 */
    val idioms: List<app.yuji.atlas.model.IdiomProfile> = emptyList(),
) {
    val total: Int get() = cities.size + places.size + persons.size + events.size + idioms.size
    val isEmpty: Boolean get() = total == 0
    val hasCity: Boolean get() = cities.isNotEmpty()
}
