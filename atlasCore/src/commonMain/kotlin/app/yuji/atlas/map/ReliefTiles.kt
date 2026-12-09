package app.yuji.atlas.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 上游地形晕渲瓦片（Web 墨卡托 XYZ，512px webp）的纯规划逻辑。
 *
 * 背景：底图 [app.yuji.atlas.generated.resources.relief_warped] 只有 1410×900（15 px/度），
 * 放大到 2× 以上就开始糊。上游 2026-11 起提供 assets/terrain/{z}/{x}/{y}.webp
 * （z=5/6/7，512px，仅陆地切片，index.json 列全集），本类负责：
 *  1. 按当前「屏幕像素/度」挑层级（底图没被放大就别铺瓦片，省解码）；
 *  2. 枚举视口（外扩缓存边距）覆盖到的瓦片；
 *  3. 细层级缺片时回退到粗层级（上游只掉了陆地片，海上就该露出底图）。
 *
 * 投影口径：瓦片是墨卡托，App 是等比经纬。像上游那样把每片按四角经纬度铺成矩形
 * （片内不做逐像素反算）——片内墨卡托畸变在 2.8° 一片的尺度下小于 3%，肉眼不可见，
 * 而逐帧反算会毁掉性能。上游 index.html 的 <image preserveAspectRatio="none"> 同款做法。
 */
class ReliefTiles(
    val tileSize: Int,
    levels: Map<Int, Set<String>>,
    /** 底图分辨率（像素/度）：relief_warped.webp = 1410×900 覆盖 94°×60°。 */
    private val basePixelsPerDegree: Double = BASE_PX_PER_DEGREE,
) {
    private val levels: Map<Int, Set<String>> = levels.filterValues { it.isNotEmpty() }
    val availableLevels: List<Int> = this.levels.keys.sorted()

    /** 迟滞记忆（只在自己的线程里读写，刻意不做 Compose state，免得组合期写状态）。 */
    private var lastLevel: Int? = null

    companion object {
        const val BASE_PX_PER_DEGREE = 15.0

        /** 底图被放大不到 1.2× 时没必要上瓦片：两者分辨率差得不够，多一层解码而已。 */
        const val MIN_UPSCALE = 1.2

        /** 单屏瓦片上限。超了就往粗层级退一档——宁可糊一点，也不要在低端机上解码几十张。 */
        const val MAX_TILES = 96

        /** 墨卡托投影的纬度极限（±85.05112878°）：再往上 tan 发散。 */
        const val MERCATOR_MAX_LAT = 85.05112878

        /** 片间留 1px 重叠，遮住整数取整造成的细缝（上游同样给 0.02 单位重叠）。 */
        const val SEAM_OVERLAP_PX = 1

        private val json = Json { ignoreUnknownKeys = true }

        /** 解析 bundle 里的 terrain/index.json：{"tileSize":512,"levels":{"5":["22_10",...]}}。 */
        fun parse(text: String): ReliefTiles {
            val root = json.parseToJsonElement(text).jsonObject
            val size = root["tileSize"]?.jsonPrimitive?.int ?: 512
            val levels = buildMap {
                root["levels"]?.jsonObject?.forEach { (zKey, list) ->
                    val z = zKey.toIntOrNull() ?: return@forEach
                    val keys = list.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
                    if (keys.isNotEmpty()) put(z, keys)
                }
            }
            return ReliefTiles(size, levels)
        }

        /** 经度 → 瓦片列（小数，floor 后是列号）。 */
        fun tileX(lon: Double, z: Int): Double = (lon + 180.0) / 360.0 * (1 shl z)

        /** 纬度 → 瓦片行（小数，floor 后是行号）。墨卡托：y 从北往南，行 0 在 85.05°N。 */
        fun tileY(lat: Double, z: Int): Double {
            val clamped = lat.coerceIn(-MERCATOR_MAX_LAT, MERCATOR_MAX_LAT)
            val r = clamped * PI / 180.0
            return (1.0 - ln(tan(PI / 4 + r / 2)) / PI) / 2.0 * (1 shl z)
        }

        /** 瓦片列左边界经度。 */
        fun lonOfTile(x: Double, z: Int): Double = x / (1 shl z) * 360.0 - 180.0

        /** 瓦片行上边界纬度（墨卡托逆映射）。 */
        fun latOfTile(y: Double, z: Int): Double =
            atan(sinh(PI * (1.0 - 2.0 * y / (1 shl z)))) * 180.0 / PI
    }

    fun contains(z: Int, x: Int, y: Int): Boolean = levels[z]?.contains("${x}_$y") == true

    /** 某一层级在屏幕上的分辨率（像素/度，按经度算——瓦片是等经度宽）。 */
    fun pixelsPerDegreeAt(z: Int): Double = tileSize * 2.0.pow(z) / 360.0

    /**
     * 挑层级：返回 null = 继续用底图（底图没被明显放大）。
     *
     * [current] 是上一次渲染用的层级，用来做迟滞——缩放手势里分辨率来回摆一格时，
     * 不换层级就不会每次都重取一屏瓦片（上游 _terrainTileLevel 的 0.65×/2.4× 同款）。
     */
    fun levelFor(pixelsPerDegree: Float, current: Int? = lastLevel): Int? {
        if (levels.isEmpty()) return null
        if (pixelsPerDegree <= basePixelsPerDegree * MIN_UPSCALE) return null
        val keep = current?.takeIf { it in levels }
        if (keep != null) {
            val ppd = pixelsPerDegreeAt(keep)
            if (ppd >= pixelsPerDegree * 0.65 && ppd <= pixelsPerDegree * 2.4) return keep
        }
        // 宁可略微放大也不要明显缩小：取第一个分辨率不低于所需的 90% 的层级。
        return availableLevels.firstOrNull { pixelsPerDegreeAt(it) >= pixelsPerDegree * 0.9 }
            ?: availableLevels.last()
    }

    /**
     * 视口（外扩 [marginPx] 缓存边距）覆盖到的瓦片，按到视口中心的距离排序（近的先加载）。
     * 返回 null = 这一帧不铺瓦片。
     */
    fun plan(viewport: Viewport, marginPx: Float): ReliefPlan? {
        var level = levelFor(viewport.pixelsPerDegree) ?: run {
            lastLevel = null
            return null
        }
        var tiles = enumerate(level, viewport, marginPx)
        // 单屏太多就往粗层级退：宁可糊，也不要一次解码几十张。
        while (tiles.size > MAX_TILES && level > availableLevels.first()) {
            level = availableLevels.last { it < level }
            tiles = enumerate(level, viewport, marginPx)
        }
        if (tiles.isEmpty()) return null
        lastLevel = level
        return ReliefPlan(level, tiles)
    }

    private fun enumerate(level: Int, viewport: Viewport, marginPx: Float): List<ReliefTile> {
        val (west, north) = viewport.fromScreen(-marginPx, -marginPx)
        val (east, south) = viewport.fromScreen(
            viewport.width + marginPx,
            viewport.height + marginPx,
        )
        val n = 1 shl level
        val x0 = floor(tileX(min(west, east), level)).toInt().coerceIn(0, n - 1)
        val x1 = floor(tileX(max(west, east), level)).toInt().coerceIn(0, n - 1)
        val y0 = floor(tileY(max(north, south), level)).toInt().coerceIn(0, n - 1)
        val y1 = floor(tileY(min(north, south), level)).toInt().coerceIn(0, n - 1)
        val (centerLon, centerLat) = viewport.fromScreen(viewport.width / 2f, viewport.height / 2f)
        val fx = tileX(centerLon, level)
        val fy = tileY(centerLat, level)

        val out = LinkedHashMap<String, ReliefTile>()
        for (x in x0..x1) {
            for (y in y0..y1) {
                // 细层级缺片（海上/边缘）就逐级往上找，找到哪级用哪级。
                var fallback = level
                while (fallback >= availableLevels.first()) {
                    val d = level - fallback
                    val tx = x shr d
                    val ty = y shr d
                    if (contains(fallback, tx, ty)) {
                        val key = "$fallback/$tx/$ty"
                        if (key !in out) {
                            out[key] = ReliefTile(
                                z = fallback,
                                x = tx,
                                y = ty,
                                topLevel = fallback == level,
                                lonWest = lonOfTile(tx.toDouble(), fallback),
                                lonEast = lonOfTile(tx + 1.0, fallback),
                                latNorth = latOfTile(ty.toDouble(), fallback),
                                latSouth = latOfTile(ty + 1.0, fallback),
                            )
                        }
                        break
                    }
                    fallback -= 1
                }
            }
        }
        // 距离排序：视口中心的片先解码，用户先看到清晰的那块。
        return out.values.sortedBy { t ->
            val d = level - t.z
            val cx = (t.x shl d) + 0.5 * (1 shl d)
            val cy = (t.y shl d) + 0.5 * (1 shl d)
            val dx = cx - fx
            val dy = cy - fy
            dx * dx + dy * dy
        }
    }
}

/** 一次渲染要铺的瓦片集合；[key] 是稳定标识，用作静态底图缓存的键。 */
data class ReliefPlan(val level: Int, val tiles: List<ReliefTile>) {
    val key: String = "$level:" + tiles.joinToString(",") { it.key }
}

/** 一片可绘制的晕渲瓦片：四角经纬度已在规划时算好，绘制只需 toScreen 两次。 */
data class ReliefTile(
    val z: Int,
    val x: Int,
    val y: Int,
    /** true = 就是规划层级本身；false = 细层级缺片时退回的粗层级。 */
    val topLevel: Boolean,
    val lonWest: Double,
    val lonEast: Double,
    val latNorth: Double,
    val latSouth: Double,
) {
    val key: String get() = "$z/$x/$y"

    /** bundle 内路径（composeResources/files/ 之下，[app.yuji.atlas.core.AssetSource] 同口径）。 */
    val assetPath: String get() = "files/atlas/terrain/$z/$x/$y.webp"
}
