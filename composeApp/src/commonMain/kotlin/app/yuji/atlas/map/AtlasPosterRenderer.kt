package app.yuji.atlas.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as UiCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.engine.JourneyStep
import app.yuji.atlas.engine.JourneyTrack
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.model.StoryCamp
import app.yuji.atlas.model.StoryStop
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.theme.AtlasColors
import kotlin.math.roundToInt
import kotlin.random.Random

/** 海报画幅比例：竖版适配小红书/朋友圈，横版适配桌面/博客插图。 */
enum class PosterAspect(val width: Int, val height: Int, val labelZh: String) {
    Portrait3x4(960, 1280, "竖版 3:4"),
    Landscape4x3(1280, 960, "横版 4:3"),
}

enum class PosterMode {
    DYNASTY,
    PERSON_JOURNEY,
    MULTI_JOURNEY,
    EVENT_STORY,
}

/** 舆图海报的完整文案与元数据契约（纯数据，便于单测与离屏渲染复用）。 */
data class AtlasPosterSpec(
    val mode: PosterMode,
    val title: String,
    val subtitle: String,
    val quote: String,
    val sealTop: String,
    val sealBottom: String,
    val year: Int,
    val deepLink: String,
    val fileName: String,
    val attributionLine: String = "禹迹 · Tracks of Yu（非官方第三方历史舆图）",
    val provenanceLine: String = "历史疆域示意 · 数据出处与许可见 DATA_PROVENANCE.md",
)

/** 将年份格式化为适合方印排版的紧凑字样（如 -221 → 前221，744 → 744）。 */
internal fun formatSealYear(year: Int): String = when {
    year < 0 -> "前${-year}"
    year == 0 -> "元年"
    else -> year.toString()
}

/** 构造适合微信/小红书粘贴的社交分享配文。 */
internal fun posterShareCaption(spec: AtlasPosterSpec): String = buildString {
    append(spec.title)
    if (spec.subtitle.isNotBlank()) {
        append("｜")
        append(spec.subtitle)
    }
    if (spec.quote.isNotBlank()) {
        append("\n「")
        append(spec.quote.take(64))
        append("」")
    }
    append("\n")
    append(spec.deepLink)
    append("  #禹迹 #历史地图")
}

/** 从当前 [AppState] 自动推导海报模式（事件沙盘 > 多人并看 > 单人行迹 > 朝代舆图）。 */
fun buildAtlasPosterSpec(state: AppState, snapshot: Snapshot?): AtlasPosterSpec {
    val year = state.timeline.year()
    val sealBottom = formatSealYear(year)

    val activeEventKey = (state.sheet as? Sheet.EventStory)?.key
        ?: state.eventJourney.story()?.key?.takeIf { state.eventJourney.size() > 0 }
    if (activeEventKey != null) {
        val story = state.repo.story(activeEventKey)
        if (story != null) {
            val stop = state.eventJourney.currentStop() ?: story.stops.firstOrNull()
            val years = story.stops.map { it.year }.filter { it != 0 }
            val span = if (years.size >= 2) state.spanLine(years.min(), years.max()) else state.yearText(year)
            return AtlasPosterSpec(
                mode = PosterMode.EVENT_STORY,
                title = state.text(story.zh),
                subtitle = "$span · ${story.stops.size} ${state.text("站双阵营沙盘")}",
                quote = stop?.quoteZh?.ifBlank { stop.titleZh }.orEmpty(),
                sealTop = "禹迹",
                sealBottom = formatSealYear(stop?.year ?: year),
                year = stop?.year ?: year,
                deepLink = DeepLinkParser.buildEvent(story.key),
                fileName = "yuji_event_${story.key}.png",
            )
        }
    }

    val isMulti = state.sheet is Sheet.MultiJourney || state.selection is Selection.MultiJourney
    if (isMulti && state.multiJourney.tracks().size >= 2) {
        val tracks = state.multiJourney.tracks()
        val epoch = state.multiJourney.sharedEpoch()
        val title = tracks.joinToString(" × ") { it.nameZh }
        val subtitle = if (epoch != null) {
            state.cohortLine(tracks.size, epoch.first, epoch.last, state.multiJourney.sharedCount())
        } else {
            "${tracks.size} ${state.text("人并看")} · ${state.text("同途")} ${state.multiJourney.sharedCount()} ${state.text("站")}"
        }
        return AtlasPosterSpec(
            mode = PosterMode.MULTI_JOURNEY,
            title = title,
            subtitle = subtitle,
            quote = state.multiJourney.current()?.let { state.stopTitle(it.stop) }.orEmpty(),
            sealTop = "禹迹",
            sealBottom = sealBottom,
            year = year,
            deepLink = DeepLinkParser.buildMulti(state.multiPersons),
            fileName = "yuji_multi_${year}.png",
        )
    }

    val activeJourney = state.journey.current()
    if (activeJourney != null && state.journey.allStops().size >= 2) {
        val stops = state.journey.allStops()
        val curStop = state.journey.currentStop() ?: stops.first()
        val quote = state.stopQuote(curStop).ifBlank { state.stopTitle(curStop) }
        return AtlasPosterSpec(
            mode = PosterMode.PERSON_JOURNEY,
            title = state.journeyTitle(activeJourney),
            subtitle = "${state.journeySpan(activeJourney)} · ${stops.size} ${state.text("站行迹")}",
            quote = quote,
            sealTop = "禹迹",
            sealBottom = formatSealYear(curStop.year),
            year = curStop.year,
            deepLink = DeepLinkParser.build(stops.map { it.year }, stops.map { it.ancientZh }),
            fileName = "yuji_journey_${activeJourney.key}.png",
        )
    }

    val era = state.timeline.currentEra()
    val brief = state.repo.dynastyBriefFor(year)
    val yearStr = state.yearText(year)
    val title = if (brief != null && brief.title.isNotBlank()) {
        "${state.text(brief.title)} · $yearStr"
    } else {
        yearStr
    }
    val eraPart = era?.let {
        when {
            it.emperorZh.isBlank() && it.era.isBlank() -> ""
            it.emperorZh.isBlank() -> state.text(it.era)
            it.era.isBlank() || it.era == it.emperorZh -> state.text(it.emperorZh)
            else -> "${state.text(it.emperorZh)} · ${state.text(it.era)}"
        }
    }.orEmpty()
    val captionPart = snapshot?.caption?.let { state.text(it) }.orEmpty()
    val subtitle = listOf(eraPart, captionPart).filter { it.isNotBlank() }.joinToString(" · ")
    val quote = brief?.summary?.takeIf { it.isNotBlank() }?.let { state.text(it) }.orEmpty()

    return AtlasPosterSpec(
        mode = PosterMode.DYNASTY,
        title = title,
        subtitle = subtitle,
        quote = quote,
        sealTop = "禹迹",
        sealBottom = sealBottom,
        year = year,
        deepLink = "yuji://atlas?year=$year",
        fileName = "yuji_atlas_${year}.png",
    )
}

/** 渲染海报所需的地图场景快照输入。 */
data class PosterMapInput(
    val snapshot: Snapshot?,
    val relief: ImageBitmap?,
    val markers: List<MapMarker>,
    val layers: MapLayers,
    val hydro: List<GeoFeature>,
    val corridors: List<GeoFeature>,
    val highlightedPolity: PolityProfile?,
    val journeyStops: List<JourneyStop>,
    val activeStopIndex: Int,
    val journeyTracks: List<JourneyTrack>,
    val journeySteps: List<JourneyStep>,
    val activeJourneyStep: Int,
    val eventStops: List<StoryStop>,
    val eventCamps: List<StoryCamp>,
    val activeEventStop: Int,
    val camera: MapCameraState,
)

/**
 * 离屏渲染完整「宣纸舆图海报」到 [ImageBitmap]：
 * 书衣双线框 + 顶部题签与朱砂年份方印 + 居中精绘山河舆图（含比例尺与行迹叠加层）+ 底部出处署名与深链。
 */
fun renderAtlasPoster(
    spec: AtlasPosterSpec,
    mapInput: PosterMapInput,
    aspect: PosterAspect,
    darkTheme: Boolean,
    showMarkers: Boolean,
    textMeasurer: TextMeasurer,
    density: Density = Density(1f, 1f),
): ImageBitmap {
    val w = aspect.width
    val h = aspect.height
    val image = ImageBitmap(w, h)

    val paper = if (darkTheme) AtlasColors.PaperDark else AtlasColors.Paper
    val ink = if (darkTheme) AtlasColors.OnPaperDark else AtlasColors.Ink
    val inkSoft = if (darkTheme) Color(0xFFC4B8A4) else AtlasColors.InkSoft
    val inkMuted = if (darkTheme) Color(0xFF9C907D) else AtlasColors.InkMuted
    val borderColor = if (darkTheme) Color(0xFF6B5F4E) else AtlasColors.InkFaint
    val sealBg = if (darkTheme) AtlasColors.CinnabarSoft else AtlasColors.Cinnabar
    val sealInk = Color(0xFFFCF7EA)

    val pad = 44f
    val headerTop = pad + 26f
    val sealSize = 92f
    val hasQuote = spec.quote.isNotBlank()
    val headerHeight = if (hasQuote) 152f else 108f
    val footerHeight = 96f

    val mapLeft = pad + 22f
    val mapTop = headerTop + headerHeight + 14f
    val mapRight = w - pad - 22f
    val mapBottom = h - pad - footerHeight - 16f
    val mapW = (mapRight - mapLeft).coerceAtLeast(100f)
    val mapH = (mapBottom - mapTop).coerceAtLeast(100f)

    val bbox = mapInput.snapshot?.bbox?.ifEmpty { null } ?: listOf(58.0, 2.0, 152.0, 62.0)
    val posterCam = buildPosterCamera(mapInput, bbox, mapW, mapH)
    val posterVp = Viewport(bbox, mapW, mapH, posterCam.zoom, posterCam.panX, posterCam.panY)
    val zoomBucket = when {
        posterCam.zoom < 1.6f -> 1f
        posterCam.zoom < 3.2f -> 2f
        posterCam.zoom < 6.4f -> 4f
        else -> 8f
    }

    val effectiveLayers = mapInput.layers.copy(
        markers = showMarkers && mapInput.layers.markers,
        ghost = false,
    )
    val vectorGeometry = buildMapVectorGeometry(
        snapshot = mapInput.snapshot,
        ghost = null,
        highlightedPolity = mapInput.highlightedPolity,
        hydro = mapInput.hydro,
        corridors = mapInput.corridors,
        year = spec.year,
        w = mapW,
        h = mapH,
        bbox = bbox,
        zoomBucket = zoomBucket,
    )
    val highlightedFeatures = RegionLayer.matchingPolities(mapInput.snapshot, mapInput.highlightedPolity)

    val canvas = UiCanvas(image)
    CanvasDrawScope().draw(
        density = density,
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(w.toFloat(), h.toFloat()),
    ) {
        // 1. 宣纸底色 + 确定性纸面纤维肌理
        drawRect(paper)
        drawPosterPaperFibers(w.toFloat(), h.toFloat(), darkTheme)

        // 2. 书衣双线外框
        drawRoundRect(
            color = borderColor.copy(alpha = 0.72f),
            topLeft = Offset(pad, pad),
            size = Size(w - pad * 2f, h - pad * 2f),
            cornerRadius = CornerRadius(12f),
            style = Stroke(width = 2f),
        )
        drawRoundRect(
            color = borderColor.copy(alpha = 0.36f),
            topLeft = Offset(pad + 8f, pad + 8f),
            size = Size(w - (pad + 8f) * 2f, h - (pad + 8f) * 2f),
            cornerRadius = CornerRadius(8f),
            style = Stroke(width = 1f),
        )

        // 3. 顶部题签（左侧标题/副题/引言）+ 右侧朱砂年份方印
        val textLeft = pad + 26f
        val textMaxW = (w - pad - 26f - sealSize - 24f - textLeft).coerceAtLeast(180f).roundToInt()

        val titleStyle = TextStyle(
            color = ink,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
        )
        val titleLayout = textMeasurer.measure(
            text = spec.title,
            style = titleStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = textMaxW),
        )
        drawText(titleLayout, topLeft = Offset(textLeft, headerTop))

        var curY = headerTop + titleLayout.size.height + 10f
        if (spec.subtitle.isNotBlank()) {
            val subStyle = TextStyle(
                color = inkSoft,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
            val subLayout = textMeasurer.measure(
                text = spec.subtitle,
                style = subStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = textMaxW),
            )
            drawText(subLayout, topLeft = Offset(textLeft, curY))
            curY += subLayout.size.height + 12f
        }

        if (hasQuote) {
            val quoteStyle = TextStyle(
                color = inkMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                lineHeight = 20.sp,
            )
            val quoteLayout = textMeasurer.measure(
                text = spec.quote,
                style = quoteStyle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = (textMaxW - 14).coerceAtLeast(120)),
            )
            drawRect(
                color = sealBg.copy(alpha = 0.78f),
                topLeft = Offset(textLeft, curY + 2f),
                size = Size(3.5f, (quoteLayout.size.height - 4f).coerceAtLeast(14f)),
            )
            drawText(quoteLayout, topLeft = Offset(textLeft + 12f, curY))
        }

        // 右上朱砂年份印章
        drawCinnabarYearSeal(
            topLeft = Offset(w - pad - 24f - sealSize, headerTop + 4f),
            size = sealSize,
            bgColor = sealBg,
            inkColor = sealInk,
            topText = spec.sealTop,
            bottomText = spec.sealBottom,
            textMeasurer = textMeasurer,
        )

        // 4. 居中精绘山河舆图画幅
        drawRect(
            color = paper,
            topLeft = Offset(mapLeft, mapTop),
            size = Size(mapW, mapH),
        )
        clipRect(left = mapLeft, top = mapTop, right = mapRight, bottom = mapBottom) {
            translate(left = mapLeft, top = mapTop) {
                drawStaticMapBase(
                    anchorCam = posterCam,
                    anchorVp = posterVp,
                    w = mapW,
                    h = mapH,
                    paper = paper,
                    darkUi = darkTheme,
                    layers = effectiveLayers,
                    relief = mapInput.relief,
                    reliefFrame = null,
                    territoryGroups = vectorGeometry.territoryGroups,
                    regionPaths = vectorGeometry.regionPaths,
                    polityClipPath = vectorGeometry.polityClipPath,
                    lakePathsByAlpha = vectorGeometry.lakePathsByAlpha,
                    riverPathsByWidth = vectorGeometry.riverPathsByWidth,
                    corridorPaths = vectorGeometry.corridorPaths,
                )

                drawGhostAndHighlight(
                    cam = posterCam,
                    w = mapW,
                    h = mapH,
                    paper = paper,
                    darkUi = darkTheme,
                    layers = effectiveLayers,
                    ghostAlpha = 0f,
                    ghostPaths = vectorGeometry.ghostPaths,
                    highlightedPolityPaths = vectorGeometry.highlightedPolityPaths,
                )

                drawJourneyOverlays(
                    vp = posterVp,
                    journeyStops = mapInput.journeyStops,
                    activeStopIndex = mapInput.activeStopIndex,
                    quizPin = null,
                    quizTarget = null,
                    journeyTracks = mapInput.journeyTracks,
                    journeySteps = mapInput.journeySteps,
                    activeJourneyStep = mapInput.activeJourneyStep,
                    eventStops = mapInput.eventStops,
                    eventCamps = mapInput.eventCamps,
                    activeEventStop = mapInput.activeEventStop,
                )

                if (mapInput.snapshot != null) {
                    drawMarkersAndLabels(
                        snapshot = mapInput.snapshot,
                        vp = posterVp,
                        cam = posterCam,
                        paper = paper,
                        darkUi = darkTheme,
                        layers = effectiveLayers,
                        showMarkers = effectiveLayers.markers,
                        markers = mapInput.markers,
                        selectedId = null,
                        highlightedPolityFeatures = highlightedFeatures,
                        textMeasurer = textMeasurer,
                        labelStyle = TextStyle(fontSize = 13.sp, color = ink),
                        passLabelStyle = TextStyle(fontSize = 11.sp, color = ink),
                        labelObstacles = emptyList(),
                    )
                }

                // 舆图左下角比例尺
                drawPosterScaleBar(
                    vp = posterVp,
                    mapH = mapH,
                    paper = paper,
                    ink = inkSoft,
                    textMeasurer = textMeasurer,
                )
            }
        }
        drawRect(
            color = borderColor.copy(alpha = 0.85f),
            topLeft = Offset(mapLeft, mapTop),
            size = Size(mapW, mapH),
            style = Stroke(width = 1.6f),
        )

        // 5. 底部出处署名与深链铭牌
        val footerTop = mapBottom + 20f
        drawLine(
            color = borderColor.copy(alpha = 0.45f),
            start = Offset(mapLeft, footerTop - 6f),
            end = Offset(mapRight, footerTop - 6f),
            strokeWidth = 1f,
        )

        val linkMaxW = (mapW * 0.42f).roundToInt().coerceAtLeast(180)
        val linkStyle = TextStyle(
            color = sealBg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        val linkLayout = textMeasurer.measure(
            text = spec.deepLink,
            style = linkStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = linkMaxW),
        )
        val pillPadX = 12f
        val pillPadY = 6f
        val pillW = linkLayout.size.width + pillPadX * 2f
        val pillH = linkLayout.size.height + pillPadY * 2f
        val pillLeft = mapRight - pillW
        val pillTop = footerTop + 14f
        drawRoundRect(
            color = sealBg.copy(alpha = if (darkTheme) 0.18f else 0.10f),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(8f),
        )
        drawRoundRect(
            color = sealBg.copy(alpha = 0.40f),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(8f),
            style = Stroke(width = 1f),
        )
        drawText(linkLayout, topLeft = Offset(pillLeft + pillPadX, pillTop + pillPadY))

        val attrMaxW = (pillLeft - mapLeft - 18f).roundToInt().coerceAtLeast(160)
        val attrStyle = TextStyle(
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        val attrLayout = textMeasurer.measure(
            text = spec.attributionLine,
            style = attrStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = attrMaxW),
        )
        drawText(attrLayout, topLeft = Offset(mapLeft, footerTop + 8f))

        val provStyle = TextStyle(
            color = inkMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Normal,
        )
        val provLayout = textMeasurer.measure(
            text = spec.provenanceLine,
            style = provStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = attrMaxW),
        )
        drawText(provLayout, topLeft = Offset(mapLeft, footerTop + 8f + attrLayout.size.height + 6f))
    }

    return image
}

private fun buildPosterCamera(
    input: PosterMapInput,
    bbox: List<Double>,
    w: Float,
    h: Float,
): MapCameraState {
    val pts = when {
        input.eventStops.isNotEmpty() -> buildList {
            input.eventStops.forEach { s ->
                if (s.coord.size >= 2) add(s.coord[0] to s.coord[1])
                if (s.fromCoord.size >= 2) add(s.fromCoord[0] to s.fromCoord[1])
                s.prongs.forEach { p -> if (p.fromCoord.size >= 2) add(p.fromCoord[0] to p.fromCoord[1]) }
            }
        }
        input.journeyTracks.size >= 2 -> input.journeyTracks.flatMap { it.stops }
            .mapNotNull { s -> if (s.coord.size >= 2) s.coord[0] to s.coord[1] else null }
        input.journeyStops.size >= 2 -> input.journeyStops
            .mapNotNull { s -> if (s.coord.size >= 2) s.coord[0] to s.coord[1] else null }
        else -> emptyList()
    }
    if (pts.size >= 2) {
        val fit = fitToBbox(
            world = bbox,
            target = listOf(
                pts.minOf { it.first }, pts.minOf { it.second },
                pts.maxOf { it.first }, pts.maxOf { it.second },
            ),
            w = w,
            h = h,
        )
        return MapCameraState().apply {
            zoom = fit.zoom
            panX = fit.panX
            panY = fit.panY
            clampPan(bbox, w, h)
        }
    }
    val s0Full = minOf(w / 94f, h / 60f)
    val initialZoom = maxOf(w / (94f * s0Full), h / (60f * s0Full)).coerceAtLeast(1f)
    val z = if (input.camera.zoom > 0f) input.camera.zoom.coerceIn(initialZoom, 6f) else initialZoom
    return MapCameraState().apply {
        zoom = z
        panX = input.camera.panX
        panY = input.camera.panY
        clampPan(bbox, w, h)
    }
}

private fun DrawScope.drawCinnabarYearSeal(
    topLeft: Offset,
    size: Float,
    bgColor: Color,
    inkColor: Color,
    topText: String,
    bottomText: String,
    textMeasurer: TextMeasurer,
) {
    drawRoundRect(
        color = bgColor,
        topLeft = topLeft,
        size = Size(size, size),
        cornerRadius = CornerRadius(10f),
    )
    drawRoundRect(
        color = inkColor.copy(alpha = 0.85f),
        topLeft = Offset(topLeft.x + 5f, topLeft.y + 5f),
        size = Size(size - 10f, size - 10f),
        cornerRadius = CornerRadius(6f),
        style = Stroke(width = 1.6f),
    )
    val topStyle = TextStyle(
        color = inkColor,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
    )
    val bottomStyle = TextStyle(
        color = inkColor,
        fontSize = if (bottomText.length >= 4) 15.sp else 18.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val topLayout = textMeasurer.measure(topText, topStyle, maxLines = 1)
    val bottomLayout = textMeasurer.measure(bottomText, bottomStyle, maxLines = 1)
    val dividerY = topLeft.y + size * 0.50f
    drawLine(
        color = inkColor.copy(alpha = 0.55f),
        start = Offset(topLeft.x + 14f, dividerY),
        end = Offset(topLeft.x + size - 14f, dividerY),
        strokeWidth = 1f,
    )
    drawText(
        topLayout,
        topLeft = Offset(
            topLeft.x + (size - topLayout.size.width) / 2f,
            topLeft.y + (size * 0.50f - topLayout.size.height) / 2f + 2f,
        ),
    )
    drawText(
        bottomLayout,
        topLeft = Offset(
            topLeft.x + (size - bottomLayout.size.width) / 2f,
            dividerY + (size * 0.50f - bottomLayout.size.height) / 2f - 2f,
        ),
    )
}

private fun DrawScope.drawPosterScaleBar(
    vp: Viewport,
    mapH: Float,
    paper: Color,
    ink: Color,
    textMeasurer: TextMeasurer,
) {
    val (barPx, barKm) = ScaleBar.fit(120f, vp.pixelsPerDegree, vp.centerLat)
    if (barPx <= 12f || barKm <= 0.0) return
    val label = ScaleBar.label(barKm)
    val labelLayout = textMeasurer.measure(
        label,
        TextStyle(color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium),
        maxLines = 1,
    )
    val boxW = labelLayout.size.width + barPx + 26f
    val boxH = 26f
    val left = 14f
    val top = mapH - boxH - 14f
    drawRoundRect(
        color = paper.copy(alpha = 0.86f),
        topLeft = Offset(left, top),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(6f),
    )
    drawText(labelLayout, topLeft = Offset(left + 8f, top + (boxH - labelLayout.size.height) / 2f))
    val barX = left + 14f + labelLayout.size.width
    val barY = top + boxH / 2f
    drawLine(ink, Offset(barX, barY), Offset(barX + barPx, barY), strokeWidth = 2f)
    drawLine(ink, Offset(barX, barY - 4f), Offset(barX, barY + 4f), strokeWidth = 2f)
    drawLine(ink, Offset(barX + barPx, barY - 4f), Offset(barX + barPx, barY + 4f), strokeWidth = 2f)
}

private fun DrawScope.drawPosterPaperFibers(w: Float, h: Float, darkTheme: Boolean) {
    val fiber = if (darkTheme) AtlasColors.Highlight else AtlasColors.Shade
    val glow = if (darkTheme) AtlasColors.Shade else AtlasColors.Highlight
    val rnd = Random(0x5A17)
    repeat(140) {
        val x = rnd.nextFloat() * w
        val y = rnd.nextFloat() * h
        val len = 4f + rnd.nextFloat() * 12f
        val dx = (rnd.nextFloat() - 0.5f) * 8f
        drawLine(
            color = fiber.copy(alpha = 0.04f + rnd.nextFloat() * 0.06f),
            start = Offset(x, y),
            end = Offset((x + dx).coerceIn(0f, w), (y + len).coerceIn(0f, h)),
            strokeWidth = 0.9f,
        )
    }
    repeat(48) {
        drawCircle(
            color = glow.copy(alpha = 0.05f + rnd.nextFloat() * 0.05f),
            radius = 1.2f + rnd.nextFloat() * 2.5f,
            center = Offset(rnd.nextFloat() * w, rnd.nextFloat() * h),
        )
    }
}
