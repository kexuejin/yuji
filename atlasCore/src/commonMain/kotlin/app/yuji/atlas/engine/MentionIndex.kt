package app.yuji.atlas.engine

import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.StrategicPass

/**
 * 正文里的「可点实体」（方向 C 原型：史书批注·图文双向高亮的运行时实现）。
 *
 * 原型稿 `docs/prototypes/relation-graph/dir-c-editorial.html` 的做法是**作者手写分段**：
 * `narrative: [{type:"text"|"person"|"event", key/id, text}]`，渲染时把 person/event 段
 * 变成可点 `<span>`。App 里的叙述正文（事件 zh / storyZh、人物小传 descZh、城池简介、
 * 政权 summaryZh）是**整段纯字符串**，没有任何标记，所以拿不到「哪几个字是实体」。
 *
 * 两条路，本文件走第一条：
 * 1. **运行时实体识别（本文件）**：用已装载的数据建词典（人物名/别名、政权名/别名、
 *    城池 modern、关隘古今名），在正文里做最长匹配 + 不重叠扫描，得到 [Mention] 列表。
 *    零数据迁移，已发布的 1200+ 条事件立刻能用；代价是可能误标（故 minLength=2，
 *    单字国号「唐/宋/明」不会命中）。
 * 2. **作者标注分段（未做，留给后续）**：协议里加 `narrativeSegments`，语义精确但要
 *    重写 1200 条正文、并且老端不认识该字段。
 *
 * 纯函数、无 Compose 依赖，便于单测与门禁。
 */
enum class MentionKind { PERSON, POLITY, CITY, PASS }

/** 词典里的一条：显示名 → 跳转目标（可选附带朝代 key，供跨朝代重名人物按上下文消歧）。 */
data class MentionEntry(
    val name: String,
    val kind: MentionKind,
    val key: String,
    val label: String = name,
    val dynastyKey: String = "",
)

/** 正文里命中的一段：`[start, end)` 半开区间，配合 `AnnotatedString` 的 `Range`。 */
data class Mention(
    val start: Int,
    val end: Int,
    val kind: MentionKind,
    val key: String,
    val label: String,
)

class MentionIndex private constructor(
    private val byFirstChar: Map<Char, List<MentionEntry>>,
    val size: Int,
) {
    /**
     * 从 [text] 的 [from] 开始找最长的实体名；没有则返回 null。
     * 长度相同时优先匹配当前朝代 [dynastyKey]（解决跨朝代同名人物如唐/明「李贤」），
     * 其次按 [kindPriority]（人物 > 政权 > 城池 > 关隘）。
     */
    private fun matchAt(text: String, from: Int, dynastyKey: String?): MentionEntry? {
        val candidates = byFirstChar[text[from]] ?: return null
        val preferredDyn = dynastyKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        var best: MentionEntry? = null
        var bestDynMatch = false
        for (entry in candidates) {
            val bestNow = best
            // candidates 已按名称长度降序排列：一旦短于当前最佳命中即可提前终止。
            if (bestNow != null && entry.name.length < bestNow.name.length) break
            val end = from + entry.name.length
            if (end > text.length) continue
            if (!text.startsWith(entry.name, from)) continue
            val dynMatch = preferredDyn != null && entry.dynastyKey.equals(preferredDyn, ignoreCase = true)
            val better = when {
                bestNow == null -> true
                entry.name.length != bestNow.name.length -> entry.name.length > bestNow.name.length
                dynMatch != bestDynMatch -> dynMatch
                else -> kindPriority(entry.kind) < kindPriority(bestNow.kind)
            }
            if (better) {
                best = entry
                bestDynMatch = dynMatch
            }
        }
        return best
    }

    /**
     * 正文 → 命中列表（从左到右贪心、最长优先、互不重叠）。
     *
     * @param dynastyKey 可选朝代上下文，命中跨朝代同名实体时优先落到同朝代人物/政权。
     */
    fun annotate(text: String, dynastyKey: String? = null): List<Mention> {
        if (text.isEmpty() || byFirstChar.isEmpty()) return emptyList()
        val out = ArrayList<Mention>(8)
        var i = 0
        while (i < text.length) {
            val hit = matchAt(text, i, dynastyKey)
            if (hit == null) {
                i++
                continue
            }
            out += Mention(i, i + hit.name.length, hit.kind, hit.key, hit.label)
            i += hit.name.length
        }
        return out
    }

    companion object {
        private fun kindPriority(kind: MentionKind): Int = when (kind) {
            MentionKind.PERSON -> 0
            MentionKind.POLITY -> 1
            MentionKind.CITY -> 2
            MentionKind.PASS -> 3
        }

        /** 单字名不参与匹配：国号「唐」「宋」、姓氏「李」在正文里会满屏误标。 */
        const val MIN_NAME_LENGTH = 2

        fun build(entries: List<MentionEntry>): MentionIndex {
            val usable = entries
                .filter { it.name.length >= MIN_NAME_LENGTH }
                // 同一 (显示名, 朝代) 只留优先级最高的一条；不同朝代同名人物（如唐/明李贤）均保留供消歧
                .sortedWith(compareBy({ kindPriority(it.kind) }, { -it.name.length }))
                .distinctBy { it.name to it.dynastyKey.lowercase() }
            val map = LinkedHashMap<Char, MutableList<MentionEntry>>()
            for (e in usable) map.getOrPut(e.name[0]) { ArrayList() } += e
            // 每个首字候选按长度降序，matchAt 提前命中长名
            for (list in map.values) list.sortByDescending { it.name.length }
            return MentionIndex(map, usable.size)
        }

        /**
         * 从仓库已装载数据建索引。只取「读者真的会点开」的四类：
         * 人物（名+别名+字）、政权（名+别名+称号）、城池（modern）、关隘（古今名）。
         *
         * 事件标题不参与：App 的事件没有短标题（zh 就是整段叙述），把 100 字正文
         * 当词条没有意义；事件之间的跳转交给人物/资源/关系图。
         */
        fun from(
            persons: List<PersonProfile>,
            polities: List<PolityProfile>,
            cities: List<CityLore>,
            passes: List<StrategicPass>,
        ): MentionIndex {
            val entries = ArrayList<MentionEntry>(persons.size * 3 + polities.size * 2 + cities.size + passes.size * 2)
            for (p in persons) {
                val dyn = p.dynastyKey
                if (p.zh.isNotBlank()) entries += MentionEntry(p.zh, MentionKind.PERSON, p.key, p.zh, dyn)
                for (alias in p.aliases) {
                    if (alias.isNotBlank()) entries += MentionEntry(alias, MentionKind.PERSON, p.key, p.zh, dyn)
                }
                if (p.courtesyZh.isNotBlank()) {
                    entries += MentionEntry(p.courtesyZh, MentionKind.PERSON, p.key, p.zh, dyn)
                }
            }
            for (polity in polities) {
                if (polity.zh.isNotBlank()) entries += MentionEntry(polity.zh, MentionKind.POLITY, polity.key, polity.zh)
                for (alias in polity.aliases) {
                    if (alias.isNotBlank()) entries += MentionEntry(alias, MentionKind.POLITY, polity.key, polity.zh)
                }
            }
            for (city in cities) {
                if (city.modern.isNotBlank()) entries += MentionEntry(city.modern, MentionKind.CITY, city.modern, city.modern)
            }
            for (pass in passes) {
                if (pass.ancientZh.isNotBlank()) entries += MentionEntry(pass.ancientZh, MentionKind.PASS, pass.key, pass.ancientZh)
                if (pass.modernZh.isNotBlank()) entries += MentionEntry(pass.modernZh, MentionKind.PASS, pass.key, pass.ancientZh)
            }
            return build(entries)
        }
    }
}
