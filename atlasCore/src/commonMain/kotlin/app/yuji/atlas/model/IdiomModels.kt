package app.yuji.atlas.model

import kotlinx.serialization.Serializable

/**
 * 成语 / 典故 / 谚语（Pack Protocol 的 IDIOMS 维度）。
 *
 * 为什么单列一个维度而不是塞进 RESOURCES：成语天然是一个「四向挂载点」——
 * 它同时指向出处事件（[eventId]）、主角人物（[personKeys]）、发生地（[placeModerns]）
 * 与年份（[year]），和事件卡/人物卡/城池卡是同一张实体网；塞进 RESOURCES 只能
 * 在「书影音」列表里做一条孤立条目，接不上任何卡片。
 *
 * 字段全部给默认值：老包没有该维度时反序列化不受影响，新端读旧包也不缺键。
 * `kind` 用字符串而不是 Kotlin enum，是有意的——协议允许后续扩 `PROVERB`/`ALLUSION`
 * 之外的类别，而旧端不应该因为一个未知 kind 就整包装载失败。
 */
@Serializable
data class IdiomProfile(
    val id: String = "",
    /** 成语本体（四字为主；谚语允许含一个「，」）。界面始终显示原文，不翻译。 */
    val idiomZh: String = "",
    /** 带声调拼音，音节数须等于汉字数（构建期门禁校验）。 */
    val pinyin: String = "",
    /** CHENGYU / PROVERB / ALLUSION。 */
    val kind: String = "CHENGYU",
    val meaningZh: String = "",
    val meaningEn: String = "",
    /** 典故（中文）：谁、在哪、为什么、后来怎么用。 */
    val storyZh: String = "",
    /** 典故英文版（英文界面用；缺失时回退中文）。 */
    val storyEn: String = "",
    /** 典故发生年（负数表示公元前）。 */
    val year: Int = 0,
    val dynastyKey: String = "",
    val personKeys: List<String> = emptyList(),
    val eventId: String? = null,
    val placeModerns: List<String> = emptyList(),
    val sourceBook: String = "",
    val sourceLoc: String = "",
    val tags: List<String> = emptyList(),
) {
    /** 出处行：《书名》篇目。 */
    val sourceLine: String
        get() = buildString {
            if (sourceBook.isNotBlank()) append("《").append(sourceBook).append('》')
            if (sourceLoc.isNotBlank()) append(sourceLoc)
        }
}
