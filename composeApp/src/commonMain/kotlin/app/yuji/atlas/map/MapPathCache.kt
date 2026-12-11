package app.yuji.atlas.map

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 地图矢量路径集合：由后台线程（Dispatchers.Default）构建，供 Canvas 与离屏底图缓存共用。
 */
internal data class MapVectorGeometry(
    val territoryGroups: List<TerritoryGroup>,
    val highlightedPolityPaths: Pair<List<Path>, List<Rect>?>,
    val ghostPaths: Pair<List<Path>, List<Rect>?>,
    val lakePathsByAlpha: List<Pair<Float, Pair<List<Path>, List<Rect>?>>>,
    val riverPathsByWidth: List<Pair<Float, Pair<List<Path>, List<Rect>?>>>,
    val corridorPaths: Pair<List<Path>, List<Rect>?>,
    val regionPaths: Pair<List<Path>, List<Rect>?>,
    val polityClipPath: Path?,
)

/** 矢量路径缓存键：覆盖所有会影响屏幕投影坐标与可见要素的输入。 */
internal data class MapVectorCacheKey(
    val snapshotName: String?,
    val snapshotFeatureSig: String,
    val ghostName: String?,
    val highlightedPolityKey: String?,
    val year: Int,
    val hydroSize: Int,
    val corridorsSize: Int,
    val w: Float,
    val h: Float,
    val bbox: List<Double>,
    val zoomBucket: Float,
)

/**
 * 轻量级有界 LRU 缓存（默认保留最近 8 组视口/年份几何）：
 * 时间轴来回拖动或跨缩放档位时命中即零开销复用，避免重复在主线程建 Path。
 */
internal class MapVectorGeometryCache(private val maxEntries: Int = 8) {
    private val map = LinkedHashMap<MapVectorCacheKey, MapVectorGeometry>()

    fun get(key: MapVectorCacheKey): MapVectorGeometry? {
        val hit = map.remove(key) ?: return null
        map[key] = hit
        return hit
    }

    fun put(key: MapVectorCacheKey, value: MapVectorGeometry) {
        map.remove(key)
        map[key] = value
        while (map.size > maxEntries) {
            val eldest = map.entries.firstOrNull()?.key ?: break
            map.remove(eldest)
        }
    }
}

/** 纯计算：将当前快照、残影、水系、廊道与政区转为屏幕坐标 Path。可安全运行在 Dispatchers.Default。 */
internal fun buildMapVectorGeometry(
    snapshot: Snapshot?,
    ghost: Snapshot?,
    highlightedPolity: PolityProfile?,
    hydro: List<GeoFeature>,
    corridors: List<GeoFeature>,
    year: Int,
    w: Float,
    h: Float,
    bbox: List<Double>,
    zoomBucket: Float,
): MapVectorGeometry {
    val tol = 0.2f / zoomBucket
    val mergeForZoom = zoomBucket < 2f

    val polities = RegionLayer.polities(snapshot)
    val territoryGroups = polities
        .groupBy {
            Triple(it.properties.tint, it.properties.role == "main", it.properties.role == "neighbor")
        }
        .map { (key, fs) ->
            val paths = buildBasePaths(fs, w, h, bbox, simplifyTol = tol)
            TerritoryGroup(
                color = parseTint(key.first) ?: AtlasColors.Jade,
                isMain = key.second,
                isNeighbor = key.third,
                paths = paths,
                bounds = paths.map { it.getBounds() },
            )
        }
        .sortedWith(compareBy({ if (it.isNeighbor) 0 else 1 }, { if (it.isMain) 1 else 0 }))

    val currentSigs = polities.mapNotNull { it.geometry?.ringSignature() }.toSet()
    val highlightedPolityFeatures = RegionLayer.matchingPolities(snapshot, highlightedPolity)
    val highlightedPolityPaths = if (highlightedPolityFeatures.isEmpty()) {
        emptyList<Path>() to null
    } else {
        buildPathSet(highlightedPolityFeatures, w, h, bbox, tol, close = true, merge = false)
    }

    val ghostPaths = if (ghost == null) {
        emptyList<Path>() to null
    } else {
        val changed = RegionLayer.polities(ghost).filter { ft ->
            val sig = ft.geometry?.ringSignature()
            sig != null && sig !in currentSigs
        }
        buildPathSet(changed, w, h, bbox, tol, close = true, merge = mergeForZoom)
    }

    val lakePathsByAlpha = hydro.asSequence()
        .filter { f ->
            (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                (f.geometry?.type?.contains("Polygon") == true)
        }
        .groupBy { lakeFillAlpha(it.properties.rank) }
        .map { (alpha, fs) ->
            alpha to buildPathSet(fs, w, h, bbox, tol, close = true, merge = mergeForZoom)
        }
        .sortedBy { it.first }

    val riverPathsByWidth = hydro.asSequence()
        .filter { f ->
            (year == Int.MIN_VALUE || visibleInYear(f, year)) &&
                (f.geometry?.type?.contains("Polygon") != true)
        }
        .groupBy { riverWidth(it.properties.rank) }
        .map { (width, fs) ->
            width to buildPathSet(fs, w, h, bbox, tol, close = false, merge = mergeForZoom)
        }
        .sortedBy { it.first }

    val corridorPaths = buildPathSet(
        corridors.filter { year == Int.MIN_VALUE || visibleInYear(it, year) },
        w, h, bbox, tol, close = false, merge = mergeForZoom,
    )

    val regionPaths = buildPathSet(
        RegionLayer.regions(snapshot),
        w, h, bbox, tol, close = true, merge = mergeForZoom,
    )

    // 政区界线绝不裁进邻邦（neighbor）的近透明占位面，否则自绘道界会穿出河西/塞北落到荒漠里；
    // 若当前政区全部来自单朝自绘几何包（如 tang-dao），进一步只裁切到主角政权（如唐），不越入吐蕃/南诏。
    val nonNeighbor = territoryGroups.filterNot { it.isNeighbor }
    val clipGroups = if (RegionLayer.usesOwnRegionGeometry(snapshot)) {
        nonNeighbor.filter { it.isMain }.ifEmpty { nonNeighbor }
    } else {
        nonNeighbor
    }
    val clipPaths = clipGroups.flatMap { it.paths }
    val polityClipPath = if (clipPaths.isEmpty()) {
        null
    } else {
        Path().apply {
            fillType = PathFillType.NonZero
            for (p in clipPaths) addPath(p)
        }
    }

    return MapVectorGeometry(
        territoryGroups = territoryGroups,
        highlightedPolityPaths = highlightedPolityPaths,
        ghostPaths = ghostPaths,
        lakePathsByAlpha = lakePathsByAlpha,
        riverPathsByWidth = riverPathsByWidth,
        corridorPaths = corridorPaths,
        regionPaths = regionPaths,
        polityClipPath = polityClipPath,
    )
}
