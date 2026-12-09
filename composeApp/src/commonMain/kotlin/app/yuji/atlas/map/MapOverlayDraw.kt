package app.yuji.atlas.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuji.atlas.engine.JourneyStep
import app.yuji.atlas.engine.JourneyTrack
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.model.StoryCamp
import app.yuji.atlas.model.StoryStop
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.theme.AtlasColors

/** 绘制前朝残影虚线与政权疆域高亮描边。 */
internal fun DrawScope.drawGhostAndHighlight(
    cam: MapCameraState,
    w: Float,
    h: Float,
    paper: Color,
    darkUi: Boolean,
    layers: MapLayers,
    ghostAlpha: Float,
    ghostPaths: PathSet,
    highlightedPolityPaths: PathSet,
) {
    if (layers.ghost && ghostAlpha > 0.01f) {
        val (ghostList, ghostBounds) = ghostPaths
        drawCachedPaths(
            ghostList, cam, w, h, strokeOnly = true,
            color = AtlasColors.Cinnabar.copy(alpha = ghostAlpha), dash = true,
            cull = ghostBounds != null, pathBounds = ghostBounds,
        )
    }

    if (layers.territory && highlightedPolityPaths.first.isNotEmpty()) {
        val (hiList, hiBounds) = highlightedPolityPaths
        val accent = if (darkUi) Color(0xFFE5BE6A) else AtlasColors.Gold
        val halo = if (darkUi) Color.Black.copy(alpha = 0.55f) else paper.copy(alpha = 0.85f)
        drawCachedPaths(
            hiList, cam, w, h, strokeOnly = false,
            color = accent, fillAlpha = if (darkUi) 0.14f else 0.10f,
            strokeColor = halo, strokeAlpha = halo.alpha, lineWidth = 5.4f,
            cull = hiBounds != null, pathBounds = hiBounds,
        )
        drawCachedPaths(
            hiList, cam, w, h, strokeOnly = true,
            color = accent.copy(alpha = 0.96f), lineWidth = 2.6f,
            cull = hiBounds != null, pathBounds = hiBounds,
        )
    }
}

/** 绘制单人行迹、寻址揭晓落针、多人并看轨道与事件双阵营攻守路线。 */
internal fun DrawScope.drawJourneyOverlays(
    vp: Viewport,
    journeyStops: List<JourneyStop>,
    activeStopIndex: Int,
    quizPin: Pair<Double, Double>?,
    quizTarget: Pair<Double, Double>?,
    journeyTracks: List<JourneyTrack>,
    journeySteps: List<JourneyStep>,
    activeJourneyStep: Int,
    eventStops: List<StoryStop>,
    eventCamps: List<StoryCamp>,
    activeEventStop: Int,
) {
    if (journeyStops.size >= 2) {
        val pts = journeyStops.mapNotNull { s ->
            if (s.coord.size >= 2) {
                val (px, py) = vp.toScreen(s.coord[0], s.coord[1])
                Offset(px, py)
            } else null
        }
        for (i in 0 until pts.size - 1) {
            drawLine(
                color = AtlasColors.Cinnabar.copy(alpha = 0.7f),
                start = pts[i], end = pts[i + 1],
                strokeWidth = 3f,
            )
        }
        pts.forEachIndexed { i, pt ->
            val active = i == activeStopIndex
            drawCircle(
                color = if (active) AtlasColors.Cinnabar else AtlasColors.Paper,
                radius = if (active) 16f else 13f,
                center = pt,
            )
            drawCircle(AtlasColors.Cinnabar, radius = 13f, center = pt, style = Stroke(width = 2f))
        }
    }

    if (quizPin != null && quizTarget != null) {
        val pinPt = vp.toScreen(quizPin.first, quizPin.second).let { Offset(it.first, it.second) }
        val targetPt = vp.toScreen(quizTarget.first, quizTarget.second).let { Offset(it.first, it.second) }
        val dashed = Path().apply {
            moveTo(pinPt.x, pinPt.y)
            lineTo(targetPt.x, targetPt.y)
        }
        drawPath(
            dashed,
            AtlasColors.Cinnabar,
            style = Stroke(width = 1.8f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
        )
        drawCircle(AtlasColors.Paper, radius = 8f, center = pinPt)
        drawCircle(AtlasColors.Water, radius = 5.5f, center = pinPt)
        drawCircle(AtlasColors.Paper, radius = 9f, center = targetPt)
        drawCircle(AtlasColors.Cinnabar, radius = 6f, center = targetPt)
    }

    if (journeyTracks.size >= 2) {
        val activeKey = journeySteps.getOrNull(activeJourneyStep)?.key
        val palette = AtlasColors.MultiTrackPalette
        journeyTracks.forEachIndexed { ti, track ->
            val color = palette[ti % palette.size]
            val points = track.stops.mapNotNull { s ->
                if (s.coord.size >= 2) vp.toScreen(s.coord[0], s.coord[1]).let { Offset(it.first, it.second) }
                else null
            }
            for (i in 0 until points.size - 1) {
                drawLine(color = color.copy(alpha = 0.75f), start = points[i], end = points[i + 1], strokeWidth = 3f)
            }
            points.forEach { pt ->
                drawCircle(color = AtlasColors.Paper, radius = 11f, center = pt)
                drawCircle(color = color, radius = 11f, center = pt, style = Stroke(width = 2f))
            }
        }
        journeySteps.forEach { step ->
            if (step.stop.coord.size < 2) return@forEach
            val (px, py) = vp.toScreen(step.stop.coord[0], step.stop.coord[1])
            val center = Offset(px, py)
            val active = step.key == activeKey
            if (step.shared) {
                drawCircle(color = AtlasColors.Gold, radius = if (active) 17f else 14f, center = center)
                drawCircle(color = AtlasColors.Paper, radius = 8f, center = center)
                drawCircle(color = AtlasColors.Gold, radius = 8f, center = center, style = Stroke(width = 2f))
            } else if (active) {
                drawCircle(color = AtlasColors.Cinnabar, radius = 14f, center = center)
            }
        }
    }

    if (eventStops.isNotEmpty()) {
        val palette = AtlasColors.MultiTrackPalette
        fun campColor(key: String): Color {
            val idx = eventCamps.indexOfFirst { it.key == key }
            return eventCamps.getOrNull(idx)?.color?.let { parseTint(it) }
                ?: palette[(if (idx < 0) 0 else idx) % palette.size]
        }
        fun project(coord: List<Double>): Offset? =
            if (coord.size >= 2) vp.toScreen(coord[0], coord[1]).let { Offset(it.first, it.second) }
            else null
        fun stroke(points: List<Offset>, color: Color, width: Float, alpha: Float) {
            for (k in 0 until points.size - 1) {
                drawLine(
                    color = AtlasColors.Paper.copy(alpha = 0.78f),
                    start = points[k], end = points[k + 1], strokeWidth = width + 2.5f,
                )
                drawLine(color = color.copy(alpha = alpha), start = points[k], end = points[k + 1], strokeWidth = width)
            }
        }
        eventStops.forEachIndexed { i, stop ->
            if (activeEventStop >= 0 && i > activeEventStop) return@forEachIndexed
            val color = campColor(stop.camp)
            val end = project(stop.coord)
            if (end != null) {
                val incoming = buildList {
                    project(stop.fromCoord)?.let { add(it) }
                    stop.via.forEach { v -> project(v)?.let { add(it) } }
                    add(end)
                }
                if (incoming.size >= 2) stroke(incoming, color, width = 3.5f, alpha = 0.8f)
                stop.prongs.forEach { p ->
                    val prongPts = buildList {
                        project(p.fromCoord)?.let { add(it) }
                        p.via.forEach { v -> project(v)?.let { add(it) } }
                        add(end)
                    }
                    if (prongPts.size >= 2) stroke(prongPts, campColor(p.camp), width = 2f, alpha = 0.55f)
                }
                val active = i == activeEventStop
                drawCircle(AtlasColors.Paper, radius = if (active) 12f else 8f, center = end)
                drawCircle(color, radius = if (active) 12f else 8f, center = end, style = Stroke(width = 2.5f))
                if (active) drawCircle(AtlasColors.Gold, radius = 18f, center = end, style = Stroke(width = 3f))
            }
        }
    }
}

/** 绘制地标点并统一做政权名、政区名与地名避让排版渲染。 */
internal fun DrawScope.drawMarkersAndLabels(
    snapshot: Snapshot,
    vp: Viewport,
    cam: MapCameraState,
    paper: Color,
    darkUi: Boolean,
    layers: MapLayers,
    showMarkers: Boolean,
    markers: List<MapMarker>,
    selectedId: String?,
    highlightedPolityFeatures: List<GeoFeature>,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
    passLabelStyle: TextStyle,
    labelObstacles: List<LabelBox>,
) {
    val labelAnchors = mutableListOf<LabelAnchor>()
    val labelTexts = mutableListOf<String>()
    val labelStyles = mutableListOf<TextStyle>()
    val labelBoxed = mutableListOf<Boolean>()

    val labelHalo = Shadow(color = paper, offset = Offset.Zero, blurRadius = 5f)
    val showLabels = layers.labels && !cam.zoomAnimating

    if (showLabels && layers.territory) {
        RegionLayer.polities(snapshot).forEach { f ->
            val p = f.properties
            val title = p.title ?: return@forEach
            val anchor = p.anchor ?: return@forEach
            if (anchor.size < 2) return@forEach
            val isMain = p.role == "main"
            val isHighlighted = f in highlightedPolityFeatures
            if (!isMain && !isHighlighted && cam.zoom < 2.4f) return@forEach
            val rawTint = parseTint(p.tint) ?: AtlasColors.Ink
            val tint = polityLabelInk(rawTint, darkUi)
            val style = TextStyle(
                fontSize = if (isMain || isHighlighted) 15.sp else 12.sp,
                fontWeight = when {
                    isHighlighted -> FontWeight.SemiBold
                    isMain -> FontWeight.Medium
                    else -> FontWeight.Normal
                },
                color = tint.copy(alpha = if (isHighlighted) 1f else 0.92f),
                shadow = labelHalo,
            )
            val (ax, ay) = vp.toScreen(anchor[0], anchor[1])
            val measured = textMeasurer.measure(title, style)
            val tw = measured.size.width.toFloat()
            labelAnchors.add(
                LabelAnchor(
                    x = ax - tw / 2f, y = ay, radius = 0f, priority = -1,
                    textWidth = tw + LABEL_PAD_X * 2, textHeight = measured.size.height.toFloat(),
                ),
            )
            labelTexts.add(title)
            labelStyles.add(style)
            labelBoxed.add(false)
        }
    }

    if (showLabels && layers.regions) {
        val capStyle = TextStyle(
            fontSize = 10.sp,
            fontWeight = FontWeight.Normal,
            color = (if (darkUi) AtlasColors.Paper else AtlasColors.Ink).copy(alpha = 0.62f),
            shadow = labelHalo,
        )
        RegionLayer.captioned(snapshot, cam.zoom).forEach { f ->
            val p = f.properties
            val title = p.title ?: return@forEach
            val anchor = p.anchor ?: return@forEach
            if (anchor.size < 2) return@forEach
            val (ax, ay) = vp.toScreen(anchor[0], anchor[1])
            val measured = textMeasurer.measure(title, capStyle)
            val tw = measured.size.width.toFloat()
            labelAnchors.add(
                LabelAnchor(
                    x = ax - tw / 2f, y = ay, radius = 0f, priority = 2,
                    textWidth = tw + LABEL_PAD_X * 2, textHeight = measured.size.height.toFloat(),
                ),
            )
            labelTexts.add(title)
            labelStyles.add(capStyle)
            labelBoxed.add(false)
        }
    }

    if (showMarkers && layers.markers) markers.forEach { m ->
        val (x, y) = vp.toScreen(m.lon, m.lat)
        val base = when (m.kind) {
            MapMarker.Kind.CITY -> AtlasColors.Ink.copy(alpha = 0.7f)
            MapMarker.Kind.PASS -> AtlasColors.Gold
            MapMarker.Kind.EVENT -> AtlasColors.Cinnabar
        }
        val r = when (m.kind) {
            MapMarker.Kind.CITY -> 5.5f
            MapMarker.Kind.PASS -> 7f
            MapMarker.Kind.EVENT -> 5f
        }
        if (m.id == selectedId) {
            drawCircle(Color.White, radius = r + 6f, center = Offset(x, y))
            drawCircle(base, radius = r + 4f, center = Offset(x, y), alpha = 0.35f)
        }
        when (m.kind) {
            MapMarker.Kind.PASS -> drawRect(
                base, topLeft = Offset(x - r, y - r), size = Size(r * 2, r * 2),
            )
            else -> drawCircle(base, radius = r, center = Offset(x, y))
        }
        val shouldLabel = showLabels && m.label.isNotBlank() && when {
            m.kind != MapMarker.Kind.CITY -> true
            else -> cam.zoom > 3.5f
        }
        if (shouldLabel) {
            val style = if (m.kind == MapMarker.Kind.PASS) passLabelStyle else labelStyle
            val measured = textMeasurer.measure(m.label, style)
            labelAnchors.add(
                LabelAnchor(
                    x = x, y = y, radius = r,
                    priority = if (m.kind == MapMarker.Kind.CITY) 1 else 0,
                    textWidth = measured.size.width + LABEL_PAD_X * 2,
                    textHeight = measured.size.height.toFloat(),
                ),
            )
            labelTexts.add(m.label)
            labelStyles.add(style)
            labelBoxed.add(true)
        }
    }

    val placedLabels = if (labelAnchors.isNotEmpty()) {
        resolveLabelBoxes(labelAnchors, size.width, size.height, labelObstacles)
    } else emptyList()
    placedLabels.forEachIndexed { i, box ->
        if (box == null) return@forEachIndexed
        val label = labelTexts[i]
        val style = labelStyles[i]
        if (labelBoxed[i]) {
            drawRoundRect(
                color = paper.copy(alpha = 0.82f),
                topLeft = Offset(box.x, box.y),
                size = Size(box.w, box.h),
                cornerRadius = CornerRadius(3f),
            )
        }
        drawText(
            textMeasurer = textMeasurer,
            text = label,
            style = style,
            topLeft = Offset(box.x + LABEL_PAD_X, box.y + LABEL_PAD_Y),
            size = Size(box.w - LABEL_PAD_X * 2, box.h - LABEL_PAD_Y * 2),
            maxLines = 1,
            overflow = TextOverflow.Visible,
        )
    }
}

/** 左下角动态比例尺浮条。 */
@Composable
internal fun MapScaleBarOverlay(
    vp: Viewport,
    controlsBottom: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val maxBarPx = with(density) { 88.dp.toPx() }
    val (barPx, barKm) = ScaleBar.fit(maxBarPx, vp.pixelsPerDegree, vp.centerLat)
    val barWidth = with(density) { barPx.toDp() }
    val barInk = MaterialTheme.colorScheme.onSurfaceVariant
    if (barPx > 8f && barKm > 0.0) {
        Row(
            modifier
                .padding(start = 12.dp, bottom = controlsBottom)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                ScaleBar.label(barKm),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Canvas(Modifier.size(width = barWidth, height = 10.dp)) {
                val y = size.height / 2f
                drawLine(barInk, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
                drawLine(barInk, Offset(0f, y - 4f), Offset(0f, y + 4f), strokeWidth = 2f)
                drawLine(barInk, Offset(size.width, y - 4f), Offset(size.width, y + 4f), strokeWidth = 2f)
            }
        }
    }
}

/** 右侧竖排缩放/全图浮控件。 */
@Composable
internal fun MapControlsOverlay(
    cam: MapCameraState,
    bbox: List<Double>,
    w: Float,
    h: Float,
    controlsEnd: Dp,
    controlsBottom: Dp,
    onBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .padding(end = controlsEnd, bottom = controlsBottom)
            .onGloballyPositioned { onBoundsChanged(it.boundsInRoot()) },
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        MapControl("＋", wide = false) {
            val old = cam.zoom
            val nz = (old * 1.4f).coerceAtMost(8f)
            val k = nz / old
            cam.zoom = nz
            cam.panX *= k
            cam.panY *= k
            cam.clampPan(bbox, w, h)
        }
        MapControl("－", wide = false) {
            val old = cam.zoom
            val nz = (old / 1.4f).coerceAtLeast(0.5f)
            val k = nz / old
            cam.zoom = nz
            cam.panX *= k
            cam.panY *= k
            cam.clampPan(bbox, w, h)
        }
        MapControl("全图", wide = true) {
            cam.zoom = 1f
            cam.panX = 0f
            cam.panY = 0f
        }
    }
}

/** 地图浮控件：米纸底 + 细边 + 墨色字，40dp 高。 */
@Composable
private fun MapControl(label: String, wide: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Box(
        Modifier
            .size(width = if (wide) 58.dp else 42.dp, height = 40.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (wide) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
