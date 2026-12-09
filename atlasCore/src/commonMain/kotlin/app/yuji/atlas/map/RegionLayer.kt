package app.yuji.atlas.map

import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.Snapshot

/**
 * 批次 H17：州道政区层（郡 / 州 / 道 / 路 / 府 / 布政使司）。
 *
 * 快照里的 `layer=region` 面此前既没被画出来，又被**误当成疆域**：
 * [AtlasMapView] 的疆域分组按 `properties.tint` 聚合，而政区feature 的 tint 为 null，
 * 于是落进 `parseTint(null) ?: Jade` 那一组——每张图都多出一层玉色填充；
 * 政权名标注同样遍历了全部 feature，放大到 2.4× 后会把「京畿路」当国名写在地图上。
 *
 * 这里把两类分开，并给出「什么时候值得写政区名」的判据（纯函数，可单测）。
 */
object RegionLayer {

    /** 上游图层名。写成常量，避免各处散落字符串字面量。 */
    const val LAYER = app.yuji.atlas.model.REGION_LAYER

    /**
     * 政区名要放大到这一级才写。
     * 一个快照通常有 15–21 个一级政区；首屏（zoom≈1）时它们会与 87 座城池、
     * 十余个政权名抢位，避让算法只能放弃一大半，结果两边都读不全。
     */
    const val LABEL_MIN_ZOOM = 2.2f

    /**
     * 只给一级政区写名字。州 / 郡数量最多（快照里常 8–12 个），
     * 全写出来会盖住「路」这一层的层级感——网页版也是靠字号与密度区分层级的。
     */
    private val PRIMARY_CATEGORIES = setOf(
        "路", "道", "省", "行省", "布政使司", "直隶", "刺史部",
        "宣政院", "宣政院辖地", "将军辖区", "中书省", "都司",
        "办事大臣", "驻藏大臣", "道/省", "都督区",
    )

    /** 疆域（政权）面：除政区以外的全部 feature，交给疆域层与政权名使用。 */
    fun polities(snapshot: Snapshot?): List<GeoFeature> =
        snapshot?.features?.filter { it.properties.layer != LAYER } ?: emptyList()

    /** 政区面：只用来画界线与政区名，不参与填色。 */
    fun regions(snapshot: Snapshot?): List<GeoFeature> =
        snapshot?.features?.filter { it.properties.layer == LAYER } ?: emptyList()

    /**
     * 当前快照的政区是否全部来自自绘几何包（`kind == "own"`，如唐·贞观十道与开元十五道）。
     * 这类示意政区面向主角朝代绘制，裁切蒙版应仅保留主角政权，避免越界穿入吐蕃/南诏等敌对政权。
     */
    fun usesOwnRegionGeometry(snapshot: Snapshot?): Boolean {
        val regs = regions(snapshot)
        return regs.isNotEmpty() && regs.all { it.properties.kind == "own" }
    }

    /**
     * 当前缩放值得写名字的政区。zoom 不够、没有定位锚点、没有名字、
     * 或者不是一级政区，一律不出——宁可少写，也不让地图变成一张字牌。
     */
    fun captioned(snapshot: Snapshot?, zoom: Float): List<GeoFeature> {
        if (zoom < LABEL_MIN_ZOOM) return emptyList()
        return regions(snapshot).filter { f ->
            val p = f.properties
            p.anchor?.size == 2 && !p.title.isNullOrBlank() && isPrimary(p.category)
        }
    }

    /** 一级政区判定。category 缺省（老快照没有这个字段）按非一级处理。 */
    fun isPrimary(category: String?): Boolean = category != null && category in PRIMARY_CATEGORIES

    /**
     * 找出快照中属于 [polity] 的全部政权疆域面（供地图高亮描边使用）。
     *
     * 匹配策略：优先精确命中 `polity.titles` / `zh` / `aliases`，
     * 再将要素标题去掉括号附注（如「汉（郡国并行）」→「汉」）后比对，
     * 避免子串误伤（如「西汉」不误伤「东汉」）。
     */
    fun matchingPolities(
        snapshot: Snapshot?,
        polity: app.yuji.atlas.model.PolityProfile?,
    ): List<GeoFeature> {
        if (snapshot == null || polity == null) return emptyList()
        val candidates = buildSet {
            polity.titles.forEach { it.trim().takeIf(String::isNotEmpty)?.let(::add) }
            polity.zh.trim().takeIf(String::isNotEmpty)?.let(::add)
            polity.aliases.forEach { it.trim().takeIf(String::isNotEmpty)?.let(::add) }
        }
        if (candidates.isEmpty()) return emptyList()
        val features = polities(snapshot)
        val exact = features.filter { f ->
            val t = f.properties.title?.trim()
            val n = f.properties.name?.trim()
            (t != null && t in candidates) || (n != null && n in candidates)
        }
        if (exact.isNotEmpty()) return exact
        return features.filter { f ->
            val t = f.properties.title?.substringBefore("（")?.substringBefore("(")?.trim()
            val n = f.properties.name?.substringBefore("（")?.substringBefore("(")?.trim()
            (t != null && t in candidates) || (n != null && n in candidates)
        }
    }

    /** 返回当前快照中匹配政权的第一个有效锚点 `[lon, lat]`（用于无都城坐标时的地图聚焦兜底）。 */
    fun polityAnchor(
        snapshot: Snapshot?,
        polity: app.yuji.atlas.model.PolityProfile?,
    ): List<Double>? = matchingPolities(snapshot, polity)
        .firstOrNull { (it.properties.anchor?.size ?: 0) >= 2 }
        ?.properties
        ?.anchor
}
