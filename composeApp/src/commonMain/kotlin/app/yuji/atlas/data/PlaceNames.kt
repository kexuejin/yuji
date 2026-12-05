package app.yuji.atlas.data

import app.yuji.atlas.model.Lore

/** 一条「古名/别名 → 城池现代名」的映射来源。界面据此决定要不要写「（今 X）」。 */
enum class AliasVia { PAREN, GAZETTEER, HAND }

data class AliasEntry(val alias: String, val modern: String, val via: AliasVia)

/**
 * 地名归一（批次 H12）。
 *
 * 为什么需要这个类：`findPlace` 原来要求 `g.name == q || g.modern == q || aliases 精确等于`，
 * 而 gazetteer 的 `modern` 带省名（`河南洛阳`）、城池表是裸名（`洛阳`）——两条路都对不上。
 * 实测 87 座城池只有 7 座搜得到，输「洛阳 / 长安 / 西安 / 南京 / 成都 / 杭州 / 广州 / 开封」
 * 一律「未找到」。更糟的是 gazetteer 里**根本没有「长安」**（只有 `香积寺（陕西西安长安区）`），
 * 而「长安」是事件 site 的第一名（28 条）。
 *
 * 别名不写死：数据里本来就有 353 个「X（Y）」形态的括号对（事件 site 与政权 seatZh），
 * 从里面推导，再补一张 9 条的手写表覆盖推不出来的高频词（长安/建康/大都/临安府…）。
 *
 * 纯逻辑、零 Android 依赖，可单测。
 */
class PlaceNames private constructor(
    private val cities: List<String>,
    private val aliases: Map<String, AliasEntry>,
) {
    companion object {
        /**
         * 数据里推不出来、但频率最高的 9 条（实测前 30 名 site 里只有这 9 个无法推导）。
         * 改动必须同步 `PlaceNamesTest`：这张表是「漏配」与「误配」之间唯一的挡板。
         */
        private val HAND_ALIASES: Map<String, String> = mapOf(
            "长安" to "西安", "大兴" to "西安", "西京" to "西安",
            "大都" to "北京", "蓟城" to "北京", "范阳" to "北京",
            "建康" to "南京", "金陵" to "南京", "建业" to "南京",
            "江宁" to "南京", "天京" to "南京",
            "临安" to "杭州", "临安府" to "杭州",
            "东京开封府" to "开封", "东京开封" to "开封", "汴梁" to "开封",
        )

        /** 行政后缀，长的在前（「广西壮族自治区」必须先于「自治区」被吃掉）。 */
        private val ADMIN_SUFFIXES = listOf(
            "维吾尔自治区", "回族自治区", "壮族自治区", "特别行政区",
            "自治区", "自治州", "省", "市", "县", "区",
        )

        /**
         * 省级前缀。数据里 gazetteer 的 `modern` 一律带省名（`河南洛阳`、`陕西西安`、
         * `广东湛江雷州`），而城池表是裸名——只剥后缀永远对不上，因为「陕西西安」结尾
         * 既不是「省」也不是「市」。
         *
         * 只认这两字的省名/自治区简称，且必须**整段前缀**匹配：不这么限制的话，
         * 「日照」会被当成「日」开头、城市互相吞掉。
         */
        private val PROVINCES = listOf(
            "黑龙江", "内蒙古", "维吾尔", "宁夏", "西藏", "广西", "新疆", "青海",
            "甘肃", "云南", "四川", "贵州", "辽宁", "吉林", "山西", "山东", "河北",
            "陕西", "河南", "湖北", "湖南", "安徽", "江苏", "江西", "浙江", "福建",
            "广东", "海南", "台湾",
        )

        private val PAREN = Regex("[（(]([^（）()]+)[)）]")

        fun build(lore: Lore, cities: List<String>): PlaceNames {
            val citySet = cities.toSet()
            val out = mutableMapOf<String, AliasEntry>()

            fun put(alias: String, modern: String, via: AliasVia) {
                val a = alias.trim()
                if (a.isBlank() || a in citySet) return
                // 先到先得：PAREN 的语料最干净，HAND 最后。
                if (out[a]?.via == AliasVia.HAND) return
                out[a] = AliasEntry(a, modern, via)
            }

            // 1) 事件 site 与政权 seatZh 里的「X（Y）」
            val texts = lore.events.map { it.site } + lore.polities.map { it.seatZh }
            for (text in texts) {
                for (m in PAREN.findAll(text)) {
                    val a = m.groupValues[1].trim()
                    val b = stripAdmin(a)
                    if (b in citySet) put(a, b, AliasVia.PAREN)
                }
            }

            // 2) gazetteer 的 name + aliases → 其 modern 归一后落在哪座城
            for (g in lore.gazetteer) {
                val target = cityFor(stripAdmin(g.modern), cities) ?: continue
                put(g.name, target, AliasVia.GAZETTEER)
                g.aliases.forEach { put(it, target, AliasVia.GAZETTEER) }
            }

            // 3) 手写兜底
            for ((alias, modern) in HAND_ALIASES) {
                if (modern !in citySet) continue
                put(alias, modern, AliasVia.HAND)
            }

            return PlaceNames(cities, out)
        }

        /**
         * 去行政前后缀：「陕西西安」→「西安」，「江苏省南京市」→「南京」，
         * 「广西壮族自治区」→「广西」。认不出就原样返回（不猜）。
         *
         * 先后缀再前缀、且**两件事都做**：真实数据里两种写法都有
         * （gazetteer 是 `河南洛阳`，城市名的完整写法是 `江苏省南京市`）。
         */
        internal fun stripAdmin(s: String): String {
            var t = s.trim()
            var changed = true
            while (changed) {
                changed = false
                for (suf in ADMIN_SUFFIXES) {
                    if (t.length > suf.length && t.endsWith(suf)) {
                        t = t.dropLast(suf.length).trim()
                        changed = true
                        break
                    }
                }
            }
            // 省前缀（含「省」的写法先试，否则「江苏省」会只被吃掉「省」）
            for (p in PROVINCES) {
                val withSuffix = p + "省"
                if (t.length > withSuffix.length && t.startsWith(withSuffix)) {
                    return t.removePrefix(withSuffix).trim()
                }
                if (t.length > p.length && t.startsWith(p)) {
                    return t.removePrefix(p).trim()
                }
            }
            return t
        }

        /**
         * 把一个（已去后缀的）地点名映到城池。
         *
         * **只允许前缀匹配**是有意的：任意子串会把「广州」命到 `雷州（广东湛江雷州）`
         * （gazetteer 的 modern 里含「广州」二字），把「长安」命到 `香积寺（陕西西安长安区）`。
         * 宁可漏（搜不到），不可错（开到别人的城）。
         */
        private fun cityFor(name: String, cities: List<String>): String? {
            // 单字不做前缀匹配：输入「西」时把 87 座城里所有「西」开头的都列出来没有意义，
            // 而归一到「西安」更是猜——一个字不构成地名。
            if (name.length < 2) return null
            if (name in cities) return name
            // `name` 可能还带省名前缀（gazetteer 的 modern 就是那样），先归一一次
            val bare = stripAdmin(name)
            if (bare in cities) return bare
            return cities.firstOrNull { it.startsWith(bare) }
        }
    }

    fun size(): Int = aliases.size

    /** 是不是一座城（87 个现代城池名之一，去行政后缀后比较）。 */
    fun isCity(q: String): Boolean = stripAdmin(q) in cities

    /**
     * 归一化：输入任何形态，返回最可能对应的城池现代名；认不出就 null。
     *
     * 顺序是严格 → 宽松，命中即返回（见设计 §4.1）。第 5 步只做前缀，理由见 [cityFor]。
     */
    fun toCity(q: String): String? {
        val raw = q.trim()
        if (raw.isBlank()) return null
        // 1) 原样就是城
        if (raw in cities) return raw
        // 2) 去行政后缀后是城（「河南洛阳」→「洛阳」、「陕西西安」→「西安」）
        val stripped = stripAdmin(raw)
        if (stripped in cities) return stripped
        // 3) 别名表
        aliases[raw]?.let { return it.modern }
        aliases[stripped]?.let { return it.modern }
        // 4) 去掉第一个括号及其后内容再试（「洛阳（河南）」→「洛阳」）
        val base = raw.substringBefore('（').substringBefore('(').trim()
        if (base.isNotEmpty() && base != raw) {
            if (base in cities) return base
            if (stripAdmin(base) in cities) return stripAdmin(base)
            aliases[base]?.let { return it.modern }
        }
        // 5) 前缀匹配（只前缀，不做任意子串）
        cityFor(stripped, cities)?.let { return it }
        cityFor(base, cities)?.let { return it }
        return null
    }

    /** 界面用：搜「长安」时给出「西安」，用于写「长安（今西安）」。自己就是城时返回 null。 */
    fun modernOf(q: String): String? {
        val city = toCity(q) ?: return null
        return if (stripAdmin(q.trim()) == city) null else city
    }
}
