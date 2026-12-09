package app.yuji.atlas.ui.text

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 英文界面词表的运行时侧。
 *
 * 键**就是中文原文**——这是 H22 留下的结构红利：`AppState.text(zh)` 已经是全站
 * 唯一的文字收口，英文只要在同一处查一张「中文原文 → 英文」的表即可，不必给
 * 544 个调用点发明 key，也不必改已经收口的调用点。缺译时回退原文，绝不返回空串。
 *
 * 为什么由 `coverage` 决定这个选项出不出现：半中半英的界面比只有简繁更糟。
 * 词表没翻够之前，设置页里干脆没有 English 这一档——宁可少一个选项，
 * 也不给一个点了之后满屏中英混排的选项。
 */
object Strings {

    /** 覆盖率到这个比例才在设置页露出 English。 */
    const val READY_AT = 0.90f

    private data class Snapshot(val coverage: Float, val en: Map<String, String>)

    private val json = Json { ignoreUnknownKeys = true }

    @kotlin.concurrent.Volatile
    private var state: Snapshot = Snapshot(0f, emptyMap())

    /** 已翻译条数 / 界面唯一文案总数，由 `tools/build-data/build_english_strings.py` 写进文件。 */
    val coverage: Float get() = state.coverage

    /** 设置页据此决定要不要给出 English 选项。 */
    val englishReady: Boolean get() = state.coverage >= READY_AT

    fun load(raw: String): Boolean = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        val cov = root["coverage"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 0f
        val map = root["strings"]?.jsonObject
            ?.mapNotNull { (zh, v) -> v.jsonPrimitive.contentOrNull?.let { zh to it } }
            ?.toMap()
            ?: emptyMap()
        state = Snapshot(cov, map)
        true
    }.getOrDefault(false)

    fun en(zh: String): String? = state.en[zh]

    fun translated(): Int = state.en.size

    fun resetForTest() {
        state = Snapshot(0f, emptyMap())
    }
}
