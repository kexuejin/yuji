package app.yuji.atlas.ui.text

import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.localeIdentifier
import platform.Foundation.preferredLanguages

actual fun systemLocaleTag(): String? = runCatching {
    (NSLocale.preferredLanguages.firstOrNull() as? String)
        ?: NSLocale.currentLocale.localeIdentifier // zh-Hans-CN / zh_Hant_TW / en_US
}.getOrNull()
