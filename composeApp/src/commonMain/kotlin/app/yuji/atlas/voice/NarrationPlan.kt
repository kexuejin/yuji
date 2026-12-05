package app.yuji.atlas.voice

import app.yuji.atlas.data.EraInfo
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.ui.yearLabel

/**
 * 把「当前这一年」翻译成一段能念给人听的话（网页版旁白 `act-narrator` 的移动端对应物）。
 *
 * 只做**纯计算**：不碰任何平台 API，也不碰状态。这样「念什么」可以在 JVM 上逐条钉死，
 * 「怎么念」交给 [app.yuji.atlas.voice.TtsController] 与各平台的 [Speaker]。
 *
 * 念的顺序刻意固定为 年份 → 年号 → 帝王 → 大事：先给坐标，再给时代，最后给故事。
 * 反过来（先念大事）听的人不知道这是哪一年。
 */
object NarrationPlan {

    /** 一句旁白。`tag` 只用于测试与调试时区分来源，不进朗读文本。 */
    data class Segment(val tag: String, val text: String)

    /** 大事念到 60 字就停：朗读不比阅读，超过一句半听众就开始走神。 */
    const val EVENT_LIMIT = 60

    /**
     * 这一年的旁白片段。
     *
     * @param year 当前年份（负数为公元前）
     * @param era 帝王年号；数据缺少年号时给 null
     * @param event 当年的第一条大事；没有就给 null
     */
    fun segments(year: Int, era: EraInfo?, event: LandmarkEvent?): List<Segment> {
        val out = ArrayList<Segment>(4)
        out += Segment("year", yearLabel(year))

        // 年号与帝王同值时只念一个：早期周王没有年号，数据里两个字段是同一个名字，
        // 念成「周威烈王。周威烈王。」会被当成读坏了。
        val eraText = era?.era?.trim().orEmpty()
        val emperor = era?.emperorZh?.trim().orEmpty()
        when {
            eraText.isNotBlank() && emperor.isNotBlank() && eraText != emperor ->
                out += Segment("era", "$emperor，$eraText")
            eraText.isNotBlank() || emperor.isNotBlank() ->
                out += Segment("era", if (eraText.isNotBlank()) eraText else emperor)
        }

        val title = event?.zh?.trim().orEmpty()
        if (title.isNotEmpty()) {
            out += Segment("event", clip(title, EVENT_LIMIT))
        }
        return out
    }

    /** 拼成一句话：片段之间用句号，结尾也带句号。空列表给空串（调用方据此不出声）。 */
    fun line(segments: List<Segment>): String {
        val body = segments.map { normalize(it.text) }.filter { it.isNotEmpty() }.joinToString("。")
        return if (body.isEmpty()) "" else "$body。"
    }

    /**
     * 念之前要洗一遍：书名号、引号、括号这些符号 TTS 会念成「左书名号」之类的噪音，
     * 全角空格与连续空白会让停顿变得很长。
     */
    fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '《', '》', '「', '」', '『', '』', '“', '”', '‘', '’', '（', '）', '(', ')', '【', '】' -> sb.append('、')
                '\n', '\r', '\t', '\u3000' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        // 连续顿号/空白压成一个：`《史记》（卷87）` 会洗成「、史记、、卷87、」。
        return sb.toString()
            .replace(Regex("、{2,}"), "、")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("、\\s*、"), "、")
            .trim()
            .trim('、', ' ', '。')
    }

    /** 按句读截到 [limit] 字以内，尽量断在标点后，别把词切两半。 */
    fun clip(text: String, limit: Int = EVENT_LIMIT): String {
        if (text.length <= limit) return text
        val head = text.take(limit)
        // indexOfLast 给的是标点自己的下标；要把它一起留下，否则结尾停在标点前一个字，
        // TTS 会在半个词上断掉（`…直抵黄` 这种）。
        val cut = head.indexOfLast { it == '，' || it == '。' || it == '；' || it == '、' }
        return if (cut >= limit / 2) head.take(cut + 1) else head
    }
}
