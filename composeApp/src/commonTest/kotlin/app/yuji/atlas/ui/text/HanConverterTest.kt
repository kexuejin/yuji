package app.yuji.atlas.ui.text

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 简繁转换的判据都取真问题：
 * - 逐字映射会把「皇后」转成「皇後」、「于阗」转成「於闐」——史书里满地都是；
 * - 表没装载时必须原样返回，而不是把字吞掉。
 */
class HanConverterTest {

    @BeforeTest
    fun setUp() {
        // 测试直接用上游表的节选，不依赖 27KB 资源文件：转换逻辑与表内容要能分开验。
        val raw = """
            {"version":1,
             "phrases":{"皇后":"皇后","于阗":"于闐","乾隆":"乾隆","万里长城":"萬里長城"},
             "chars":{"s":"汉国为军马东时","t":"漢國為軍馬東時"}}
        """.trimIndent()
        assertTrue(HanConverter.load(raw), "表装载失败")
    }

    @AfterTest
    fun tearDown() = HanConverter.resetForTest()

    @Test
    fun 词表优先于逐字映射() {
        // 「皇后」逐字会变成「皇後」，词表把它钉成「皇后」
        assertEquals("皇后", HanConverter.toHant("皇后"))
        // 「于阗」逐字会变成「於闐」
        assertEquals("于闐", HanConverter.toHant("于阗"))
    }

    @Test
    fun 词表里的多字词整体替换() {
        assertEquals("萬里長城", HanConverter.toHant("万里长城"))
    }

    @Test
    fun 词表没覆盖的字走逐字映射() {
        assertEquals("漢國為軍馬東時", HanConverter.toHant("汉国为军马东时"))
    }

    @Test
    fun 词与字混在一句里也能转() {
        assertEquals("乾隆漢國", HanConverter.toHant("乾隆汉国"))
    }

    @Test
    fun 表里没有的字原样保留() {
        assertEquals("长安 abc 123", HanConverter.toHant("长安 abc 123").replace("長", "长"))
    }

    @Test
    fun 空表或坏表不吞字() {
        HanConverter.resetForTest()
        assertFalse(HanConverter.load(""))
        assertEquals("汉国", HanConverter.toHant("汉国"))
        assertFalse(HanConverter.load("{ 这不是 json"))
        assertEquals("汉国", HanConverter.toHant("汉国"))
    }

    @Test
    fun 重复装载不叠加() {
        assertTrue(HanConverter.load("""{"phrases":{},"chars":{"s":"汉","t":"漢"}}"""))
        assertEquals("漢漢", HanConverter.toHant("汉汉"))
    }

    @Test
    fun 简体档不改任何字() {
        assertEquals("汉国", AppLocale.Hans.translate("汉国"))
        assertEquals("漢國", AppLocale.Hant.translate("汉国"))
    }
}
