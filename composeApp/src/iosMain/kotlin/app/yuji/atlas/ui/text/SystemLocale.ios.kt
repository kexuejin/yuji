package app.yuji.atlas.ui.text

import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.localeIdentifier

actual fun systemLocaleTag(): String? = runCatching {
    NSLocale.currentLocale.localeIdentifier // zh_Hant_TW / en_US
}.getOrNull()
