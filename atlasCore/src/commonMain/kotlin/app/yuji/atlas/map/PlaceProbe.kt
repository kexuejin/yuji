package app.yuji.atlas.map

import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoJsonDecoder
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.Snapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 点地溯源（批次 D2）：长按地图任意一点，回答「这里是什么」。
 *
 * 网页版可以点任意处看沿革；移动端此前长按只给一句经纬度——读数不是知识。
 * 这里把三件事拼在一次长按里：
 *  1. 当期归属：用**当前快照**的 polity/region 多边形做点在多边形内判定（不加载其余 213 片，
 *     那会瞬间吃掉几十 MB，见 [PlaceProbeCache] 的注释）；
 *  2. 就近城邑：haversine 找最近的一座有沿革的城；
 *  3. 此地大事：60 km 内的史料事件，按距离取前几条。
 *
 * 全部是纯函数 + 一个单条缓存，可在 jvmTest 里直接验，不靠截图判断对错。
 */

/** 一处就近城邑：现代名、标签（上游 tagZh）、直线距离。 */
data class ProbePlace(val modern: String, val tagZh: String, val km: Double)

/** 一次点地溯源的结果。字段全可空——空白处（海上、境外）必须能诚实地说「无载」。 */
data class PlaceProbe(
    val polityZh: String? = null,
    val regionZh: String? = null,
    /** 该政权在当期是否主角（role=main）：卡片用它决定要不要标「本期主角」。 */
    val polityIsMain: Boolean = false,
    val nearest: ProbePlace? = null,
    val nearbyEvents: List<LandmarkEvent> = emptyList(),
    val nearbyEventCount: Int = 0,
) {
    val isEmpty: Boolean get() = polityZh == null && regionZh == null && nearest == null && nearbyEventCount == 0
}

/**
 * 经纬度直线距离（km）。与寻址小游戏同一公式，但留在 map 包内，避免地图层反向依赖引擎层。
 * 角度转弧度走 kotlin.math 的常量——`Math.toRadians` 是 JVM API，Kotlin/Native 上不存在
 * （批次 B 的 Java 字符串格式化扩展、批次 C 的 Java 工具类是同一类坑：Android 全绿、iOS 链接才炸）。
 */
fun kmBetween(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
    val r = 6371.0
    val rad = PI / 180.0
    val dLat = (lat2 - lat1) * rad
    val dLon = (lon2 - lon1) * rad
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(lat1 * rad) * cos(lat2 * rad) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * asin(min(1.0, sqrt(a)))
}

/**
 * 点在环内（射线法）。环首尾不必闭合——上游 GeoJSON 有闭合也有不闭合的，
 * 这里按「最后一个点连回第一个点」处理，闭合与否都不影响结果。
 */
fun pointInRing(lon: Double, lat: Double, ring: List<Pair<Double, Double>>): Boolean {
    if (ring.size < 3) return false
    var inside = false
    var j = ring.lastIndex
    for (i in ring.indices) {
        val (xi, yi) = ring[i]
        val (xj, yj) = ring[j]
        val crosses = (yi > lat) != (yj > lat)
        if (crosses && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

/**
 * 当期归属的预解析结果：把 snapshot 的 JsonElement 几何一次拆成环列表。
 * 一个快照约 50 个面、两三万个点，拆一次几毫秒；每次长按都重拆才会卡。
 */
class ProbeShapes(
    /** 已按优先级排好：主角 → 都护府 → 对手 → 邻邦。命中第一个即返回。 */
    val polities: List<Triple<String, Boolean, List<List<Pair<Double, Double>>>>>,
    /** 行政区（路/州/道），政权判定落空时的第二层答案。 */
    val regions: List<Pair<String, List<List<Pair<Double, Double>>>>>,
) {
    companion object {
        fun of(features: List<GeoFeature>): ProbeShapes {
            val polityRank = { role: String? -> when (role) {
                "main" -> 0
                "protectorate" -> 1
                "rival" -> 2
                else -> 3
            } }
            val polys = features.asSequence()
                .filter { it.properties.layer == "polity" }
                .sortedBy { polityRank(it.properties.role) }
                .mapNotNull { f ->
                    val title = f.properties.title ?: return@mapNotNull null
                    val rings = f.geometry?.flatRings()?.map { flat ->
                        List(flat.size / 2) { i -> flat[i * 2] to flat[i * 2 + 1] }
                    } ?: emptyList()
                    if (rings.isEmpty()) null
                    else Triple(title, f.properties.role == "main", rings)
                }
                .toList()
            val regs = features.asSequence()
                .filter { it.properties.layer == "region" }
                .mapNotNull { f ->
                    val title = f.properties.title ?: return@mapNotNull null
                    val rings = f.geometry?.flatRings()?.map { flat ->
                        List(flat.size / 2) { i -> flat[i * 2] to flat[i * 2 + 1] }
                    } ?: emptyList()
                    if (rings.isEmpty()) null else title to rings
                }
                .toList()
            return ProbeShapes(polys, regs)
        }
    }

    private fun hit(rings: List<List<Pair<Double, Double>>>, lon: Double, lat: Double): Boolean =
        rings.any { pointInRing(lon, lat, it) }

    fun polityAt(lon: Double, lat: Double): Pair<String, Boolean>? =
        polities.firstOrNull { hit(it.third, lon, lat) }?.let { it.first to it.second }

    fun regionAt(lon: Double, lat: Double): String? =
        regions.firstOrNull { hit(it.second, lon, lat) }?.first
}

/**
 * 单条缓存：同一快照反复长按不重拆几何。
 *
 * 为什么不预取全部 214 片：未压缩共约 56 MB，为了「任意点的历年归属」把内存打满，
 * 换来的是一张小卡片——不值得（而且与 OOM 修复正面冲突）。所以只答「当期归属」，
 * 历年变化交给时间轴本身：拖年份再长按一次即可。
 */
class PlaceProbeCache {
    private var cachedSnapshot: Snapshot? = null
    private var shapes: ProbeShapes = ProbeShapes(emptyList(), emptyList())

    fun shapesFor(snapshot: Snapshot): ProbeShapes {
        // 按快照对象身份缓存：安装/卸载 GEOMETRY 扩展包会生成新 Snapshot 实例，自动失效重算。
        if (cachedSnapshot !== snapshot) {
            shapes = ProbeShapes.of(snapshot.features)
            cachedSnapshot = snapshot
        }
        return shapes
    }

    fun probe(
        snapshot: Snapshot?,
        cities: List<CityLore>,
        events: List<LandmarkEvent>,
        lon: Double,
        lat: Double,
        cityRadiusKm: Double = 120.0,
        eventRadiusKm: Double = 60.0,
        eventLimit: Int = 3,
    ): PlaceProbe {
        val s = snapshot?.let { shapesFor(it) }
        val polity = s?.polityAt(lon, lat)
        // 行政区与政权是两层答案（「北宋 · 京畿路」），能同时给就同时给；
        // 只有政权落空（海上/羁縻）时，行政区才是唯一可说的那一句。
        val region = s?.regionAt(lon, lat)

        var nearest: ProbePlace? = null
        var best = Double.MAX_VALUE
        for (c in cities) {
            if (c.coord.size < 2) continue
            val d = kmBetween(lon, lat, c.coord[0], c.coord[1])
            if (d < best) { best = d; nearest = ProbePlace(c.modern, c.tagZh, d) }
        }
        val nearestPlace = nearest?.takeIf { it.km <= cityRadiusKm }?.let {
            it.copy(km = (it.km * 10).roundToLong() / 10.0)
        }

        val near = events.mapNotNull { e ->
            if (e.coord.size < 2) return@mapNotNull null
            val d = kmBetween(lon, lat, e.coord[0], e.coord[1])
            if (d <= eventRadiusKm) d to e else null
        }.sortedBy { it.first }
        val picked = near.take(eventLimit).map { it.second }.sortedBy { it.year }

        return PlaceProbe(
            polityZh = polity?.first,
            regionZh = region,
            polityIsMain = polity?.second == true,
            nearest = nearestPlace,
            nearbyEvents = picked,
            nearbyEventCount = near.size,
        )
    }
}

/** 一位小数（km 读数）——不用 Java 的格式化扩展，Kotlin/Native 上不存在。 */
fun fmtKm(km: Double): String {
    val tenths = (km * 10).roundToLong()
    val whole = tenths / 10
    val frac = abs(tenths % 10)
    return "$whole.$frac"
}
