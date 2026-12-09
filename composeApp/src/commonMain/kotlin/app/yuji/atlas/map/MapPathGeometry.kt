package app.yuji.atlas.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.GeoJsonDecoder
import kotlinx.serialization.json.JsonElement

/** 一组同色疆域（同一政权）：合批后一次画完，主角政权排在最后压在上面。 */
internal data class TerritoryGroup(
    val color: Color,
    val isMain: Boolean,
    val isNeighbor: Boolean = false,
    val paths: List<Path>,
    val bounds: List<Rect> = emptyList(),
)

/**
 * 一组「基坐标 Path + 各 Path 的 AABB」。
 * bounds 为 null 表示这一组是整幅合并路径（低缩放时的合批快路径）。
 */
internal typealias PathSet = Pair<List<Path>, List<Rect>?>

/**
 * 几何签名——把一个 feature 的全部环坐标量化到 0.01° 后拼成字符串，
 * 用于残影 diff（前朝与当朝几何相同则 signature 相等，不画残影）。
 */
internal fun ringSignature(coords: JsonElement): String =
    GeoJsonDecoder.allRings(coords).joinToString("|") { ring ->
        ring.joinToString(";") { (lon, lat) ->
            "${(lon * 100).toInt()},${(lat * 100).toInt()}"
        }
    }

internal fun buildBasePaths(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    close: Boolean = true,
    simplifyTol: Float = 0f,
): List<Path> {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(
        w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(),
        h / (maxLat - minLat).coerceAtLeast(0.001).toFloat(),
    )
    val halfW = w / 2f
    val halfH = h / 2f
    val out = ArrayList<Path>(features.size)
    for (ft in features) {
        val geom = ft.geometry ?: continue
        for (ring in geom.flatRings()) {
            if (ring.size < 6) continue
            val px = FloatArray(ring.size)
            var i = 0
            while (i + 1 < ring.size) {
                px[i] = halfW + ((ring[i] - midLon) * s0).toFloat()
                px[i + 1] = halfH - ((ring[i + 1] - midLat) * s0).toFloat()
                i += 2
            }
            val pts = if (simplifyTol > 0f) simplifyRingPx(px, simplifyTol) else px
            val path = Path()
            var k = 0
            while (k + 1 < pts.size) {
                if (k == 0) path.moveTo(pts[k], pts[k + 1]) else path.lineTo(pts[k], pts[k + 1])
                k += 2
            }
            if (pts.size >= 4) {
                if (close) path.close()
                out.add(path)
            }
        }
    }
    return out
}

/**
 * Douglas-Peucker 简化：输入/输出都是 x,y 交替的像素数组，[tolerance] 为像素误差。
 */
private fun simplifyRingPx(points: FloatArray, tolerance: Float): FloatArray {
    val n = points.size / 2
    if (n < 3) return points
    val keep = BooleanArray(n)
    keep[0] = true
    keep[n - 1] = true
    val stack = ArrayDeque<IntArray>()
    stack.addLast(intArrayOf(0, n - 1))
    val tol2 = tolerance * tolerance
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        if (b <= a + 1) continue
        val ax = points[a * 2]
        val ay = points[a * 2 + 1]
        val bx = points[b * 2]
        val by = points[b * 2 + 1]
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        var best = -1
        var bestD = tol2
        for (i in a + 1 until b) {
            val px = points[i * 2]
            val py = points[i * 2 + 1]
            val d: Float = if (len2 == 0f) {
                val ex = px - ax
                val ey = py - ay
                ex * ex + ey * ey
            } else {
                val t = ((px - ax) * dx + (py - ay) * dy) / len2
                val cx = ax + dx * t.coerceIn(0f, 1f)
                val cy = ay + dy * t.coerceIn(0f, 1f)
                val ex = px - cx
                val ey = py - cy
                ex * ex + ey * ey
            }
            if (d > bestD) {
                bestD = d
                best = i
            }
        }
        if (best >= 0) {
            keep[best] = true
            stack.addLast(intArrayOf(a, best))
            stack.addLast(intArrayOf(best, b))
        }
    }
    var kept = 0
    for (k in 0 until n) if (keep[k]) kept++
    val out = FloatArray(kept * 2)
    var j = 0
    for (k in 0 until n) if (keep[k]) {
        out[j++] = points[k * 2]
        out[j++] = points[k * 2 + 1]
    }
    return out
}

/** 合并版 [buildBasePaths]：把整组的环写进一个 Path，供低缩放合批一次画完。 */
private fun buildMergedPath(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    close: Boolean = false,
): Path? {
    val minLon = bbox.getOrElse(0) { 58.0 }
    val minLat = bbox.getOrElse(1) { 2.0 }
    val maxLon = bbox.getOrElse(2) { 152.0 }
    val maxLat = bbox.getOrElse(3) { 62.0 }
    val midLon = (minLon + maxLon) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val s0 = minOf(
        w / (maxLon - minLon).coerceAtLeast(0.001).toFloat(),
        h / (maxLat - minLat).coerceAtLeast(0.001).toFloat(),
    )
    val halfW = w / 2f
    val halfH = h / 2f
    var path: Path? = null
    for (ft in features) {
        val geom = ft.geometry ?: continue
        for (ring in geom.flatRings()) {
            if (ring.size < 6) continue
            val p = path ?: Path().also { path = it }
            var i = 0
            while (i + 1 < ring.size) {
                val x = halfW + ((ring[i] - midLon) * s0).toFloat()
                val y = halfH - ((ring[i + 1] - midLat) * s0).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                i += 2
            }
            if (close) p.close()
        }
    }
    return path
}

/** 按缩放桶选择「合批」还是「逐要素 + 视口裁剪」。 */
internal fun buildPathSet(
    features: List<GeoFeature>,
    w: Float,
    h: Float,
    bbox: List<Double>,
    simplifyTol: Float,
    close: Boolean,
    merge: Boolean,
): PathSet {
    if (merge) return listOfNotNull(buildMergedPath(features, w, h, bbox, close)) to null
    val paths = buildBasePaths(features, w, h, bbox, close = close, simplifyTol = simplifyTol)
    return paths to paths.map { it.getBounds() }
}

/** 基坐标 AABB 经「平移 + 中心等比缩放」后的屏幕矩形是否与视口相交（相机无旋转）。 */
internal fun inViewportRect(b: Rect, cam: MapCameraState, w: Float, h: Float, padPx: Float): Boolean {
    if (b.isEmpty) return false
    val z = cam.zoom
    val left = w / 2f + (b.left - w / 2f) * z + cam.panX
    val right = w / 2f + (b.right - w / 2f) * z + cam.panX
    val top = h / 2f + (b.top - h / 2f) * z + cam.panY
    val bottom = h / 2f + (b.bottom - h / 2f) * z + cam.panY
    return left < w + padPx && right > -padPx && top < h + padPx && bottom > -padPx
}

internal fun DrawScope.drawCachedPaths(
    paths: List<Path>,
    cam: MapCameraState,
    w: Float,
    h: Float,
    strokeOnly: Boolean,
    color: Color,
    lineWidth: Float = 1.5f,
    dash: Boolean = false,
    fillAlpha: Float = 0.24f,
    strokeAlpha: Float = 0.4f,
    strokeColor: Color = color,
    cull: Boolean = false,
    pathBounds: List<Rect>? = null,
) {
    if (paths.isEmpty()) return
    val z = cam.zoom
    val padPx = lineWidth + 2f
    fun inViewport(index: Int): Boolean {
        if (!cull) return true
        val b = pathBounds?.getOrNull(index) ?: paths[index].getBounds()
        return inViewportRect(b, cam, w, h, padPx)
    }
    translate(left = cam.panX, top = cam.panY) {
        scale(scale = z, pivot = Offset(w / 2f, h / 2f)) {
            if (strokeOnly) {
                val effect = if (dash) PathEffect.dashPathEffect(floatArrayOf(8f / z, 6f / z)) else null
                val style = Stroke(width = lineWidth / z, pathEffect = effect)
                for (i in paths.indices) if (inViewport(i)) drawPath(paths[i], color, style = style)
            } else {
                val style = Stroke(width = lineWidth / z)
                for (i in paths.indices) {
                    if (!inViewport(i)) continue
                    drawPath(paths[i], color.copy(alpha = fillAlpha))
                    drawPath(paths[i], strokeColor.copy(alpha = strokeAlpha), style = style)
                }
            }
        }
    }
}
