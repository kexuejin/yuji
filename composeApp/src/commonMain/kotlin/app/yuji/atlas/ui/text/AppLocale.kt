package app.yuji.atlas.ui.text

/** 界面文字。English 由词表覆盖率决定是否在设置页出现，见 [Strings.englishReady]。 */
enum class AppLocale(val label: String, val tag: String) {
    Hans("简体", "zh-Hans"),
    Hant("繁體", "zh-Hant"),
    En("English", "en"),
}

/**
 * 把一段写死的简体界面文案按当前 [AppLocale] 转出来。
 *
 * 不用 CompositionLocal 的原因：需要转换的不只是 Composable 里的字（还有无障碍
 * contentDescription、朗读文本、分享文案），它们都在非 Composable 的地方拼。
 * 统一走 AppState 一个入口，谁都能调；英文也在这同一个入口查表。
 */
private val PLACEHOLDER_RE = Regex("\\{(\\d+)\\}")

fun AppLocale.translate(text: String): String = when (this) {
    AppLocale.Hans -> text
    AppLocale.Hant -> HanConverter.toHant(text)
    // 优先级：语言包（可热更新）> 内置词表 > 原文。缺译回退原文：
    // 半句英文也比空白强，而且一眼能看出哪里还没翻
    AppLocale.En -> TranslationOverlay.lookup(text) ?: Strings.en(text) ?: text
}

internal fun formatTemplate(pattern: String, vararg args: Any?): String =
    if (args.isEmpty()) {
        pattern
    } else {
        PLACEHOLDER_RE.replace(pattern) { match ->
            val idx = match.groupValues[1].toIntOrNull()
            if (idx != null && idx in args.indices) args[idx]?.toString().orEmpty() else match.value
        }
    }

/**
 * 带占位符（`{0}`、`{1}`…）的模板翻译：先用原模板查表，再按当前语言替换参数。
 */
fun AppLocale.translate(template: String, vararg args: Any?): String {
    val pattern = when (this) {
        AppLocale.Hans, AppLocale.Hant -> template
        AppLocale.En -> TranslationOverlay.lookup(template) ?: Strings.en(template) ?: template
    }
    val formatted = formatTemplate(pattern, *args)
    return if (this == AppLocale.Hant) HanConverter.toHant(formatted) else formatted
}
