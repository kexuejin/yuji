package app.yuji.atlas.ui

/**
 * 统一选中状态：手机端打开抽屉、平板端更新右栏，都走这一个对象。
 * 设计文档第 4 节——保证手机/平板不出现两套业务逻辑。
 *
 * 批次 H1 起它**不是**独立存储的状态：`AppState.selection` 由抽屉栈派生
 * （见 [asSelection] / [asDetail]）。写选中一律走 `select(...)` / `openDetail(...)`。
 */
sealed interface Selection {
    data object None : Selection
    data class City(val modern: String) : Selection
    data class Person(val key: String) : Selection
    /** 多人并看：平板右栏就地展开选人/播放，不盖在地图上。 */
    data object MultiSelect : Selection
    data object MultiJourney : Selection
    data class Event(val id: String) : Selection
    /** 事件行迹（点事溯局）：与单条地标事件 Event 区分。 */
    data class EventStory(val key: String) : Selection
    data class Pass(val key: String) : Selection
    data class Track(val mp3: String) : Selection
    data object SettingsDeepLink : Selection
    data object SettingsAbout : Selection
}

/** 从地图地标 id 映射到 Selection（地图点选双端共用）。 */
fun String.toSelection(): Selection = when {
    startsWith("city:") -> Selection.City(removePrefix("city:"))
    startsWith("pass:") -> Selection.Pass(removePrefix("pass:"))
    startsWith("event:") -> Selection.Event(removePrefix("event:"))
    else -> Selection.None
}

/**
 * 批次 H1：抽屉内容与选中状态是**同一件事的两个名字**，这里给出唯一的双向映射。
 *
 * 此前两者各存一份、靠调用方手工同时写（`openSheet(...)` + `select(...)`），写岔一次就是
 * 「平板右栏显示的东西和左栏高亮对不上」「手机上抽屉关了却没清选中」。
 * 现在 [app.yuji.atlas.ui.AppState.selection] 由抽屉栈派生，这份映射就是那条唯一的桥。
 *
 * 只覆盖**舆图详情**：年谱面板/城市列表/关隘列表这类列表类抽屉不是「选中了什么」，
 * 古琴曲目与设置子页也不在地图详情栈里，两边都返回 null。
 */
fun Sheet.asSelection(): Selection? = when (this) {
    is Sheet.City -> Selection.City(modern)
    is Sheet.Person -> Selection.Person(key)
    is Sheet.Event -> Selection.Event(id)
    is Sheet.EventStory -> Selection.EventStory(key)
    is Sheet.PassDetail -> Selection.Pass(key)
    Sheet.MultiSelect -> Selection.MultiSelect
    Sheet.MultiJourney -> Selection.MultiJourney
    else -> null
}

/** [asSelection] 的反向：把选中翻译成要打开的详情；非舆图详情返回 null。 */
fun Selection.asDetail(): Sheet? = when (this) {
    is Selection.City -> Sheet.City(modern)
    is Selection.Person -> Sheet.Person(key)
    is Selection.Event -> Sheet.Event(id)
    is Selection.EventStory -> Sheet.EventStory(key)
    is Selection.Pass -> Sheet.PassDetail(key)
    Selection.MultiSelect -> Sheet.MultiSelect
    Selection.MultiJourney -> Sheet.MultiJourney
    else -> null
}
