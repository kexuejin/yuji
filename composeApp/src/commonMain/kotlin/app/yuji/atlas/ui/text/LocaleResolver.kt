package app.yuji.atlas.ui.text

/**
 * 有效语言 = 用户显式选择 > 系统语言 > 简体。
 *
 * 不直接依赖系统 API，是为了三件事都能测：偏好损坏（未知 tag）、系统是
 * en-US / zh-TW / zh-HK、以及"没存过偏好"的首次启动。
 */
object LocaleResolver {
    fun resolve(savedTag: String?, systemTag: String?): AppLocale {
        savedTag?.let { tag -> AppLocale.entries.firstOrNull { it.tag == tag }?.let { return it } }
        val sys = systemTag?.replace('_', '-')?.lowercase().orEmpty()
        return when {
            sys.startsWith("en") -> AppLocale.En
            sys.contains("hant") || sys.startsWith("zh-tw") || sys.startsWith("zh-hk") -> AppLocale.Hant
            else -> AppLocale.Hans
        }
    }
}

/** 系统语言标签（BCP 47 或平台等价形式）；拿不到返回 null。 */
expect fun systemLocaleTag(): String?
