package app.yuji.atlas.ui

/** 主视图页签。批次4 起「年谱」合并专题，页签数收敛。 */
enum class AtlasScreen { Chronicle, Persons, Quiz, Audio, Settings }

/**
 * 地图层上浮出的抽屉内容。只描述「打开什么」，不持有引擎或数据，
 * 因此地图层（MapMarker.toSheet）可以依赖它而不反向依赖 UI 框架。
 */
sealed interface Sheet {
    data object None : Sheet
    data object Timeline : Sheet
    data class City(val modern: String) : Sheet
    data class Person(val key: String) : Sheet
    data object MultiSelect : Sheet
    data object MultiJourney : Sheet
    data class Event(val id: String) : Sheet
    data class EventStory(val key: String) : Sheet
    data class PassDetail(val key: String) : Sheet
    data object Passes : Sheet
    data object MarkerList : Sheet
    data object Cities : Sheet
    data object Events : Sheet
    /** 同期世界史对照抽屉（原型「同期世界 · 对照 ›」）。 */
    data object World : Sheet
    data class Polity(val key: String) : Sheet
    /** 成语/典故详情（事件卡、人物卡、城池卡上的 chips 打开）。 */
    data class Idiom(val id: String) : Sheet
    data class AiGuide(
        val context: app.yuji.atlas.core.ai.GuideContext,
        val initialQuestion: String = "",
    ) : Sheet
}
