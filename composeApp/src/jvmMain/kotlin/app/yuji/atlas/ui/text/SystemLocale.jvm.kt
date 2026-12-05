package app.yuji.atlas.ui.text

import java.util.Locale

actual fun systemLocaleTag(): String? = runCatching { Locale.getDefault().toLanguageTag() }.getOrNull()
