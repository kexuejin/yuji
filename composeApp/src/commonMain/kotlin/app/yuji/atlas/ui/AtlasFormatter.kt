package app.yuji.atlas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.yuji.atlas.data.Preferences
import app.yuji.atlas.model.ArcStage
import app.yuji.atlas.model.IdiomProfile
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.ui.components.EventWhen
import app.yuji.atlas.ui.text.AppLocale
import app.yuji.atlas.ui.text.LocaleResolver
import app.yuji.atlas.ui.text.systemLocaleTag
import app.yuji.atlas.ui.text.translate

/**
 * 界面文字语言状态与领域文案格式化器。
 *
 * 集中承载简体/繁體/English 切换与年份、大事、沿革、行旅、同世等模板串拼装，
 * 供 Composable、无障碍文案、朗读文本与链接文案共用单一口径。
 */
class AtlasFormatter {

    var locale: AppLocale by mutableStateOf(
        // 冷启优先级：上次显式选择 > 系统语言 > 简体。prefs 存枚举 tag，
        // 不存序号——将来加语言档不会因为插入位置而错位。
        LocaleResolver.resolve(
            Preferences.getString(LOCALE_KEY),
            systemLocaleTag(),
        ),
    )
        private set

    fun chooseLocale(next: AppLocale) {
        locale = next
        Preferences.putString(LOCALE_KEY, next.tag)
    }

    fun text(zh: String): String = locale.translate(zh)

    fun text(template: String, vararg args: Any?): String = locale.translate(template, *args)

    /**
     * 数据自带的英文（上游 87 条城池、757 条大事都有 en/descEn）。
     * 与 [text] 的区别：那边查的是界面文案词表，这边优先用数据里现成的译文；
     * 英文缺失时回退中文。
     */
    fun dataText(zh: String, en: String?): String =
        if (locale == AppLocale.En && !en.isNullOrBlank()) en else text(zh)

    /** 大事的地点与正文：英文模式下用上游自带的 siteEn / en。 */
    fun eventSite(ev: LandmarkEvent): String = dataText(ev.site, ev.siteEn)

    fun eventBody(ev: LandmarkEvent): String = dataText(ev.zh, ev.en)

    /**
     * 事件的白话故事版（可选 `storyZh`）。没有时返回 null，界面据此决定是否显示「史实/白话」切换。
     */
    fun eventStory(ev: LandmarkEvent): String? {
        val zh = ev.storyZh?.takeIf { it.isNotBlank() }
        if (locale != AppLocale.En) return zh
        return ev.storyEn?.takeIf { it.isNotBlank() } ?: zh
    }

    /** 兴衰脉络三栏（标题/核心政策/因果）同样走「有译文用译文、没有回退中文」。 */
    fun arcTitle(s: ArcStage): String = dataText(s.titleZh, s.titleEn.ifBlank { null })

    fun arcPolicy(s: ArcStage): String = dataText(s.policyZh, s.policyEn.ifBlank { null })

    fun arcCause(s: ArcStage): String = dataText(s.causeZh, s.causeEn.ifBlank { null })

    /** 行旅的「外框」文案：标题/简称/跨度。 */
    fun journeyTitle(j: Journey): String = dataText(j.titleZh, j.titleEn.ifBlank { null })

    /**
     * 成语标题：中文始终显示原文；英文模式并列拼音（成语不翻译，翻掉的正是它的意义）。
     * 界面靠「拼音 + 释义」理解，所以英文模式给 `po fu chen zhou · 破釜沉舟` 这种双行信息。
     */
    fun idiomTitle(i: IdiomProfile): String =
        if (locale == AppLocale.En && i.pinyin.isNotBlank()) "${i.pinyin} · ${i.idiomZh}" else i.idiomZh

    fun idiomMeaning(i: IdiomProfile): String = dataText(i.meaningZh, i.meaningEn.ifBlank { null })

    fun idiomStory(i: IdiomProfile): String = dataText(i.storyZh, i.storyEn.ifBlank { null })

    /** 出处行：古籍名不译（《史记》写成 Shiji 反而不可核验）。 */
    fun idiomSource(i: IdiomProfile): String = i.sourceLine

    fun journeyShort(j: Journey): String = dataText(j.shortZh, j.shortEn.ifBlank { null })

    fun journeySpan(j: Journey): String = dataText(j.spanZh, j.spanEn.ifBlank { null })

    /** 行旅站点：古地名/标题/正文/引文。缺译文的站点整站回退中文。 */
    fun stopAncient(stop: JourneyStop): String = dataText(stop.ancientZh, stop.ancientEn.ifBlank { null })

    fun stopTitle(stop: JourneyStop): String = dataText(stop.titleZh, stop.titleEn.ifBlank { null })

    fun stopDesc(stop: JourneyStop): String = dataText(stop.descZh, stop.descEn.ifBlank { null })

    fun stopQuote(stop: JourneyStop): String = dataText(stop.quoteZh, stop.quoteEn.ifBlank { null })

    /** 年份：英文模式写 221 BCE / 1948 CE，中文走全站唯一的 yearLabel。 */
    fun yearText(year: Int): String =
        if (locale == AppLocale.En) {
            if (year < 0) "${-year} BCE" else "$year CE"
        } else {
            yearLabel(year)
        }

    /**
     * 大事一行的标题：「年份 · 地点：正文」。
     *
     * @param short true 时用「前 221 / 221 BCE」这种短写法（列表里一格放得下）
     * @param withMonth 带上月份（详情页才带，列表里太挤）
     */
    fun eventHeadline(
        ev: LandmarkEvent,
        short: Boolean = false,
        withMonth: Boolean = false,
    ): String {
        val en = locale == AppLocale.En
        val year = if (en || short) {
            if (en) yearText(ev.year) else yearShortLabel(ev.year)
        } else {
            yearLabel(ev.year)
        }
        val month = if (withMonth) {
            EventWhen.monthZh(ev.month)?.let { " · $it" } ?: ""
        } else {
            ""
        }
        val sep = if (en) ": " else "："
        return "$year$month · ${eventSite(ev)}$sep${eventBody(ev)}"
    }

    /** 沿革一行的右侧：「唐 · 679—685」。 */
    fun eraLine(eraZh: String, start: Int, end: Int): String =
        if (locale == AppLocale.En) {
            "$eraZh · ${spanText(start, end)}"
        } else {
            "$eraZh · ${yearSpanShort(start, end)}"
        }

    /** 区间：中文走 yearSpanShort（「前 403—331」），英文走 [spanText]（「403–331 BCE」）。 */
    fun spanLine(start: Int, end: Int): String =
        if (locale == AppLocale.En) spanText(start, end)
        else yearSpanShort(start, end)

    /** 英文的区间写法：跨纪元写全两端，同年只写一次。 */
    fun spanText(start: Int, end: Int): String = when {
        start == end -> yearText(start)
        start < 0 && end < 0 -> "${-start}–${-end} BCE"
        start < 0 -> "${-start} BCE–$end CE"
        else -> "$start–$end CE"
    }

    /** 短年份：中文「前 221」，英文「221 BCE」。列表与页码行用。 */
    fun yearShort(year: Int): String =
        if (locale == AppLocale.En) {
            if (year < 0) "${-year} BCE" else "$year"
        } else {
            yearShortLabel(year)
        }

    /** 多选页的头部：「已选 3 人（至少 2 人）· 苏轼、李白」。 */
    fun selectionLine(count: Int, names: String): String =
        if (locale == AppLocale.En) {
            "$count selected (at least 2) · $names"
        } else {
            "已选 $count 人（至少 2 人）· $names"
        }

    /** 并看页的同世一行：「6 人同世 701—770 · 同途 3 站」。 */
    fun cohortLine(size: Int, first: Int, last: Int, shared: Int): String =
        if (locale == AppLocale.En) {
            "$size lives in ${spanText(first, last)} · $shared stops shared"
        } else {
            "$size 人同世 ${yearSpanShort(first, last)} · 同途 $shared 站"
        }

    private companion object {
        const val LOCALE_KEY = "ui.locale"
    }
}
