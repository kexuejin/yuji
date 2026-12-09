package app.yuji.atlas.ui.text

/**
 * 语言包对内置英文词表的覆盖层。
 *
 * 优先级：语言包 > `strings_en.json` > 中文原文。语言包是"可增量更新"的那一层，
 * 内置词表是随版本发布的保底；两者键相同（中文原文），所以合并就是 map 覆盖，
 * 不需要 id 映射，也不会出现"包换了 key 之后界面静默回退中文"。
 */
object TranslationOverlay {
    @kotlin.concurrent.Volatile
    private var entries: Map<String, String> = emptyMap()

    val size: Int get() = entries.size

    fun install(next: Map<String, String>) {
        entries = next
    }

    fun lookup(zh: String): String? = entries[zh]

    fun clear() {
        entries = emptyMap()
    }
}
