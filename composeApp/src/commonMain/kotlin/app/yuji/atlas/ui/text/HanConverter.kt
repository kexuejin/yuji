package app.yuji.atlas.ui.text

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/**
 * 简 → 繁转换，整份表从上游 `zh_hant.js` 搬来（见 tools/build-data/build_hant_table.py）。
 *
 * 为什么要词表而不是逐字映射：逐字转会把「皇后」变成「皇後」、「于谦」变成「於謙」——
 * 这两类错在史书里出现频率极高，而繁体读者一眼就能看出机器味。上游的词表里专门收着
 * 「皇后」「太后」「于阗」「乾隆」这些历史专名，先按词整体替换、剩下的再逐字替换。
 *
 * 性能：渲染时每帧可能调用几十次，所以先把词表按首字建索引、同首字内按长度降序，
 * 这样每次只需在少数候选里做前缀比较，不用对 511 个词全扫一遍。
 */
object HanConverter {

    @Serializable
    private data class Chars(val s: String = "", val t: String = "")

    @Serializable
    private data class Table(
        val version: Int = 1,
        val phrases: Map<String, String> = emptyMap(),
        val chars: Chars = Chars(),
    )

    private data class CompiledTable(
        val byFirst: Map<Char, List<Pair<String, String>>>,
        val chars: Map<Char, Char>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var compiled: CompiledTable? = null

    /** 表是否装载成功。没装载时 [toHant] 原样返回，界面退化成简体，不会崩。 */
    val loaded: Boolean get() = compiled != null

    fun load(raw: String): Boolean {
        if (raw.isBlank()) return false
        val table = runCatching { json.decodeFromString<Table>(raw) }.getOrNull() ?: return false
        val grouped = LinkedHashMap<Char, MutableList<Pair<String, String>>>()
        table.phrases.entries.sortedWith(compareByDescending<Map.Entry<String, String>> { it.key.length }.thenBy { it.key })
            .forEach { (s, t) -> grouped.getOrPut(s.first()) { mutableListOf() }.add(s to t) }
        val charMap = buildMap {
            table.chars.s.forEachIndexed { i, c ->
                val t = table.chars.t.getOrNull(i) ?: return@forEachIndexed
                if (c != t) put(c, t)
            }
        }
        compiled = CompiledTable(grouped, charMap)
        return true
    }

    fun toHant(input: String): String {
        val snap = compiled
        if (snap == null || input.isEmpty()) return input
        val out = StringBuilder(input.length + 8)
        var i = 0
        while (i < input.length) {
            val candidates = snap.byFirst[input[i]]
            var hit = false
            if (candidates != null) {
                for ((s, t) in candidates) {
                    if (input.startsWith(s, i)) {
                        out.append(t)
                        i += s.length
                        hit = true
                        break
                    }
                }
            }
            if (!hit) {
                out.append(snap.chars[input[i]] ?: input[i])
                i++
            }
        }
        return out.toString()
    }

    /** 测试用：清空装载状态。 */
    internal fun resetForTest() {
        compiled = null
    }
}
