package app.yuji.atlas.ui.text

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LocaleResolverTest {
    @Test
    fun explicit_choice_wins_over_system() {
        assertEquals(AppLocale.Hant, LocaleResolver.resolve("zh-Hant", "en-US"))
        assertEquals(AppLocale.En, LocaleResolver.resolve("en", "zh-CN"))
    }

    @Test
    fun unknown_saved_tag_falls_back_to_system() {
        assertEquals(AppLocale.Hant, LocaleResolver.resolve("xx-XX", "zh-Hant-TW"))
        assertEquals(AppLocale.En, LocaleResolver.resolve("", "en-GB"))
    }

    @Test
    fun system_locale_mapping() {
        assertEquals(AppLocale.En, LocaleResolver.resolve(null, "en_US"))
        assertEquals(AppLocale.Hant, LocaleResolver.resolve(null, "zh_TW"))
        assertEquals(AppLocale.Hant, LocaleResolver.resolve(null, "zh-HK"))
        assertEquals(AppLocale.Hans, LocaleResolver.resolve(null, "zh-CN"))
        assertEquals(AppLocale.Hans, LocaleResolver.resolve(null, null))
    }

    @Test
    fun pack_translation_overrides_builtin_then_falls_back() {
        Strings.load("""{"coverage":1.0,"strings":{"设置":"Settings","人物":"People"}}""")
        TranslationOverlay.install(mapOf("设置" to "Settings (pack)"))

        assertEquals("Settings (pack)", AppLocale.En.translate("设置"))
        assertEquals("People", AppLocale.En.translate("人物"))
        assertEquals("原文", AppLocale.En.translate("原文"))

        TranslationOverlay.clear()
        assertEquals("Settings", AppLocale.En.translate("设置"))
    }

    @Test
    fun template_translation_formats_after_lookup() {
        Strings.load("""{"coverage":1.0,"strings":{"第 {0} / {1} 题":"Question {0} / {1}","封官：{0}":"Rank: {0}"}}""")
        assertEquals("Question 2 / 5", AppLocale.En.translate("第 {0} / {1} 题", 2, 5))
        assertEquals("第 2 / 5 题", AppLocale.Hans.translate("第 {0} / {1} 题", 2, 5))
        assertEquals("封官：1", AppLocale.Hans.translate("封官：{0}", 1))
        assertEquals("Rank: 1", AppLocale.En.translate("封官：{0}", 1))
    }

    @AfterTest
    fun cleanup() {
        TranslationOverlay.clear()
        Strings.resetForTest()
    }
}
