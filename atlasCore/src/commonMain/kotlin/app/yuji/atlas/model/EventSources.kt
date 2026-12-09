package app.yuji.atlas.model

import kotlinx.serialization.Serializable

/**
 * 史源索引（批次 H18）：`据《资治通鉴》卷217`。
 *
 * 数据来自上游 data/sources 下各 JSON，由 `tools/build-data/build_event_sources.py`
 * 抽成 `event_sources.json`（199/757 条有出处，其余上游没给——如实留空，不编造）。
 * `book` 取自 wikisource 书名页，`loc` 只留卷次与篇目两段，`url` 供复制/分享。
 */
@Serializable
data class MilestoneSource(
    val book: String,
    val loc: String = "",
    val url: String? = null,
)

@Serializable
data class EventSourceFile(
    val version: Int = 1,
    val sources: Map<String, List<MilestoneSource>> = emptyMap(),
)

/**
 * 扩展包 SOURCES 维度的一条：给某个事件 id 挂史源。
 *
 * 与 base 的 `event_sources.json` 同一套 [MilestoneSource]；主键 `eventId`，
 * 既可以指向包内事件，也可以指向 base 事件（补 base 未给出的出处）。
 */
@Serializable
data class PackEventSource(
    val eventId: String,
    val sources: List<MilestoneSource> = emptyList(),
)

/**
 * 朝代简介（批次 H19）：网页版时间轴上方那行「都城：长安。盛唐设安西…」。
 *
 * 上游 `js/map_data.js` 的 `window.DYNASTY_DATA` 每条都带 seat / summary，
 * 由 `tools/build-data/build_dynasty_briefs.py` 抽成本文件旁的同名资源。
 * 按「西汉/东汉」「北宋/南宋」分条（18 条），本地书脊只有 14 档，靠年份区间对齐。
 */
@Serializable
data class DynastyBriefInfo(
    val title: String = "",
    val seat: String = "",
    val summary: String = "",
    val fromYear: Int = 0,
    val toYear: Int = 0,
)

@Serializable
data class DynastyBriefs(
    val version: Int = 1,
    val briefs: Map<String, DynastyBriefInfo> = emptyMap(),
)
