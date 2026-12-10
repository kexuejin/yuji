package app.yuji.atlas.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 静态底图层缓存的快照：位图 + 渲染时的相机锚点。
 */
internal class BaseMapCache(
    val bitmap: ImageBitmap,
    val zoom: Float,
    val panX: Float,
    val panY: Float,
    /** 渲染时的 baseCacheKey；轮询循环用它发现「图层/快照变了」并强制重建。 */
    val key: String,
)

/** 静态底图缓存四周多渲染的边距（像素）。 */
internal const val BASE_CACHE_MARGIN = 260f

/** 离屏底图缓存最大像素数（约 64MB RGBA），超高分屏超出时回退直绘以防 OOM。 */
internal const val MAX_BASE_CACHE_PIXELS = 16_000_000L

internal fun anchorZoomOf(cache: BaseMapCache, cam: MapCameraState): Float =
    (cam.zoom / cache.zoom).coerceIn(0.05f, 20f)

private val ReliefDarkTint = Color(0xFF5E5445)

/** 绘制静态底图层（纸底 → 晕渲底图/瓦片 → 疆域 → 政区线 → 水系 → 廊道），供离屏缓存与直绘共用。 */
internal fun DrawScope.drawStaticMapBase(
    anchorCam: MapCameraState,
    anchorVp: Viewport,
    w: Float,
    h: Float,
    paper: Color,
    darkUi: Boolean,
    layers: MapLayers,
    relief: ImageBitmap?,
    reliefFrame: ReliefFrame?,
    territoryGroups: List<TerritoryGroup>,
    regionPaths: PathSet,
    polityClipPath: Path?,
    lakePathsByAlpha: List<Pair<Float, PathSet>>,
    riverPathsByWidth: List<Pair<Float, PathSet>>,
    corridorPaths: PathSet,
) {
    drawRect(paper)

    if (relief != null) {
        val (tlx, tly) = anchorVp.toScreen(58.0, 62.0)
        val (brx, bry) = anchorVp.toScreen(152.0, 2.0)
        drawImage(
            relief,
            dstOffset = IntOffset(tlx.toInt(), tly.toInt()),
            dstSize = IntSize((brx - tlx).toInt(), (bry - tly).toInt()),
            alpha = if (darkUi) 0.9f else 0.5f,
            colorFilter = if (darkUi) ColorFilter.tint(ReliefDarkTint, BlendMode.Modulate) else null,
        )
    }

    if (reliefFrame != null && reliefFrame.tiles.isNotEmpty()) {
        val tileAlpha = if (darkUi) 0.9f else 0.5f
        val tileTint = if (darkUi) ColorFilter.tint(ReliefDarkTint, BlendMode.Modulate) else null
        for (t in reliefFrame.tiles) {
            val (lx, ty) = anchorVp.toScreen(t.tile.lonWest, t.tile.latNorth)
            val (rx, by) = anchorVp.toScreen(t.tile.lonEast, t.tile.latSouth)
            val left = floor(lx).toInt()
            val top = floor(ty).toInt()
            val width = ceil(rx).toInt() - left + ReliefTiles.SEAM_OVERLAP_PX
            val height = ceil(by).toInt() - top + ReliefTiles.SEAM_OVERLAP_PX
            if (width <= 0 || height <= 0) continue
            drawRect(
                paper,
                topLeft = Offset(left.toFloat(), top.toFloat()),
                size = Size(width.toFloat(), height.toFloat()),
            )
            drawImage(
                t.image,
                dstOffset = IntOffset(left, top),
                dstSize = IntSize(width, height),
                alpha = tileAlpha,
                colorFilter = tileTint,
            )
        }
    }

    if (layers.territory) {
        for (g in territoryGroups) {
            if (g.isNeighbor) {
                drawCachedPaths(
                    g.paths, anchorCam, w, h, strokeOnly = false,
                    color = AtlasColors.Neighbor,
                    fillAlpha = 0.14f,
                    strokeAlpha = 0f,
                    cull = true,
                    pathBounds = g.bounds,
                )
            } else {
                drawCachedPaths(
                    g.paths, anchorCam, w, h, strokeOnly = false,
                    color = if (darkUi) territoryFillDark(g.color, g.isMain)
                    else territoryFill(g.color, paper, g.isMain),
                    strokeColor = if (darkUi) territoryStrokeDark(g.color) else g.color,
                    lineWidth = if (g.isMain) 1.3f else 1.1f,
                    fillAlpha = territoryFillAlpha(if (g.isMain) "main" else null),
                    strokeAlpha = if (g.isMain) 0.8f else 0.62f,
                    cull = true,
                    pathBounds = g.bounds,
                )
            }
        }
    }

    val (regionList, regionBounds) = regionPaths
    if (layers.regions && regionList.isNotEmpty()) {
        val z = anchorCam.zoom
        val line = if (darkUi) AtlasColors.Paper.copy(alpha = 0.46f)
        else AtlasColors.Ink.copy(alpha = 0.50f)
        val casing = if (darkUi) Color.Transparent else paper.copy(alpha = 0.30f)
        translate(left = anchorCam.panX, top = anchorCam.panY) {
            scale(scale = z, pivot = Offset(w / 2f, h / 2f)) {
                val strokes: DrawScope.() -> Unit = {
                    for (i in regionList.indices) {
                        if (regionBounds != null && !inViewportRect(regionBounds[i], anchorCam, w, h, 3f)) continue
                        val p = regionList[i]
                        if (casing.alpha > 0.01f) {
                            drawPath(p, casing, style = Stroke(width = 2.6f / z))
                        }
                        drawPath(p, line, style = Stroke(width = 1.0f / z))
                    }
                }
                if (polityClipPath != null) clipPath(polityClipPath) { strokes() } else strokes()
            }
        }
    }

    if (layers.hydro) {
        for ((fillAlpha, set) in lakePathsByAlpha) {
            drawCachedPaths(
                set.first, anchorCam, w, h, strokeOnly = false, color = AtlasColors.Water,
                lineWidth = 0.8f, fillAlpha = fillAlpha, strokeAlpha = 0.35f,
                cull = set.second != null, pathBounds = set.second,
            )
        }
        if (anchorCam.zoom > 1.4f) {
            for ((width, set) in riverPathsByWidth) {
                drawCachedPaths(
                    set.first, anchorCam, w, h, strokeOnly = true,
                    color = AtlasColors.Water.copy(alpha = 0.6f), lineWidth = width,
                    cull = set.second != null, pathBounds = set.second,
                )
            }
        }
    }

    if (layers.corridors && anchorCam.zoom > 2.6f) {
        val (corridorList, corridorBounds) = corridorPaths
        drawCachedPaths(
            corridorList, anchorCam, w, h, strokeOnly = true,
            color = AtlasColors.Gold.copy(alpha = 0.68f), lineWidth = 1.8f, dash = true,
            cull = corridorBounds != null, pathBounds = corridorBounds,
        )
    }
}

/** 将已缓存的静态底图位图按当前相机锚点变换贴到画布。 */
internal fun DrawScope.drawCachedBaseBitmap(
    cachedBase: BaseMapCache,
    cam: MapCameraState,
    w: Float,
    h: Float,
) {
    val k = anchorZoomOf(cachedBase, cam)
    val margin = BASE_CACHE_MARGIN
    val dx = w / 2f * (1f - k) + cam.panX - cachedBase.panX * k - margin * k
    val dy = h / 2f * (1f - k) + cam.panY - cachedBase.panY * k - margin * k
    drawImage(
        cachedBase.bitmap,
        dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()),
        dstSize = IntSize(
            ((w + margin * 2f) * k).roundToInt().coerceAtLeast(1),
            ((h + margin * 2f) * k).roundToInt().coerceAtLeast(1),
        ),
        filterQuality = FilterQuality.Low,
    )
}
