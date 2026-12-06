package app.yuji.atlas.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.StrategicPass
import kotlin.math.PI

private fun deg2rad(d: Double): Double = d * PI / 180.0

/**
 * 舆图寻址小游戏：给一个古地名/关隘线索，用户在地图上扎针，
 * 按 Haversine 距离算分，10 题后封官。纯逻辑，可单测。
 */
class QuizEngine(private val repo: AtlasRepository) {
    /**
     * prompt 只给古名 + 山河掌故线索，绝不出现今名（对齐上游「不剧透现代城市名」的核心规则）。
     * reveal 才是揭晓答案，UI 必须等用户扎针后才显示。
     */
    data class Question(val prompt: String, val reveal: String, val target: List<Double>)
    data class Answer(val distanceKm: Double, val points: Int)

    private var questions: List<Question> by mutableStateOf(emptyList())
    private var idx: Int by mutableStateOf(0)
    private var total: Int by mutableStateOf(0)
    /** 局次：start() 每次递增。UI 用它清理上一局残留的答案/揭晓卡（否则重开会露出上一题今名）。 */
    var round: Int by mutableStateOf(0)
        private set

    // review P2：每局随机 seed（原来固定 20261123 导致每次同序，重玩无意义）
    fun start(count: Int = 10, seed: Int = kotlin.random.Random.nextInt()) {
        val pool = repo.passes().filter { it.coord.size >= 2 }
            .ifEmpty { fallbackPool() }
        startWithPool(pool.shuffled(kotlin.random.Random(seed)).take(count.coerceAtMost(pool.size)))
    }

    /** 每日一题：按给定 dayIndex 确定性抽取 1 道古关隘题，用于寻址首页「今日一题」。 */
    fun dailyPreview(dayIndex: Int): Question? {
        val pool = repo.passes().filter { it.coord.size >= 2 }
        if (pool.isEmpty()) return null
        val pick = pool[Math.floorModCompat(dayIndex, pool.size)]
        return toQuestion(pick)
    }

    /** 以「今日一题」开一局 1 题体验局。 */
    fun startDaily(dayIndex: Int) {
        val pool = repo.passes().filter { it.coord.size >= 2 }
        if (pool.isEmpty()) {
            startWithPool(emptyList())
            return
        }
        val pick = pool[Math.floorModCompat(dayIndex, pool.size)]
        startWithPool(listOf(pick))
    }

    /** 汉唐关隘专题局：优先筛选涉及汉唐/关中/丝路/中原要冲的关隘，不足时补足全库。 */
    fun startTangHan(count: Int = 10, seed: Int = kotlin.random.Random.nextInt()) {
        val all = repo.passes().filter { it.coord.size >= 2 }
        val keywords = listOf("汉", "唐", "关中", "长安", "洛阳", "丝路", "西域", "潼关", "函谷", "玉门", "阳关", "剑门", "武关", "散关", "萧关")
        val themed = all.filter { p ->
            val blob = "${p.ancientZh} ${p.rangeZh} ${p.chokepointZh}"
            keywords.any { blob.contains(it) }
        }
        val rng = kotlin.random.Random(seed)
        val picked = if (themed.size >= count) {
            themed.shuffled(rng).take(count)
        } else {
            (themed.shuffled(rng) + (all - themed.toSet()).shuffled(rng)).take(count.coerceAtMost(all.size))
        }
        startWithPool(picked)
    }

    private fun startWithPool(picked: List<StrategicPass>) {
        questions = picked.map(::toQuestion)
        idx = 0
        total = 0
        round++
    }

    private fun toQuestion(pass: StrategicPass): Question {
        // 线索取「扼守形势 + 掌故」：两字段 20/20 关隘都有真实内容，且只描述山河形势，
        // 不含今名。掌故较长时截断到句号/分号，避免题干刷屏盖住地图。
        val lore = pass.chokepointZh.trim()
            .let { if (it.length > 68) it.substring(0, 68).substringBeforeLast("。").trim() + "……" else it }
        val range = pass.rangeZh.trim()
        val clue = buildString {
            if (range.isNotBlank()) append("【扼守】").append(range)
            if (lore.isNotBlank()) {
                if (isNotBlank()) append("\n")
                append("【线索】").append(lore)
            }
        }
        return Question(
            prompt = "请在地图上标出「${pass.ancientZh}」\n$clue".trim(),
            reveal = "${pass.ancientZh} → ${pass.modernZh.ifBlank { "（今地待考）" }}",
            target = pass.coord,
        )
    }

    private object Math {
        fun floorModCompat(a: Int, b: Int): Int = ((a % b) + b) % b
    }

    private fun fallbackPool(): List<StrategicPass> = emptyList()

    fun current(): Question? = questions.getOrNull(idx)
    fun questionNumber(): Int = idx + 1
    fun totalQuestions(): Int = questions.size

    fun answer(clicked: List<Double>): Answer? {
        val q = current() ?: return null
        val d = haversineKm(q.target, clicked)
        val pts = when {
            d < 50 -> 10
            d < 150 -> 8
            d < 300 -> 6
            d < 600 -> 4
            d < 1000 -> 2
            else -> 0
        }
        total += pts
        idx++
        return Answer(d, pts)
    }

    fun score(): Int = total

    /** 封官文案：按本局满分（题数 × 10）折算百分制。 */
    fun rank(): String {
        val maxScore = (questions.size * 10).coerceAtLeast(10)
        val pct = total * 100 / maxScore
        return when {
            pct >= 90 -> "太史令 · 舆图"
            pct >= 70 -> "司空 · 图籍"
            pct >= 50 -> "州郡从事"
            pct >= 30 -> "县丞 · 舆图"
            else -> "书吏 · 见习"
        }
    }

    fun isFinished(): Boolean = idx >= questions.size

    companion object {
        /** Haversine 大圆距离（公里）。输入 [lon, lat]。 */
        fun haversineKm(a: List<Double>, b: List<Double>): Double = GeoMath.haversineKm(a, b)
    }
}
