package app.yuji.atlas.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

data class LayoutPoint(val x: Float, val y: Float)

data class NetworkLayout(
    val nodePositions: Map<String, LayoutPoint>,
    val edgeControlPoints: Map<String, LayoutPoint>,
    val edgeLabelPoints: Map<String, LayoutPoint>,
)

data class StoryTrack(
    val personKey: String,
    val label: String,
    val baseY: Float,
    val points: List<LayoutPoint>,
)

data class StoryHubPoint(
    val intersection: StoryIntersection,
    val center: LayoutPoint,
)

data class StorylineLayout(
    val tracks: List<StoryTrack>,
    val hubs: List<StoryHubPoint>,
    val tickPositions: List<Pair<Int, Float>>,
)

/**
 * 人物关系网与时空交汇轨纯数学布局器（无 Compose 依赖，直接跑 JVM 几何防重叠单测）。
 */
object RelationGraphLayout {

    fun computeNetworkLayout(
        model: RelationGraphModel,
        width: Float,
        height: Float,
        overrides: Map<String, LayoutPoint> = emptyMap(),
    ): NetworkLayout {
        if (model.nodes.isEmpty() || width <= 0f || height <= 0f) {
            return NetworkLayout(emptyMap(), emptyMap(), emptyMap())
        }
        val padX = (width * 0.14f).coerceIn(36f, 64f)
        val padY = (height * 0.14f).coerceIn(28f, 54f)
        val cx = width / 2f
        val cy = height / 2f

        val centerNode = model.nodes.firstOrNull { it.kind != GraphNodeKind.PERSON }
            ?: model.nodes.firstOrNull { it.isCore }
            ?: model.nodes.first()
        val others = model.nodes.filter { it.key != centerNode.key }

        val pos = linkedMapOf<String, LayoutPoint>()
        pos[centerNode.key] = clampPoint(overrides[centerNode.key] ?: LayoutPoint(cx, cy), width, height, padX, padY)

        val rx = ((width - padX * 2f) * 0.44f).coerceAtLeast(40f)
        val ry = ((height - padY * 2f) * 0.44f).coerceAtLeast(36f)
        others.forEachIndexed { idx, node ->
            val angle = (2.0 * PI * idx / others.size.coerceAtLeast(1)) - PI / 2.0
            val defaultPt = LayoutPoint(
                x = cx + (rx * cos(angle)).toFloat(),
                y = cy + (ry * sin(angle)).toFloat(),
            )
            pos[node.key] = clampPoint(overrides[node.key] ?: defaultPt, width, height, padX, padY)
        }

        // 对未手动拖拽的节点做轻度排斥微调，确保不互压
        val minSep = (minOf(width, height) * 0.22f).coerceIn(48f, 88f)
        repeat(10) {
            val keys = pos.keys.toList()
            for (i in keys.indices) {
                for (j in i + 1 until keys.size) {
                    val ka = keys[i]
                    val kb = keys[j]
                    val pa = pos[ka] ?: continue
                    val pb = pos[kb] ?: continue
                    val dx = pb.x - pa.x
                    val dy = pb.y - pa.y
                    val dist = hypot(dx, dy)
                    if (dist < minSep) {
                        val push = (minSep - dist) * 0.45f
                        val ux = if (dist > 0.01f) dx / dist else 1f
                        val uy = if (dist > 0.01f) dy / dist else 0f
                        if (ka != centerNode.key && ka !in overrides) {
                            pos[ka] = clampPoint(LayoutPoint(pa.x - ux * push, pa.y - uy * push), width, height, padX, padY)
                        }
                        if (kb != centerNode.key && kb !in overrides) {
                            pos[kb] = clampPoint(LayoutPoint(pb.x + ux * push, pb.y + uy * push), width, height, padX, padY)
                        }
                    }
                }
            }
        }

        val ctrlMap = linkedMapOf<String, LayoutPoint>()
        val labelMap = linkedMapOf<String, LayoutPoint>()
        val placedLabels = mutableListOf<LayoutPoint>()
        val pairCount = mutableMapOf<String, Int>()

        model.edges.forEachIndexed { idx, edge ->
            val p1 = pos[edge.fromKey] ?: return@forEachIndexed
            val p2 = pos[edge.toKey] ?: return@forEachIndexed
            val pairKey = if (edge.fromKey <= edge.toKey) "${edge.fromKey}|${edge.toKey}" else "${edge.toKey}|${edge.fromKey}"
            val seen = (pairCount[pairKey] ?: 0) + 1
            pairCount[pairKey] = seen

            val curveOffset = (if (idx % 2 == 0) 1f else -1f) * (if (seen > 1) 28f else 14f)
            val dx = p2.x - p1.x
            val dy = p2.y - p1.y
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val ux = dx / len
            val uy = dy / len

            val ctrl = LayoutPoint(
                x = (p1.x + p2.x) / 2f - uy * curveOffset,
                y = (p1.y + p2.y) / 2f + ux * curveOffset,
            )
            ctrlMap[edge.id] = ctrl

            // 二次贝塞尔 t=0.5 中点，并对重叠胶囊做垂直避让
            var lx = 0.25f * p1.x + 0.5f * ctrl.x + 0.25f * p2.x
            var ly = 0.25f * p1.y + 0.5f * ctrl.y + 0.25f * p2.y
            for (prev in placedLabels) {
                if (abs(lx - prev.x) < 56f && abs(ly - prev.y) < 20f) {
                    ly += if (ly >= prev.y) 20f else -20f
                }
            }
            val clampedLabel = clampPoint(LayoutPoint(lx, ly), width, height, padX * 0.75f, 16f)
            placedLabels += clampedLabel
            labelMap[edge.id] = clampedLabel
        }

        return NetworkLayout(pos, ctrlMap, labelMap)
    }

    fun computeStorylineLayout(
        model: RelationGraphModel,
        width: Float,
        height: Float,
        padL: Float = (width * 0.18f).coerceIn(68f, 100f),
        padR: Float = (width * 0.10f).coerceIn(28f, 64f),
        padT: Float = 32f,
        padB: Float = 22f,
    ): StorylineLayout {
        val persons = model.nodes.filter { it.kind == GraphNodeKind.PERSON }
        if (persons.isEmpty() || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            return StorylineLayout(emptyList(), emptyList(), emptyList())
        }
        val hubsSorted = model.intersections.sortedBy { it.year }
        val (yMin, yMax) = if (hubsSorted.isNotEmpty()) {
            val lo = hubsSorted.first().year
            val hi = hubsSorted.last().year
            val spanPad = ((hi - lo) * 0.14f).roundToInt().coerceAtLeast(5)
            (lo - spanPad) to (hi + spanPad).coerceAtLeast(lo - spanPad + 1)
        } else {
            val lo = model.yearRange.first
            val hi = model.yearRange.last.coerceAtLeast(lo + 1)
            lo to hi
        }

        val effPadL = padL.coerceIn(24f, width * 0.45f)
        val effPadR = padR.coerceIn(16f, width * 0.25f)
        val effPadT = padT.coerceIn(16f, height * 0.30f)
        val effPadB = padB.coerceIn(12f, height * 0.25f)
        val usableW = (width - effPadL - effPadR).coerceAtLeast(40f)
        fun xOf(year: Int): Float =
            effPadL + ((year - yMin).toFloat() / (yMax - yMin).coerceAtLeast(1)) * usableW

        val laneY = persons.mapIndexed { idx, _ ->
            if (persons.size == 1) (effPadT + height - effPadB) / 2f
            else effPadT + (idx.toFloat() / (persons.size - 1)) * (height - effPadT - effPadB)
        }
        val personIndexByKey = persons.mapIndexed { idx, p -> p.key.lowercase() to idx }.toMap()

        val minHubGap = if (hubsSorted.size > 1) minOf(48f, usableW / hubsSorted.size) else 0f
        var prevHubX = effPadL - minHubGap
        val hubPoints = hubsSorted.map { hub ->
            val participantYs = hub.personKeys.mapNotNull { personIndexByKey[it.lowercase()]?.let { i -> laneY[i] } }
            val avgY = if (participantYs.isNotEmpty()) participantYs.average().toFloat() else (height / 2f)
            val rawX = xOf(hub.year)
            val spacedX = maxOf(rawX, prevHubX + minHubGap).coerceIn(effPadL + 12f, width - effPadR)
            prevHubX = spacedX
            StoryHubPoint(
                intersection = hub,
                center = LayoutPoint(spacedX, avgY.coerceIn(effPadT, height - effPadB)),
            )
        }

        val tracks = persons.mapIndexed { idx, person ->
            val baseY = laneY[idx]
            val pts = mutableListOf<LayoutPoint>()
            pts += LayoutPoint(effPadL, baseY)
            hubPoints.forEach { hp ->
                val hit = hp.intersection.personKeys.any { it.equals(person.key, ignoreCase = true) }
                pts += LayoutPoint(hp.center.x, if (hit) hp.center.y else baseY)
            }
            val endX = xOf(person.span.getOrNull(1)?.coerceAtMost(yMax) ?: yMax)
            pts += LayoutPoint(maxOf(endX, width - effPadR), baseY)
            StoryTrack(person.key, person.label, baseY, pts)
        }

        val ticks = hubPoints.map { it.intersection.year to it.center.x }.distinctBy { it.first }
        return StorylineLayout(tracks, hubPoints, ticks)
    }

    private fun clampPoint(pt: LayoutPoint, w: Float, h: Float, padX: Float, padY: Float): LayoutPoint =
        LayoutPoint(
            x = pt.x.coerceIn(padX, (w - padX).coerceAtLeast(padX)),
            y = pt.y.coerceIn(padY, (h - padY).coerceAtLeast(padY)),
        )
}
