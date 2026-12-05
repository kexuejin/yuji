package app.yuji.atlas.map

import app.yuji.atlas.data.AtlasRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 批次 E2：点地溯源的第二层——「此地历代属谁」。
 *
 * 批次 D 只能答**当期**归属，因为答案依赖当前那一年的疆域快照；跨期就得多看几片。
 * 全部 214 片有 15MB（压缩）/ 56MB（未压缩），为一次长按全扫必然 OOM；
 * 这里取 **每朝一片** 的代表年份（15 片，约 1MB 压缩、单片 250KB 未压缩，读完即丢），
 * 在后台线程顺序翻检，答「这块地换过几次主人」。
 *
 * 精度与当期溯源一致（同一套 `ProbeShapes`/`pointInRing`），差别只在「代表年份」——
 * 所以文案必须写成「唐 · 679 年」，不能让读者以为是整个唐代的结论。
 */
data class EraOwnership(
    /** 该代表快照的起始年；卡片上用它让用户知道这是哪一年的答案。 */
    val year: Int,
    val eraZh: String,
    /** 空 = 这一年此处不在已知疆域内（海上、境外、羁縻之外）。 */
    val polityZh: String?,
    val regionZh: String?,
    /**
     * 批次 G1：这一片快照**自己**覆盖到的年份（`toYear`），行文案写「唐 · 679—685」。
     *
     * 只写起始年时，读者会以为「679 年属唐」就是全部答案；补上片的止年至少说清了
     * 「这个答案是从哪一段疆域图里看出来的」。它**不是**史书断代——唐并不止于 685 年，
     * 只是我们已经没有 686 年以后的下一次翻检结果了。
     */
    val toYear: Int = year,
    /**
     * 批次 H2：这一行取自哪一片快照（片名）。
     * 同年片查询靠它复用锚片结果——拖到 679 年正好落在 `s_tang_a`，不必再读一遍同一片。
     */
    val sliceName: String = "",
)

class PolityHistory(private val repo: AtlasRepository) {

    companion object {
        /**
         * 每朝取一片：选「版图完整、政权数适中」的那片，而不是只覆盖一隅的细分片
         * （例如北宋取 1038 年而非 963 年宋初，宋初只画了中原几路）。
         * 名字写死是有意的：这些分片名由数据管线生成，变了就该在门禁里红，而不是静默少答几期。
         */
        val ANCHORS: List<Pair<String, String>> = listOf(
            "s_zhanguo_a" to "战国",
            "s_qin_a" to "秦",
            "s_xihan_a" to "西汉",
            "s_donghan" to "东汉",
            "s_sanguo" to "三国",
            "s_nanbei_d" to "南北朝",
            "s_sui" to "隋",
            "s_tang_a" to "唐",
            "s_wudai_e" to "五代",
            "s_beisong_b" to "北宋",
            "s_nansong_a" to "南宋",
            "s_yuan" to "元",
            "s_ming_a" to "明",
            "s_qing_e" to "清",
            "s_roc" to "民国",
        )
    }

    private var cachedKey: String? = null
    private var cached: List<EraOwnership> = emptyList()

    /**
     * 同年片缓存（批次 H2）：键是「片名@点」，最多留 8 条。
     * 来回拖年份时会重复落到同一片（一片常覆盖好几年），有它就只解压一次。
     * 8 条 ≈ 拖动时手指扫过的几片；再多也不是错误答案，只是要重读。
     */
    private val exactCache = LinkedHashMap<String, EraOwnership>()

    /**
     * 同一个点反复长按（例如点了「历代」再跳年份）不重翻 15 片。
     * 几何解析（ProbeShapes.of + 射线法）跑在 Default：解压虽已在 repo 内切线程，
     * 但 15 片的多边形预解析如果留在调用线程，城市沿革抽屉一开就会卡一下主线程。
     */
    suspend fun at(lon: Double, lat: Double): List<EraOwnership> {
        val key = "${(lon * 100).toInt()}:${(lat * 100).toInt()}"
        if (key == cachedKey) return cached
        val out = withContext(Dispatchers.Default) {
            val rows = ArrayList<EraOwnership>(ANCHORS.size)
            for ((name, era) in ANCHORS) {
                val meta = repo.snapshots().firstOrNull { it.name == name }
                // 单片失败不能让整张卡变成错误页：少一期就少一行，其余照答
                val features = repo.snapshotFeaturesUncached(name).getOrNull() ?: continue
                val shapes = ProbeShapes.of(features)
                rows += EraOwnership(
                    year = meta?.fromYear ?: 0,
                    eraZh = era,
                    polityZh = shapes.polityAt(lon, lat)?.first,
                    regionZh = shapes.regionAt(lon, lat),
                    toYear = meta?.toYear ?: meta?.fromYear ?: 0,
                    sliceName = name,
                )
            }
            rows
        }
        // 缓存写回调用方上下文（LaunchedEffect 的主线程）：与 atYear 同一条约定，
        // 免得两个协程在 Default 上同时改同一张表
        cachedKey = key
        cached = out
        return out
    }

    /**
     * 批次 H2：**这一年那一片**的归属（不是「最近的一片」）。
     *
     * 15 片代表年份只够回答「换过几次主人」；用户拖到 950 年问「此刻归谁」时，
     * 锚片里最近的是 679（唐），而 950 年其实是后周——差得离谱却看不出是近似。
     * 这里按 [AtlasRepository.snapshotCovering] 取**正好覆盖当年**的那一片，
     * 只读 1 片（约 250KB 未压缩），且不写地图的 LRU（不把用户正看的那片挤出去）。
     *
     * 返回 `Result.success(null)` = 这一年没有疆域片（数据边界外）；`failure` = 读片失败，
     * 两种情况调用方要说清，不能拿更早的片冒充。
     */
    suspend fun atYear(lon: Double, lat: Double, year: Int): Result<EraOwnership?> {
        val meta = repo.snapshotCovering(year) ?: return Result.success(null)
        val point = "${(lon * 100).toInt()}:${(lat * 100).toInt()}"
        val key = "${meta.name}@$point"
        exactCache[key]?.let { return Result.success(it) }
        // 锚片已算过同一点（例：拖到 679 年正是 s_tang_a）：直接复用，不必再读一遍
        if (point == cachedKey) {
            cached.firstOrNull { it.sliceName == meta.name }?.let { return Result.success(it) }
        }
        val loaded = repo.snapshotFeaturesUncached(meta.name)
        loaded.exceptionOrNull()?.let { return Result.failure(it) }
        val features = loaded.getOrThrow()
        val row = withContext(Dispatchers.Default) {
            val shapes = ProbeShapes.of(features)
            EraOwnership(
                year = meta.fromYear ?: year,
                // 不在 UI 上冒充朝代名：这片快照代表的是「这一年」，不是「这一朝」
                eraZh = "",
                polityZh = shapes.polityAt(lon, lat)?.first,
                regionZh = shapes.regionAt(lon, lat),
                toYear = meta.toYear ?: meta.fromYear ?: year,
                sliceName = meta.name,
            )
        }
        // 缓存写在调用方上下文（LaunchedEffect 的主线程），避免与下一次翻检并发改表
        if (exactCache.size >= 8) exactCache.remove(exactCache.keys.first())
        exactCache[key] = row
        return Result.success(row)
    }
}

/**
 * 把 15 期压成「换主人的那几期」：连续同一个政权只留第一行。
 * 无载（海上/境外）的年份跳过——它既不该占一行，也不该打断「同一政权」的连续性。
 */
fun ownershipTransitions(list: List<EraOwnership>): List<EraOwnership> {
    val out = ArrayList<EraOwnership>(list.size)
    var prev: String? = null
    for (e in list) {
        val p = e.polityZh ?: continue
        if (p != prev) {
            out += e
            prev = p
        }
    }
    return out
}

/**
 * 批次 G1：把「唐 · 679」接到用户此刻拖到的年份上。
 *
 * 返回该年份**之前最近的那一片**（不论它答的是政权还是「无载」）——这一点很要紧：
 * 若只在上文 [ownershipTransitions] 的换手行里找，一座北宋已不在载籍的城会一路回退到唐，
 * 于是「当前 1120 年」被答成「唐」，比不答更错。当前年早于最早一片时返回 null。
 */
fun latestEraAt(list: List<EraOwnership>, year: Int): EraOwnership? =
    list.filter { it.year <= year }.maxByOrNull { it.year }

/**
 * 批次 H4：长按卡展开段里的一枚「期」。
 *
 * [current] 这一枚就是时间轴此刻所在的那一期：描朱砂边、年份写**当前年**，
 * 不再写「唐 · 679」——读者会把那个 679 当成「现在就是 679 年」。
 * [jumps] 当前这一枚不可点：用户已经在那一期里，点它要么原地不动，要么偷偷倒回片的起始年。
 */
data class EraChip(
    val row: EraOwnership,
    val current: Boolean = false,
    val jumps: Boolean = true,
)

/**
 * 批次 H4：把「当前年份」接进长按卡的换手行清单。
 *
 * 15 片是每朝的代表年份（唐 · 679、五代 · 951）；拖到 950 年时清单里**根本没有这一年**，
 * 用户只能拿「五代 · 951」当答案，而那一年其实是后汉、不是后周。这里把同年片放到它该在的位置：
 *
 * - 同年片正好是清单里的某一片（例：683 落在唐 679—685）：只给那一枚描边，**不重复列**；
 * - 否则按年份插到「第一条比它晚的行」之前（950 落在唐与五代之间），比全都晚就兜在末尾；
 * - 同年片无载（`polityZh == null`）照样插——「这一年此处无载」是真话，不能因为不好看就省掉；
 * - 没有同年片（数据边界外 / 读片失败）：原样返回，一枚 current 都不标，绝不拿相邻的片冒充。
 */
fun eraChips(rows: List<EraOwnership>, sameYear: EraOwnership?): List<EraChip> {
    val plain = rows.map { EraChip(it) }
    if (sameYear == null) return plain
    val at = if (sameYear.sliceName.isEmpty()) -1
    else rows.indexOfFirst { it.sliceName == sameYear.sliceName }
    if (at >= 0) {
        return plain.mapIndexed { i, c -> if (i == at) c.copy(current = true, jumps = false) else c }
    }
    val insertAt = rows.indexOfFirst { it.year > sameYear.year }.let { if (it < 0) rows.size else it }
    return plain.toMutableList().also { it.add(insertAt, EraChip(sameYear, current = true, jumps = false)) }
}

/**
 * 批次 H2：当前答案对应清单里的哪一行（用来垫高亮底）。
 *
 * 同年片（[PolityHistory.atYear]）与 15 片代表年份往往不是同一片：当前答案说「后汉」，
 * 而清单里代表五代的那一片是 951 年的后周。所以不能再按年份相等去对，而是按**政权名**
 * 找清单里最后一个同名行——指给读者「这类政权看这一段」。答案无载或清单里根本没有
 * 这个政权时返回 null（不垫底，不假装对上了）。
 */
fun rowForAnswer(rows: List<EraOwnership>, answer: EraOwnership?): EraOwnership? {
    val polity = answer?.polityZh ?: return null
    return rows.lastOrNull { it.polityZh == polity }
}
