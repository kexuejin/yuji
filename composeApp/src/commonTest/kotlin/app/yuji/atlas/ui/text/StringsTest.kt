package app.yuji.atlas.ui.text

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 英文词表的运行时侧：命中、回退、以及「没翻够就不许露出来」这条闸。 */
class StringsTest {

    @BeforeTest
    fun setUp() = Strings.resetForTest()

    @AfterTest
    fun tearDown() = Strings.resetForTest()

    private fun table(coverage: Double, pairs: String = "\"年譜\":\"Chronicle\""): String =
        """{"version":1,"coverage":$coverage,"strings":{$pairs}}"""

    @Test
    fun 命中时返回英文() {
        assertTrue(Strings.load(table(0.5)))
        assertEquals("Chronicle", Strings.en("年譜"))
    }

    @Test
    fun 未命中时回退原文() {
        Strings.load(table(0.5))
        assertNull(Strings.en("城池"))
        assertEquals("城池", AppLocale.En.translate("城池"))
    }

    @Test
    fun 覆盖率不足时设置页不出现英文() {
        Strings.load(table(0.5))
        assertFalse(Strings.englishReady)
        Strings.load(table(0.95))
        assertTrue(Strings.englishReady)
    }

    @Test
    fun 坏词表不炸也不清空旧表() {
        Strings.load(table(0.95))
        assertFalse(Strings.load("不是 JSON"))
        assertTrue(Strings.englishReady)
        assertEquals("Chronicle", Strings.en("年譜"))
    }

    @Test
    fun 简体档位不受词表影响() {
        Strings.load(table(0.99))
        assertEquals("汉国", AppLocale.Hans.translate("汉国"))
        // 繁体走 HanConverter，它自己的用例在 HanConverterTest 里；这里只确认
        // 词表没被顺带塞进繁体链路（那会让简繁结果依赖英文进度）。
        assertEquals("汉国", AppLocale.Hant.translate("汉国"))
    }
}
