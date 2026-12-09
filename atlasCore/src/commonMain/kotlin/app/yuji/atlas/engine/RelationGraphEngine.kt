package app.yuji.atlas.engine

import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.EvidenceKind
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PersonRelation
import app.yuji.atlas.model.RelationType

/** 图谱展开视角：单人 / 多人 / 事件 / 城池 / 时代切片，共用同一引擎与界面。 */
sealed interface GraphFocus {
    data class Person(val key: String) : GraphFocus
    data class Persons(val keys: List<String>, val title: String = "") : GraphFocus
    data class Event(val eventId: String) : GraphFocus
    data class Place(val cityModern: String) : GraphFocus
    data class Era(val dynastyKey: String, val year: Int) : GraphFocus
}

enum class GraphNodeKind { PERSON, EVENT_HUB, PLACE_HUB }

data class GraphNode(
    val key: String,
    val label: String,
    val subtitle: String,
    val kind: GraphNodeKind,
    val isCore: Boolean,
    val span: List<Int> = emptyList(),
    val eventId: String? = null,
    val cityModern: String? = null,
)

data class GraphEdge(
    val id: String,
    val fromKey: String,
    val toKey: String,
    val type: RelationType,
    val label: String,
    val note: String,
    val isDerived: Boolean,
    val eventId: String? = null,
    val eventYear: Int? = null,
    val eventTitle: String? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val evidenceKind: EvidenceKind = EvidenceKind.HISTORY,
)

data class StoryIntersection(
    val eventId: String,
    val year: Int,
    val title: String,
    val site: String,
    val personKeys: List<String>,
)

sealed interface RichSegment {
    data class Plain(val text: String) : RichSegment
    data class PersonLink(val key: String, val label: String) : RichSegment
    data class EventLink(val eventId: String, val label: String, val year: Int) : RichSegment
}

data class RelationGraphModel(
    val focus: GraphFocus,
    val title: String,
    val subtitle: String,
    val nodes: List<GraphNode>,
    val edges: List<GraphEdge>,
    val intersections: List<StoryIntersection>,
    val yearRange: IntRange,
    val summarySegments: List<RichSegment>,
) {
    val isEmpty: Boolean get() = nodes.isEmpty() || edges.isEmpty()
}

/**
 * 多视角历史图谱构建器：
 * - 第 1 层：显式精编关系（[AtlasRepository.narrative]），优先使用 `anchorEventId`，缺失时自动回退 [AtlasRepository.sharedEvents]；
 * - 第 2 层：真实史事共现派生（[AtlasRepository.allEvents] 中多人物同场事件），自动覆盖无显式关系的朝代与城池；
 * - 纯函数可单测，与 Compose UI 彻底解耦。
 */
object RelationGraphBuilder {

    fun build(
        repo: AtlasRepository,
        focus: GraphFocus,
        includeDerived: Boolean = true,
        maxNodes: Int = 8,
    ): RelationGraphModel {
        val explicitPool = canonicalizeExplicitRelations(repo, repo.narrative.allRelations())
        val allEvents = repo.allEvents()
        val eventById = allEvents.associateBy { it.id }

        return when (focus) {
            is GraphFocus.Person -> buildPersonFocus(repo, focus, explicitPool, allEvents, eventById, includeDerived, maxNodes)
            is GraphFocus.Persons -> buildPersonsFocus(repo, focus, explicitPool, allEvents, eventById, includeDerived, maxNodes)
            is GraphFocus.Event -> buildEventFocus(repo, focus, explicitPool, eventById, includeDerived, maxNodes)
            is GraphFocus.Place -> buildPlaceFocus(repo, focus, explicitPool, allEvents, eventById, includeDerived, maxNodes)
            is GraphFocus.Era -> buildEraFocus(repo, focus, explicitPool, allEvents, eventById, includeDerived, maxNodes)
        }
    }

    /**
     * 归一化显式关系端点（消除 NarrativeSeed 与扩展包同人异 key 导致的重名节点），
     * 并对同一对人物、同类型且时间区间重叠的种子/包关系择优去重（避免平行边胶囊叠压）。
     */
    private fun canonicalizeExplicitRelations(
        repo: AtlasRepository,
        rawPool: List<PersonRelation>,
    ): List<PersonRelation> {
        fun canonicalEndpoint(key: String, zh: String): Pair<String, String> {
            val found = repo.findPerson(key) ?: repo.findPerson(zh)
            return if (found != null) found.key to found.zh else key to zh
        }
        fun richnessScore(r: PersonRelation): Int =
            (if (!r.id.startsWith("rel_")) 100 else 0) +
                (if (r.anchorEventId != null) 20 else 0) +
                (if (r.fromYear != null && r.toYear != null) 10 else 0) +
                r.noteZh.length
        fun rangesOverlapOrUnbounded(a: PersonRelation, b: PersonRelation): Boolean {
            val af = a.fromYear ?: return true
            val at = a.toYear ?: return true
            val bf = b.fromYear ?: return true
            val bt = b.toYear ?: return true
            return maxOf(af, bf) <= minOf(at, bt)
        }

        val normalized = rawPool.mapNotNull { rel ->
            val (fk, fz) = canonicalEndpoint(rel.fromKey, rel.fromZh)
            val (tk, tz) = canonicalEndpoint(rel.toKey, rel.toZh)
            if (fk.equals(tk, ignoreCase = true)) null
            else rel.copy(fromKey = fk, fromZh = fz, toKey = tk, toZh = tz)
        }
        val kept = mutableListOf<PersonRelation>()
        for (candidate in normalized.sortedByDescending(::richnessScore)) {
            val pk = pairKey(candidate.fromKey, candidate.toKey)
            val duplicate = kept.any { existing ->
                pairKey(existing.fromKey, existing.toKey) == pk &&
                    existing.type == candidate.type &&
                    rangesOverlapOrUnbounded(existing, candidate)
            }
            if (!duplicate) kept += candidate
        }
        return kept
    }

    private fun buildPersonFocus(
        repo: AtlasRepository,
        focus: GraphFocus.Person,
        explicitPool: List<PersonRelation>,
        allEvents: List<LandmarkEvent>,
        eventById: Map<String, LandmarkEvent>,
        includeDerived: Boolean,
        maxNodes: Int,
    ): RelationGraphModel {
        val center = repo.findPerson(focus.key)
        val centerKey = center?.key ?: focus.key
        val centerZh = center?.zh ?: focus.key

        val explicit = selectPersonEdges(explicitPool, centerKey, centerZh, maxNodes)
        val derived = if (includeDerived) {
            deriveCoOccurrenceEdges(
                events = allEvents.filter { centerKey in it.persons },
                existing = explicit,
                seedKeys = setOf(centerKey),
                maxEdges = 8,
            )
        } else {
            emptyList()
        }
        val chosen = trimEdgesToMaxNodes(explicit + derived, setOf(centerKey), maxNodes)
        val nodeKeys = linkedSetOf(centerKey).apply {
            chosen.forEach { add(it.fromKey); add(it.toKey) }
        }
        val nodes = nodeKeys.take(maxNodes).map { k -> personNode(repo, k, isCore = k.equals(centerKey, ignoreCase = true), explicit) }
        val nodeSet = nodes.map { it.key.lowercase() }.toSet()
        val edges = chosen.filter { it.fromKey.lowercase() in nodeSet && it.toKey.lowercase() in nodeSet }
            .map { toGraphEdge(repo, it, eventById) }

        val dynastyLabel = center?.dynastyKey?.let { DynastyKeys.label(it) } ?: ""
        val subtitle = buildString {
            if (dynastyLabel.isNotBlank()) append(dynastyLabel)
            val span = center?.span
            if (span != null && span.size >= 2) {
                if (isNotEmpty()) append(" · ")
                append("${fmtYearShort(span[0])}–${fmtYearShort(span[1])}")
            }
        }.ifBlank { center?.descZh?.take(24).orEmpty() }

        return assembleModel(
            repo = repo,
            focus = focus,
            title = centerZh,
            subtitle = subtitle,
            nodes = nodes,
            edges = edges,
            allEvents = allEvents,
            eventById = eventById,
        )
    }

    private fun buildPersonsFocus(
        repo: AtlasRepository,
        focus: GraphFocus.Persons,
        explicitPool: List<PersonRelation>,
        allEvents: List<LandmarkEvent>,
        eventById: Map<String, LandmarkEvent>,
        includeDerived: Boolean,
        maxNodes: Int,
    ): RelationGraphModel {
        val coreKeys = focus.keys.mapNotNull { repo.findPerson(it)?.key ?: it.takeIf { s -> s.isNotBlank() } }.distinct()
        val coreSet = coreKeys.map { it.lowercase() }.toSet()

        val between = explicitPool.filter { it.fromKey.lowercase() in coreSet && it.toKey.lowercase() in coreSet }
        val bridges = explicitPool.filter { it.fromKey.lowercase() in coreSet || it.toKey.lowercase() in coreSet }
        val explicit = (between + bridges).distinctBy { it.id }

        val relevantEvents = allEvents.filter { ev ->
            val hitCount = ev.persons.count { it.lowercase() in coreSet }
            hitCount >= 2 || (hitCount >= 1 && ev.persons.size >= 2)
        }.sortedByDescending { ev -> ev.persons.count { p -> p.lowercase() in coreSet } }

        val derived = if (includeDerived) {
            deriveCoOccurrenceEdges(relevantEvents, explicit, coreSet, maxEdges = 8)
        } else {
            emptyList()
        }

        val chosen = trimEdgesToMaxNodes(explicit + derived, coreKeys.toSet(), maxNodes)
        val nodeKeys = linkedSetOf<String>().apply {
            addAll(coreKeys)
            chosen.forEach { add(it.fromKey); add(it.toKey) }
        }
        val nodes = nodeKeys.take(maxNodes).map { k -> personNode(repo, k, isCore = k.lowercase() in coreSet, explicit) }
        val nodeSet = nodes.map { it.key.lowercase() }.toSet()
        val edges = chosen.filter { it.fromKey.lowercase() in nodeSet && it.toKey.lowercase() in nodeSet }
            .map { toGraphEdge(repo, it, eventById) }

        val title = focus.title.ifBlank {
            coreKeys.map { repo.findPerson(it)?.zh ?: it }.joinToString(" × ")
        }
        return assembleModel(
            repo = repo,
            focus = focus,
            title = title,
            subtitle = "多人关系与史事对照",
            nodes = nodes,
            edges = edges,
            allEvents = allEvents,
            eventById = eventById,
        )
    }

    private fun buildEventFocus(
        repo: AtlasRepository,
        focus: GraphFocus.Event,
        explicitPool: List<PersonRelation>,
        eventById: Map<String, LandmarkEvent>,
        includeDerived: Boolean,
        maxNodes: Int,
    ): RelationGraphModel {
        val ev = eventById[focus.eventId]
            ?: return RelationGraphModel(focus, focus.eventId, "", emptyList(), emptyList(), emptyList(), 0..0, emptyList())
        val hubKey = "__event__${ev.id}"
        val anchoredRels = explicitPool.filter { it.anchorEventId == ev.id }
        val actorKeys = linkedSetOf<String>().apply {
            addAll(ev.persons)
            anchoredRels.forEach { add(it.fromKey); add(it.toKey) }
        }
        val keptActors = actorKeys.take((maxNodes - 1).coerceAtLeast(1))
        val actorSet = keptActors.map { it.lowercase() }.toSet()

        val peerExplicit = explicitPool.filter {
            it.fromKey.lowercase() in actorSet && it.toKey.lowercase() in actorSet
        }
        val hubNode = GraphNode(
            key = hubKey,
            label = shortTitle(ev.zh),
            subtitle = "${fmtYearShort(ev.year)} · ${ev.site}",
            kind = GraphNodeKind.EVENT_HUB,
            isCore = true,
            eventId = ev.id,
        )
        val personNodes = keptActors.map { k -> personNode(repo, k, isCore = false, peerExplicit) }
        val peerGraphEdges = peerExplicit.map { toGraphEdge(repo, it, eventById) }

        val hubEdges = if (includeDerived || peerGraphEdges.isEmpty()) {
            keptActors.map { pk ->
                val pName = repo.findPerson(pk)?.zh ?: pk
                GraphEdge(
                    id = "ev_hub_${ev.id}_$pk",
                    fromKey = hubKey,
                    toKey = pk,
                    type = RelationType.ALLY,
                    label = "涉事方",
                    note = "${pName}参与「${shortTitle(ev.zh)}」（${fmtYearShort(ev.year)} · ${ev.site}）。",
                    isDerived = true,
                    eventId = ev.id,
                    eventYear = ev.year,
                    eventTitle = shortTitle(ev.zh),
                )
            }
        } else {
            emptyList()
        }

        val allEdges = (peerGraphEdges + hubEdges).distinctBy { it.id }
        return assembleModel(
            repo = repo,
            focus = focus,
            title = shortTitle(ev.zh),
            subtitle = "${fmtYearShort(ev.year)} · ${ev.site}",
            nodes = listOf(hubNode) + personNodes,
            edges = allEdges,
            allEvents = listOf(ev),
            eventById = eventById,
            extraIntersection = StoryIntersection(ev.id, ev.year, shortTitle(ev.zh), ev.site, keptActors),
        )
    }

    private fun buildPlaceFocus(
        repo: AtlasRepository,
        focus: GraphFocus.Place,
        explicitPool: List<PersonRelation>,
        allEvents: List<LandmarkEvent>,
        eventById: Map<String, LandmarkEvent>,
        includeDerived: Boolean,
        maxNodes: Int,
    ): RelationGraphModel {
        val city = focus.cityModern.trim()
        val cityEvents = (repo.eventsForCity(city) + allEvents.filter { it.site.contains(city) })
            .distinctBy { it.id }
            .sortedBy { it.year }
        val actorScores = linkedMapOf<String, Int>()
        val actorFirstEvent = linkedMapOf<String, LandmarkEvent>()
        for (ev in cityEvents) {
            for (pk in ev.persons) {
                actorScores[pk] = (actorScores[pk] ?: 0) + 1
                if (pk !in actorFirstEvent) actorFirstEvent[pk] = ev
            }
        }
        val keptActors = actorScores.entries
            .sortedByDescending { it.value }
            .take((maxNodes - 1).coerceAtLeast(1))
            .map { it.key }
        if (keptActors.isEmpty()) {
            return RelationGraphModel(focus, city, "此地人物与史事", emptyList(), emptyList(), emptyList(), 0..0, emptyList())
        }
        val actorSet = keptActors.map { it.lowercase() }.toSet()
        val peerExplicit = explicitPool.filter {
            it.fromKey.lowercase() in actorSet && it.toKey.lowercase() in actorSet
        }
        val peerDerived = if (includeDerived) {
            deriveCoOccurrenceEdges(cityEvents, peerExplicit, actorSet, maxEdges = 6)
        } else {
            emptyList()
        }

        val hubKey = "__place__$city"
        val hubNode = GraphNode(
            key = hubKey,
            label = city,
            subtitle = "${cityEvents.size} 件史事",
            kind = GraphNodeKind.PLACE_HUB,
            isCore = true,
            cityModern = city,
        )
        val personNodes = keptActors.map { k -> personNode(repo, k, isCore = false, peerExplicit) }
        val peerEdges = (peerExplicit + peerDerived).map { toGraphEdge(repo, it, eventById) }

        val placeLinks = if (includeDerived || peerEdges.isEmpty()) {
            keptActors.mapNotNull { pk ->
                val ev = actorFirstEvent[pk] ?: return@mapNotNull null
                val pName = repo.findPerson(pk)?.zh ?: pk
                GraphEdge(
                    id = "pl_hub_${city}_$pk",
                    fromKey = hubKey,
                    toKey = pk,
                    type = RelationType.ALLY,
                    label = fmtYearShort(ev.year),
                    note = "${pName}于 ${fmtYearShort(ev.year)} 在${city}经历「${shortTitle(ev.zh)}」。",
                    isDerived = true,
                    eventId = ev.id,
                    eventYear = ev.year,
                    eventTitle = shortTitle(ev.zh),
                )
            }
        } else {
            emptyList()
        }

        return assembleModel(
            repo = repo,
            focus = focus,
            title = city,
            subtitle = "城池风云 · ${keptActors.size} 位关联人物",
            nodes = listOf(hubNode) + personNodes,
            edges = (peerEdges + placeLinks).distinctBy { it.id },
            allEvents = cityEvents,
            eventById = eventById,
        )
    }

    private fun buildEraFocus(
        repo: AtlasRepository,
        focus: GraphFocus.Era,
        explicitPool: List<PersonRelation>,
        allEvents: List<LandmarkEvent>,
        eventById: Map<String, LandmarkEvent>,
        includeDerived: Boolean,
        maxNodes: Int,
    ): RelationGraphModel {
        val dynEvents = allEvents.filter {
            it.dynastyKey.equals(focus.dynastyKey, ignoreCase = true) ||
                kotlin.math.abs(it.year - focus.year) <= 25
        }.sortedBy { kotlin.math.abs(it.year - focus.year) }

        val activePersons = repo.persons().filter { p ->
            val dynMatch = p.dynastyKey.equals(focus.dynastyKey, ignoreCase = true)
            val yearMatch = p.span.size >= 2 && focus.year in p.span[0]..p.span[1]
            dynMatch && yearMatch
        }.ifEmpty {
            dynEvents.flatMap { it.persons }.distinct().mapNotNull { repo.findPerson(it) }
        }

        val activeSet = activePersons.map { it.key.lowercase() }.toSet()
        val explicit = explicitPool.filter {
            it.fromKey.lowercase() in activeSet || it.toKey.lowercase() in activeSet
        }.sortedByDescending { rel ->
            val fromY = rel.fromYear
            val toY = rel.toYear
            when {
                fromY != null && toY != null && focus.year in fromY..toY -> 2
                fromY != null && toY != null -> 0
                else -> 1
            }
        }
        val derived = if (includeDerived) {
            deriveCoOccurrenceEdges(dynEvents, explicit, activeSet, maxEdges = 8)
        } else {
            emptyList()
        }
        val seedCore = activePersons.take(2).map { it.key }.toSet()
        val chosen = trimEdgesToMaxNodes(explicit + derived, seedCore, maxNodes)
        val nodeKeys = linkedSetOf<String>().apply {
            if (chosen.isEmpty()) activePersons.take(maxNodes).forEach { add(it.key) }
            chosen.forEach { add(it.fromKey); add(it.toKey) }
        }
        val nodes = nodeKeys.take(maxNodes).map { k -> personNode(repo, k, isCore = k in seedCore, explicit) }
        val nodeSet = nodes.map { it.key.lowercase() }.toSet()
        val edges = chosen.filter { it.fromKey.lowercase() in nodeSet && it.toKey.lowercase() in nodeSet }
            .map { toGraphEdge(repo, it, eventById) }

        val dynZh = DynastyKeys.label(focus.dynastyKey) ?: focus.dynastyKey
        return assembleModel(
            repo = repo,
            focus = focus,
            title = "$dynZh · ${fmtYearShort(focus.year)}",
            subtitle = "同期活跃人物脉络",
            nodes = nodes,
            edges = edges,
            allEvents = dynEvents,
            eventById = eventById,
        )
    }

    private fun selectPersonEdges(
        pool: List<PersonRelation>,
        personKey: String,
        personZh: String,
        maxNodes: Int,
    ): List<PersonRelation> {
        val direct = pool.filter {
            it.fromKey.equals(personKey, ignoreCase = true) ||
                it.toKey.equals(personKey, ignoreCase = true) ||
                (personZh.isNotBlank() && (it.fromZh == personZh || it.toZh == personZh))
        }
        if (direct.isEmpty()) return emptyList()
        val directKeys = direct.flatMap { listOf(it.fromKey.lowercase(), it.toKey.lowercase()) }.toSet()
        val expanded = pool.filter {
            it.fromKey.lowercase() in directKeys || it.toKey.lowercase() in directKeys
        }
        return trimEdgesToMaxNodes((direct + expanded).distinctBy { it.id }, setOf(personKey), maxNodes)
    }

    private fun deriveCoOccurrenceEdges(
        events: List<LandmarkEvent>,
        existing: List<PersonRelation>,
        seedKeys: Set<String>,
        maxEdges: Int,
    ): List<PersonRelation> {
        val knownPairs = existing.map { pairKey(it.fromKey, it.toKey) }.toMutableSet()
        val out = mutableListOf<PersonRelation>()
        val normalizedSeed = seedKeys.map { it.lowercase() }.toSet()

        for (ev in events.sortedBy { it.year }) {
            val ps = ev.persons.distinct()
            if (ps.size < 2) continue
            for (i in ps.indices) {
                for (j in i + 1 until ps.size) {
                    val a = ps[i]
                    val b = ps[j]
                    if (normalizedSeed.isNotEmpty() &&
                        a.lowercase() !in normalizedSeed &&
                        b.lowercase() !in normalizedSeed
                    ) continue
                    val pk = pairKey(a, b)
                    if (!knownPairs.add(pk)) continue
                    val siteTag = ev.site.substringBefore("（").substringBefore("·").trim().ifBlank { fmtYearShort(ev.year) }
                    out += PersonRelation(
                        id = "derived_${ev.id}_${a}_$b",
                        fromKey = a,
                        fromZh = a,
                        toKey = b,
                        toZh = b,
                        type = RelationType.ALLY,
                        labelZh = "同历·$siteTag",
                        noteZh = ev.zh,
                        anchorEventId = ev.id,
                    )
                    if (out.size >= maxEdges) return out
                }
            }
        }
        return out
    }

    private fun trimEdgesToMaxNodes(
        edges: List<PersonRelation>,
        seedNodes: Set<String>,
        maxNodes: Int,
    ): List<PersonRelation> {
        val keptNodes = seedNodes.map { it.lowercase() }.toMutableSet()
        val result = mutableListOf<PersonRelation>()
        for (edge in edges.distinctBy { it.id }) {
            val f = edge.fromKey.lowercase()
            val t = edge.toKey.lowercase()
            val added = (if (f in keptNodes) 0 else 1) + (if (t in keptNodes || t == f) 0 else 1)
            if (keptNodes.size + added <= maxNodes) {
                keptNodes += f
                keptNodes += t
                result += edge
            }
        }
        return result
    }

    private fun personNode(
        repo: AtlasRepository,
        key: String,
        isCore: Boolean,
        relations: List<PersonRelation>,
    ): GraphNode {
        val profile = repo.findPerson(key)
        val fallbackName = relations.firstOrNull { it.fromKey.equals(key, ignoreCase = true) }?.fromZh
            ?: relations.firstOrNull { it.toKey.equals(key, ignoreCase = true) }?.toZh
            ?: key
        val sub = buildString {
            val dyn = profile?.dynastyKey?.let { DynastyKeys.label(it) }
            if (!dyn.isNullOrBlank()) append(dyn)
            val sp = profile?.span
            if (sp != null && sp.size >= 2) {
                if (isNotEmpty()) append(" ")
                append("${fmtYearShort(sp[0])}–${fmtYearShort(sp[1])}")
            }
        }.ifBlank { profile?.courtesyZh.orEmpty() }

        return GraphNode(
            key = profile?.key ?: key,
            label = profile?.zh ?: fallbackName,
            subtitle = sub,
            kind = GraphNodeKind.PERSON,
            isCore = isCore,
            span = profile?.span.orEmpty(),
        )
    }

    private fun toGraphEdge(
        repo: AtlasRepository,
        rel: PersonRelation,
        eventById: Map<String, LandmarkEvent>,
    ): GraphEdge {
        val explicitEv = rel.anchorEventId?.let { eventById[it] }
        val fallbackEv = explicitEv ?: repo.sharedEvents(rel.fromKey, rel.toKey).firstOrNull()
        val fromName = repo.findPerson(rel.fromKey)?.zh ?: rel.fromZh
        val toName = repo.findPerson(rel.toKey)?.zh ?: rel.toZh
        val note = if (rel.id.startsWith("derived_")) {
            "${fromName}与${toName}同历「${shortTitle(fallbackEv?.zh ?: rel.noteZh)}」。"
        } else {
            rel.noteZh
        }
        return GraphEdge(
            id = rel.id,
            fromKey = repo.findPerson(rel.fromKey)?.key ?: rel.fromKey,
            toKey = repo.findPerson(rel.toKey)?.key ?: rel.toKey,
            type = rel.type,
            label = rel.labelZh,
            note = note,
            isDerived = rel.id.startsWith("derived_"),
            eventId = fallbackEv?.id,
            eventYear = fallbackEv?.year,
            eventTitle = fallbackEv?.let { shortTitle(it.zh) },
            fromYear = rel.fromYear,
            toYear = rel.toYear,
            evidenceKind = rel.evidenceKind,
        )
    }

    private fun assembleModel(
        repo: AtlasRepository,
        focus: GraphFocus,
        title: String,
        subtitle: String,
        nodes: List<GraphNode>,
        edges: List<GraphEdge>,
        allEvents: List<LandmarkEvent>,
        eventById: Map<String, LandmarkEvent>,
        extraIntersection: StoryIntersection? = null,
    ): RelationGraphModel {
        val personKeys = nodes.filter { it.kind == GraphNodeKind.PERSON }.map { it.key }
        val personSet = personKeys.map { it.lowercase() }.toSet()

        val edgeEvents = edges.mapNotNull { e -> e.eventId?.let { eventById[it] } }
        val coEvents = allEvents.filter { ev -> ev.persons.count { it.lowercase() in personSet } >= 2 }
        val intersectionMap = linkedMapOf<String, StoryIntersection>()
        extraIntersection?.let { intersectionMap[it.eventId] = it }
        (edgeEvents + coEvents).distinctBy { it.id }.forEach { ev ->
            val involved = ev.persons.filter { it.lowercase() in personSet }.ifEmpty {
                edges.filter { it.eventId == ev.id }
                    .flatMap { listOf(it.fromKey, it.toKey) }
                    .filter { it.lowercase() in personSet }
                    .distinct()
            }
            if (involved.isNotEmpty()) {
                intersectionMap[ev.id] = StoryIntersection(
                    eventId = ev.id,
                    year = ev.year,
                    title = shortTitle(ev.zh),
                    site = ev.site,
                    personKeys = involved,
                )
            }
        }
        val intersections = intersectionMap.values.sortedBy { it.year }.take(6)

        val allYears = buildList {
            nodes.forEach { if (it.span.size >= 2) { add(it.span[0]); add(it.span[1]) } }
            intersections.forEach { add(it.year) }
        }
        val yearRange = if (allYears.isEmpty()) 0..0 else (allYears.min()..allYears.max())

        val segments = buildSummarySegments(repo, title, nodes, edges, intersections)
        return RelationGraphModel(
            focus = focus,
            title = title,
            subtitle = subtitle,
            nodes = nodes,
            edges = edges,
            intersections = intersections,
            yearRange = yearRange,
            summarySegments = segments,
        )
    }

    private fun buildSummarySegments(
        repo: AtlasRepository,
        title: String,
        nodes: List<GraphNode>,
        edges: List<GraphEdge>,
        intersections: List<StoryIntersection>,
    ): List<RichSegment> {
        val personNodes = nodes.filter { it.kind == GraphNodeKind.PERSON }
        if (personNodes.isEmpty()) return emptyList()
        val segs = mutableListOf<RichSegment>()
        segs += RichSegment.Plain("围绕「$title」串起 ")
        personNodes.take(4).forEachIndexed { idx, p ->
            if (idx > 0) segs += RichSegment.Plain("、")
            segs += RichSegment.PersonLink(p.key, p.label)
        }
        if (personNodes.size > 4) segs += RichSegment.Plain(" 等 ${personNodes.size} 人")
        val primaryEdge = edges.firstOrNull { !it.isDerived } ?: edges.firstOrNull()
        if (primaryEdge != null) {
            val fromLabel = nodes.firstOrNull { it.key == primaryEdge.fromKey }?.label ?: primaryEdge.fromKey
            val toLabel = nodes.firstOrNull { it.key == primaryEdge.toKey }?.label ?: primaryEdge.toKey
            segs += RichSegment.Plain("；其中 ")
            if (!primaryEdge.fromKey.startsWith("__")) segs += RichSegment.PersonLink(primaryEdge.fromKey, fromLabel)
            else segs += RichSegment.Plain(fromLabel)
            segs += RichSegment.Plain(" 与 ")
            if (!primaryEdge.toKey.startsWith("__")) segs += RichSegment.PersonLink(primaryEdge.toKey, toLabel)
            else segs += RichSegment.Plain(toLabel)
            segs += RichSegment.Plain(" 因「${primaryEdge.label}」相连")
        }
        if (intersections.isNotEmpty()) {
            segs += RichSegment.Plain("，关键交汇于 ")
            intersections.take(3).forEachIndexed { idx, hub ->
                if (idx > 0) segs += RichSegment.Plain("、")
                segs += RichSegment.EventLink(hub.eventId, "${hub.title}（${fmtYearShort(hub.year)}）", hub.year)
            }
        }
        segs += RichSegment.Plain("。")
        return segs
    }

    private fun pairKey(a: String, b: String): String {
        val x = a.lowercase()
        val y = b.lowercase()
        return if (x <= y) "$x|$y" else "$y|$x"
    }

    private fun shortTitle(raw: String): String {
        val head = raw.substringBefore("：").substringBefore("，").substringBefore("。").trim()
        return if (head.length <= 16) head else head.take(15) + "…"
    }

    private fun fmtYearShort(year: Int): String = if (year < 0) "前${-year}" else "$year"
}
