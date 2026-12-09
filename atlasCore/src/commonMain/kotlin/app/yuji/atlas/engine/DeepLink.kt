package app.yuji.atlas.engine

/**
 * 上游深链协议解析：?year=1079&place=黄州,惠州 或 ?year=1079,1080&place=湖州,黄州
 * 支持单点、多点、多年份（与上游 ?year=&place= 一致）。纯逻辑可单测。
 * 多人并看：?persons=libai,dufu,gaoshi 走第二条分支，与 year/place 协议并存。
 */
data class DeepLinkTarget(
    val years: List<Int>,
    val places: List<String>,
    val persons: List<String> = emptyList(),
    /** 事件行迹（点事溯局）key：?event=qintongyi / chuhan / anshi / jingkang / changzheng / taiping / jingnan / chibi。 */
    val eventKey: String? = null,
    /** 单人深链 ?person=sushi；网页端同一参数也可带逗号多人，解析时归入 persons。 */
    val personKey: String? = null,
    /**
     * 坐标探询 ?probe=经度,纬度（可带 ?year=）。落在地图上就是「此处是什么」那张长按卡。
     * 独立成一条协议是因为长按本身没法用链接表达：卡上的东西（归属 / 近处城邑 / 大事 /
     * 历代期）都只取决于这个点，把它写进链接，才有机会被脚本化截图比对。
     */
    val probeLon: Double? = null,
    val probeLat: Double? = null,
    /**
     * 关隘 ?pass=hangu（批次 H9）。关隘卡本身不看年份，但**地图**要看：这张卡最要紧的一句话
     * 是「它在哪、扼住什么」，落在一个这关还不存在的年份上，卡片在讲一座地图上没有的关。
     * 所以落点用关隘自己的 focusYear，链接里不带 year——带上了反而暗示「换个年份这卡会变」。
     */
    val passKey: String? = null,
    /**
     * 政权档案 ?polity=shu_state（批次 H12）。与 ?pass= 同一条纪律：只认 ASCII key。
     * 政权卡不看年份，落点用 (from + to) / 2（见 [app.yuji.atlas.ui.AppState.polityFocusYear]）。
     */
    val polityKey: String? = null,
) {
    val isMulti: Boolean get() = persons.size >= 2 && persons.all { it.isNotBlank() }
    val isEvent: Boolean get() = !eventKey.isNullOrBlank()
    val isPerson: Boolean get() = !personKey.isNullOrBlank()
    val isProbe: Boolean get() = probeLon != null && probeLat != null
    val isPass: Boolean get() = !passKey.isNullOrBlank()
    val isPolity: Boolean get() = !polityKey.isNullOrBlank()
    val isValid: Boolean get() = isEvent || isPerson || isMulti || isProbe || isPass || isPolity ||
        (years.isNotEmpty() && places.isNotEmpty() && years.size == places.size)
}

object DeepLinkParser {
    /** 解析完整 URL 或查询串，失败返回 null（不抛异常——外部输入不可信）。 */
    fun parse(input: String): DeepLinkTarget? {
        val q = input.substringAfter('?', input).substringBefore('#')
        if (q.isBlank()) return null
        val params = q.split('&').mapNotNull { part ->
            val k = part.substringBefore('=', "")
            val v = part.substringAfter('=', "")
            if (k.isBlank() || v.isBlank()) null else decode(k) to decode(v)
        }.toMap()
        // 事件行迹：?event= 与人物/年份协议互斥，优先解析（与网页端 ?event= 对齐）
        params["event"]?.trim()?.takeIf { it.isNotEmpty() }?.let { ev ->
            return DeepLinkTarget(emptyList(), emptyList(), emptyList(), ev)
        }
        val persons = (params["persons"] ?: params["person"])
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: emptyList()
        if (persons.size >= 2) return DeepLinkTarget(emptyList(), emptyList(), persons)
        if (persons.size == 1) return DeepLinkTarget(emptyList(), emptyList(), emptyList(), personKey = persons[0])

        // 关隘 ?pass=<key>：与坐标探询同一条纪律——认不出就判无效，不猜「大概是这座关」。
        // key 只认 ASCII（hangu / wusheng…），写成中文名（?pass=函谷关）判无效：那是**名字**，
        // 名字会重（潼关/潼关道）、也会改，key 才是这张卡的身份。
        params["pass"]?.trim()?.takeIf { it.isNotEmpty() }?.let { k ->
            // 单值：见到逗号就当无效（那是 place/years/persons 的写法，漏到这里说明链接是拼错的），
            // 不取第一个——取第一个等于替用户猜他想看哪座关。
            if (k.any { it.code !in 33..126 } || ',' in k) return null
            return DeepLinkTarget(emptyList(), emptyList(), passKey = k)
        }

        // 政权档案 ?polity=<key>（批次 H12）。与 ?pass= 同一条纪律：只认 ASCII key、
        // 见到逗号判无效；认不出就判无效，不猜「大概是这个政权」。
        params["polity"]?.trim()?.takeIf { it.isNotEmpty() }?.let { k ->
            if (k.any { it.code !in 33..126 } || ',' in k) return null
            return DeepLinkTarget(emptyList(), emptyList(), polityKey = k)
        }

        // 坐标探询：?probe=经度,纬度[&year=]。
        // 越界的坐标直接判无效（不夹到边界、不猜意图）——把用户送到格陵兰岛再报「此处不在疆域内」
        // 比明确说「链接不认识」更糟；多一个数、少一个数、写成地名（?probe=长安）同样判无效，
        // 因为「近似猜一个点」和「答错一处地方」在界面上长得一模一样。
        params["probe"]?.let { raw ->
            val parts = raw.split(',').map { it.trim() }
            val lon = parts.getOrNull(0)?.toDoubleOrNull()
            val lat = parts.getOrNull(1)?.toDoubleOrNull()
            if (parts.size == 2 && lon != null && lat != null &&
                lon.isFinite() && lat.isFinite() &&
                lon >= -180.0 && lon <= 180.0 && lat >= -90.0 && lat <= 90.0
            ) {
                val year = params["year"]?.substringBefore(',')?.trim()?.toIntOrNull()
                return DeepLinkTarget(
                    years = if (year == null) emptyList() else listOf(year),
                    places = emptyList(),
                    probeLon = lon,
                    probeLat = lat,
                )
            }
            return null
        }

        val years = (params["year"] ?: return null).split(',').mapNotNull { it.trim().toIntOrNull() }
        val places = (params["place"] ?: return null).split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (years.isEmpty() || places.isEmpty() || years.size != places.size) return null
        return DeepLinkTarget(years, places)
    }

    /** 生成可分享的深链（应用内协议）。 */
    fun build(years: List<Int>, places: List<String>): String =
        "yuji://atlas?year=${years.joinToString(",")}&place=${places.joinToString(",")}"

    /** 多人并看深链：保留人 key 而非中文名，与 PERSON_PROFILES.key 对齐。 */
    fun buildMulti(persons: List<String>): String =
        "yuji://atlas?persons=${persons.joinToString(",")}"

    /** 事件行迹深链：保留故事 key（qintongyi/chuhan/anshi/jingkang/changzheng）。 */
    fun buildEvent(key: String): String = "yuji://atlas?event=${key.trim()}"

    /** 单人行迹深链：网页端 ?person=sushi 同协议。 */
    fun buildPerson(key: String): String = "yuji://atlas?person=${key.trim()}"

    /** 关隘深链：落点由关隘自己的 focusYear 决定（见 [DeepLinkTarget.passKey]）。 */
    fun buildPass(key: String): String = "yuji://atlas?pass=${key.trim()}"

    /** 政权档案深链（批次 H12）：落点由 (from + to) / 2 决定。 */
    fun buildPolity(key: String): String = "yuji://atlas?polity=${key.trim()}"

    /** 坐标探询深链：与长按卡同一张卡，可带年份。 */
    fun buildProbe(lon: Double, lat: Double, year: Int? = null): String = buildString {
        append("yuji://atlas?probe=")
        append(fmt(lon)).append(',').append(fmt(lat))
        if (year != null) append("&year=").append(year)
    }

    // 两位小数足够（地图上一个像素约 0.01°），且避免 108.90000000000001 这类尾巴进链接。
    private fun fmt(v: Double): String {
        val scaled = kotlin.math.round(v * 100.0).toLong()
        val sign = if (scaled < 0) "-" else ""
        val abs = kotlin.math.abs(scaled)
        val int = abs / 100
        val frac = (abs % 100).toInt()
        return "$sign$int.${if (frac < 10) "0$frac" else "$frac"}"
    }

    // review P1-2：%XX 逐字节 toChar 会把 UTF-8 中文（如 %E8%93%9D=蓝）解成 3 个乱码字符。
    // 正确做法：收集连续的 %XX 为 ByteArray，按 UTF-8 整体解码。
    private fun decode(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            when {
                s[i] == '+' -> { out.append(' '); i++ }
                s[i] == '%' && i + 2 < s.length -> {
                    val bytes = mutableListOf<Byte>()
                    while (i < s.length && s[i] == '%' && i + 2 < s.length) {
                        val hex = s.substring(i + 1, i + 3)
                        if (hex[0] == '+' || hex[0] == '-') break
                        val v = hex.toIntOrNull(16)
                        if (v == null) break
                        bytes.add(v.toByte())
                        i += 3
                    }
                    if (bytes.isEmpty()) { out.append(s[i]); i++ }
                    else out.append(bytes.toByteArray().decodeToString())
                }
                else -> { out.append(s[i]); i++ }
            }
        }
        return out.toString()
    }
}
