package app.yuji.atlas.data

import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.engine.GeoMath
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.MilestoneSource
import app.yuji.atlas.model.PlaceGazetteer
import app.yuji.atlas.model.PolityProfile

/**
 * [AtlasRepository] 的查询、搜索与溯源实现。
 * 保持对外 API 仍在 [AtlasRepository] 上，将实现逻辑从核心加载/缓存代码中剥离。
 */

internal fun AtlasRepository.packForEventImpl(eventId: String): PackManifest? {
    val inBase = loadedLore?.events?.any { it.id == eventId } == true
    var winner: PackManifest? = null
    for (pack in loadedPackEvents) {
        if (pack.events.none { it.id == eventId }) continue
        when (pack.manifest.merge) {
            MergeMode.OVERLAY -> if (!inBase && winner == null) winner = pack.manifest
            MergeMode.OVERRIDE, MergeMode.REPLACE -> winner = pack.manifest
        }
    }
    return winner
}

internal fun AtlasRepository.packForPersonImpl(personKey: String): PackManifest? {
    val keyLower = personKey.trim().lowercase()
    val inBase = loadedLore?.persons?.any { it.key.lowercase() == keyLower } == true
    var winner: PackManifest? = null
    for (pack in loadedPackPersons.sortedBy { it.manifest.priority }) {
        if (pack.persons.none { it.key.lowercase() == keyLower }) continue
        when (pack.manifest.merge) {
            MergeMode.OVERLAY -> if (!inBase && winner == null) winner = pack.manifest
            MergeMode.OVERRIDE, MergeMode.REPLACE -> winner = pack.manifest
        }
    }
    return winner
}

internal fun AtlasRepository.packForSourceImpl(eventId: String): PackManifest? {
    val ordered = loadedPackSources.sortedBy { it.manifest.priority }
    val replace = ordered.lastOrNull { it.manifest.merge == MergeMode.REPLACE }
    if (replace != null) {
        return if (replace.sources.any { it.eventId == eventId && it.sources.isNotEmpty() }) replace.manifest else null
    }
    val hasBase = !loadedEventSources[eventId].isNullOrEmpty()
    var winner: PackManifest? = null
    for (pack in ordered) {
        val hasRec = pack.sources.any { it.eventId == eventId && it.sources.isNotEmpty() }
        if (!hasRec) continue
        if (pack.manifest.merge == MergeMode.OVERLAY) {
            if (!hasBase && winner == null) winner = pack.manifest
        } else {
            winner = pack.manifest
        }
    }
    return winner
}

internal fun AtlasRepository.politiesForImpl(dynastyKey: String): List<PolityProfile> {
    val events = allEvents().filter { it.dynastyKey == dynastyKey }
    if (events.isEmpty()) return emptyList()
    val lo = events.minOf { it.year }
    val hi = events.maxOf { it.year }
    return allPolitiesInternal()
        .filter { it.from <= hi && it.to >= lo }
        .sortedBy { it.from }
}

internal fun AtlasRepository.eventsByDynastyImpl(): Map<String, List<LandmarkEvent>> {
    val out = LinkedHashMap<String, MutableList<LandmarkEvent>>()
    for (e in allEvents()) {
        out.getOrPut(e.dynastyKey) { mutableListOf() }.add(e)
    }
    return out.mapValues { (_, v) -> v.sortedBy { it.year } }
}

internal fun AtlasRepository.searchAllImpl(query: String, limitPerGroup: Int): SearchResults {
    val q = query.trim()
    if (q.isBlank()) return SearchResults(query = query)
    val l = loadedLore ?: return SearchResults(query = query)
    val lower = q.lowercase()

    val mergedCities = allCitiesInternal()
    val cityHits = ArrayList<CityHit>()
    resolveCityName(q)?.let { m ->
        if (mergedCities.any { it.modern == m }) cityHits.add(CityHit(m, modernAliasOf(q)))
    }
    for (c in mergedCities) {
        if (cityHits.size >= limitPerGroup) break
        if (cityHits.any { it.modern == c.modern }) continue
        if (c.modern.startsWith(q) || (c.tagZh.isNotBlank() && c.tagZh.contains(q))) {
            cityHits.add(CityHit(c.modern, null))
        }
    }

    val places = l.gazetteer.filter { g ->
        g.name.contains(q) || g.modern.contains(q) ||
            g.aliases.any { it.contains(q, ignoreCase = true) }
    }.take(limitPerGroup)

    val persons = allPersonsInternal().filter { p ->
        !p.isStory && (
            p.zh.contains(q, ignoreCase = true) ||
                p.en.contains(q, ignoreCase = true) ||
                p.aliases.any { it.contains(q, ignoreCase = true) }
            )
    }.take(limitPerGroup)

    val yearQ = lower.removePrefix("公元").toIntOrNull()
    val events = allEvents().filter { e ->
        e.zh.contains(q) || e.site.contains(q) || (yearQ != null && e.year == yearQ)
    }.sortedBy { it.year }.take(limitPerGroup)

    // 成语/典故：中文名、拼音（「weiwei jiuzhao」「wei2 wei4」都能中）、释义三路。
    // 拼音存在两个用途：中文输入法打不出来时能用拼音找；也让「围魏救赵」这类
    // 只在扩展包里的条目能被手机端键盘直接命中。
    fun normalizePinyin(raw: String): String =
        raw.lowercase().filter { it.isLetter() || it in 'a'..'z' }
    val idiomPinyinQ = normalizePinyin(q)
    val idioms = idioms().filter { i ->
        i.idiomZh.contains(q) ||
            (idiomPinyinQ.isNotEmpty() && normalizePinyin(i.pinyin).contains(idiomPinyinQ)) ||
            i.meaningZh.contains(q)
    }.take(limitPerGroup)

    return SearchResults(
        query = query,
        cities = cityHits,
        places = places,
        persons = persons,
        events = events,
        idioms = idioms,
    )
}

internal fun AtlasRepository.eventsForCityImpl(modern: String): List<LandmarkEvent> {
    val trimmed = modern.trim()
    val q = trimmed.lowercase()
    val eventsPool = allEvents()
    val gazetteer = requireLoreInternal().gazetteer
    val city = gazetteer.firstOrNull { g -> g.modern == trimmed || g.name == trimmed }
    val keywords = (listOfNotNull(city?.name) + (city?.aliases ?: emptyList()) + listOf(trimmed))
        .map { it.lowercase() }
        .distinct()
    val center = city?.coord ?: cities().firstOrNull { it.modern == trimmed }?.coord

    val directBase = loadedCityIndex[q].orEmpty()
    if (directBase.isNotEmpty() && loadedPackEvents.isEmpty()) return directBase

    val directAll = eventsPool.filter { it.site.lowercase() == q }
    if (directAll.isNotEmpty()) {
        if (loadedPackEvents.isEmpty()) return directAll
        val extraPackIds = loadedPackEvents.asSequence().flatMap { it.events.asSequence() }.map { it.id }.toSet()
        val packAliasHits = eventsPool.filter { e ->
            e.id in extraPackIds && (
                keywords.any { kw -> e.site.lowercase().contains(kw) } ||
                    (center != null && center.size >= 2 && e.coord.size >= 2 &&
                        GeoMath.haversineKm(center, e.coord) <= 50.0)
                )
        }
        return (directAll + packAliasHits).distinctBy { it.id }.sortedBy { it.year }
    }
    val byAlias = eventsPool.filter { e -> keywords.any { kw -> e.site.lowercase().contains(kw) } }
    if (byAlias.isNotEmpty()) return byAlias.sortedBy { it.year }
    if (center != null && center.size >= 2) {
        return eventsPool.filter { e ->
            e.coord.size >= 2 && GeoMath.haversineKm(center, e.coord) <= 50.0
        }.sortedBy { it.year }
    }
    return emptyList()
}

internal fun AtlasRepository.findPlaceImpl(query: String): PlaceGazetteer? {
    val q = query.trim()
    if (q.isBlank()) return null
    val gaz = requireLoreInternal().gazetteer
    val city = resolveCityName(q)
    if (city != null) {
        gaz.firstOrNull { g ->
            PlaceNames.stripAdmin(g.modern) == city || g.name == city
        }?.let { return it }
        gaz.firstOrNull { g ->
            resolveCityName(g.name) == city || g.aliases.any { resolveCityName(it) == city }
        }?.let { return it }
    }
    return gaz.firstOrNull { g ->
        g.name == q || g.modern == q ||
            g.aliases.any { it.equals(q, ignoreCase = true) }
    }
}

internal fun AtlasRepository.sourcesForImpl(eventId: String): List<MilestoneSource> {
    val ordered = loadedPackSources.sortedBy { it.manifest.priority }
    val replace = ordered.lastOrNull { it.manifest.merge == MergeMode.REPLACE }
    if (replace != null) {
        return replace.sources.firstOrNull { it.eventId == eventId }?.sources ?: emptyList()
    }
    var acc = loadedEventSources[eventId] ?: emptyList()
    for (pack in ordered) {
        val rec = pack.sources.firstOrNull { it.eventId == eventId } ?: continue
        acc = if (pack.manifest.merge == MergeMode.OVERLAY && acc.isNotEmpty()) acc else rec.sources
    }
    return acc
}

internal fun AtlasRepository.sourcedEventCountImpl(): Int {
    val ordered = loadedPackSources.sortedBy { it.manifest.priority }
    val replace = ordered.lastOrNull { it.manifest.merge == MergeMode.REPLACE }
    if (replace != null) {
        return replace.sources.asSequence().filter { it.sources.isNotEmpty() }.map { it.eventId }.toSet().size
    }
    val ids = loadedEventSources.filterValues { it.isNotEmpty() }.keys.toMutableSet()
    for (pack in ordered) {
        for (rec in pack.sources) {
            if (rec.sources.isNotEmpty()) ids += rec.eventId
            else if (pack.manifest.merge == MergeMode.OVERRIDE) ids -= rec.eventId
        }
    }
    return ids.size
}
