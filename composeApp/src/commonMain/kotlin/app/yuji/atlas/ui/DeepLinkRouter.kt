package app.yuji.atlas.ui

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.map.MapLongPress

/**
 * 深链路由分发器：将 `yuji://atlas?...` 解析并映射到 [AppState] 的具体导航动作，
 * 避免在 [AppState] 主类中堆积协议分发分支。
 */
internal object DeepLinkRouter {
    fun apply(state: AppState, uri: String): Boolean {
        val repo = state.repo
        val t = DeepLinkParser.parse(uri)
        if (t == null || !t.isValid) {
            state.deepLinkNotice = "链接无法识别：请检查是否为 yuji://atlas?year=…&place=…、" +
                "?persons=甲,乙、?event=qintongyi、?pass=hangu 或 ?probe=经度,纬度"
            return false
        }
        t.personKey?.takeIf { t.isPerson }?.let { key ->
            state.clearDetail()
            if (!state.openPerson(key)) {
                state.deepLinkNotice = "人物不存在：$key"
                return false
            }
            state.deepLinkNotice = "人物行迹：${repo.findPerson(key)?.zh ?: key}"
            return true
        }
        t.eventKey?.takeIf { t.isEvent }?.let { key ->
            state.screen = AtlasScreen.Chronicle
            state.clearDetail()
            if (!state.openEventStory(key)) {
                state.deepLinkNotice = "事件行迹不存在：$key（可用 ${repo.stories().joinToString(" / ") { it.key }}）"
                return false
            }
            state.deepLinkNotice = "事件行迹：${state.eventJourney.story()?.zh ?: key} · ${state.eventJourney.size()} 站"
            return true
        }
        if (t.isMulti) {
            val resolved = t.persons.map { repo.findPerson(it)?.key ?: it }.distinct()
            state.setMultiPersonsForDeepLink(resolved)
            if (!state.startMultiJourney()) {
                state.deepLinkNotice = "并看失败：至少需要 2 人，且每人都要有行迹或史料事件"
                return false
            }
            state.screen = AtlasScreen.Chronicle
            state.clearDetail()
            state.openMultiJourney()
            state.deepLinkNotice = "多人并看：${state.multiJourney.tracks().joinToString(" × ") { it.nameZh }}" +
                " · 同途 ${state.multiJourney.sharedCount()} 站"
            return true
        }
        t.passKey?.takeIf { t.isPass }?.let { key ->
            val pass = repo.passes().firstOrNull { it.key == key }
            if (pass == null) {
                state.deepLinkNotice = "关隘不存在：$key"
                return false
            }
            state.screen = AtlasScreen.Chronicle
            state.clearDetail()
            state.timeline.seek(pass.focusYear)
            state.openDetail(Sheet.PassDetail(key))
            state.deepLinkNotice = null
            return true
        }
        t.polityKey?.takeIf { t.isPolity }?.let { key ->
            val polity = repo.polities().firstOrNull { it.key == key }
            if (polity == null) {
                state.deepLinkNotice = "政权档案不存在：$key"
                return false
            }
            state.screen = AtlasScreen.Chronicle
            state.clearDetail()
            state.polityFocusYear(key)?.let { state.timeline.seek(it) }
            state.openDetail(Sheet.Polity(key))
            state.deepLinkNotice = null
            return true
        }
        val probeLon = t.probeLon
        val probeLat = t.probeLat
        if (t.isProbe && probeLon != null && probeLat != null) {
            t.years.firstOrNull()?.let { state.timeline.seek(it) }
            state.screen = AtlasScreen.Chronicle
            state.clearDetail()
            state.pendingProbe = MapLongPress(
                x = 0f, y = 0f, marker = null,
                lon = probeLon, lat = probeLat,
                openEra = true,
            )
            state.deepLinkNotice = null
            return true
        }
        state.timeline.seek(t.years.first())
        state.screen = AtlasScreen.Chronicle
        state.clearDetail()
        val place = t.places.first()
        val target = resolvePlaceTarget(repo, place)
        state.openDetail(Sheet.City(target))
        state.deepLinkNotice = if (t.years.size > 1)
            "这条链接含 ${t.years.size} 站，当前显示首站「$target」；完整行迹请在「探索」页查看。"
        else null
        return true
    }
}

/**
 * `?place=` 的落点：先把古地名归一（黄州 → 今黄冈），再匹配 cities。
 */
internal fun resolvePlaceTarget(repo: AtlasRepository, place: String): String {
    repo.resolveCityName(place)?.let { return it }
    val gaz = repo.findPlace(place)
    val city = repo.cities().firstOrNull { it.modern == place || place in it.descZh }
    return when {
        city != null -> city.modern
        gaz != null -> repo.resolveCityName(gaz.modern) ?: gaz.modern
        else -> place
    }
}
