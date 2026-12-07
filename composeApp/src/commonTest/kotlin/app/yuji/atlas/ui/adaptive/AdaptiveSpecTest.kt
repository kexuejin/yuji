package app.yuji.atlas.ui.adaptive

import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 批次 H6：布局断点必须同时看宽与高。
 *
 * 这些断言守的是一个**只在横屏手机上出现**的错误：只看宽度时，横屏手机（914×411dp）
 * 会被判成「平板」，进三栏布局——左列表 + 地图 + 340dp 城市卡挤在 411dp 高的屏里，
 * 卡片把地图盖得只剩一条缝。它不崩、不报错，只是难用，所以必须靠判据本身挡住。
 */
class AdaptiveSpecTest {

    private val narrow = WindowWidthSizeClass.Compact
    private val medium = WindowWidthSizeClass.Medium
    private val wide = WindowWidthSizeClass.Expanded

    private val short = WindowHeightSizeClass.Compact
    private val mid = WindowHeightSizeClass.Medium
    private val tall = WindowHeightSizeClass.Expanded

    @Test
    fun `竖屏手机是单栏`() {
        assertTrue(AdaptiveSpec.isSinglePane(narrow, tall))
    }

    @Test
    fun `横屏手机也是单栏——宽度够三栏，高度不够`() {
        // 914×411dp：widthSizeClass=Expanded，heightSizeClass=Compact
        assertTrue(AdaptiveSpec.isSinglePane(wide, short))
    }

    @Test
    fun `宽而扁的窗口该把导航挪到侧轨`() {
        assertTrue(AdaptiveSpec.isWideShort(wide, short))
        // 竖屏手机宽度就紧，侧轨会再吃掉横向空间——它继续用底部导航
        assertFalse(AdaptiveSpec.isWideShort(narrow, tall))
    }

    @Test
    fun `折叠屏与平板不是单栏`() {
        // 768×1024 折叠屏展开、1024×1366 平板
        assertFalse(AdaptiveSpec.isSinglePane(medium, tall))
        assertFalse(AdaptiveSpec.isSinglePane(wide, tall))
        // 两者都不该用「宽而扁」的侧轨判据（侧轨是单栏内部的导航位置，平板有自己的三栏）
        assertFalse(AdaptiveSpec.isWideShort(medium, tall))
        assertFalse(AdaptiveSpec.isWideShort(wide, tall))
    }

    @Test
    fun `矮窗口里的中等宽度也要单栏`() {
        // 上下分屏 / 小折叠横置：宽度 Medium、高度 Compact——三栏放得下宽，放不下高
        assertTrue(AdaptiveSpec.isSinglePane(medium, short))
        assertTrue(AdaptiveSpec.isWideShort(medium, short))
    }

    @Test
    fun `高度只有中等而没有紧到 Compact 时仍可三栏`() {
        // 1280×700 的横屏平板：高度 700dp ≥ 480dp，竖向还够排三栏
        assertFalse(AdaptiveSpec.isSinglePane(wide, mid))
    }

    @Test
    fun `折叠屏与平板打开探索栏时主地图占比达标`() {
        // 折叠屏展开 600dp（Medium）：探索栏收窄到 268dp，且与左列表互斥折叠（listCollapsed=true，无窄条占位）
        assertTrue(AdaptiveSpec.explorePaneWidth(medium) < AdaptiveSpec.explorePaneWidth(wide))
        val foldableRatio = AdaptiveSpec.mapRemainingRatio(
            totalWidthDp = 600f,
            widthClass = medium,
            listCollapsed = true,
            exploreOpen = true,
        )
        assertTrue(foldableRatio >= 0.40f, "折叠屏 600dp 占比应 ≥ 40%: $foldableRatio")

        // 1024dp 平板打开探索栏（左列表互斥折叠）：主地图应占 ≥ 55%
        val tabletRatio = AdaptiveSpec.mapRemainingRatio(
            totalWidthDp = 1024f,
            widthClass = wide,
            listCollapsed = true,
            exploreOpen = true,
        )
        assertTrue(tabletRatio >= 0.55f, "平板 1024dp 主地图占比应 ≥ 55%: $tabletRatio")
    }

    @Test
    fun `主地图占比有上界与精确值，不只是下界`() {
        // 全收：只剩侧轨的占比是精确值，而不是「随便大于 0.55」
        val closed = AdaptiveSpec.mapRemainingRatio(1024f, wide, listCollapsed = true, exploreOpen = false)
        assertEquals((1024f - AdaptiveSpec.RailWidth.value) / 1024f, closed, 0.0001f)

        // 开任何一栏都必须严格变小：恒返回 1.0f 的实现会在这两条上红
        val exploreOnly = AdaptiveSpec.mapRemainingRatio(1024f, wide, listCollapsed = true, exploreOpen = true)
        val listOnly = AdaptiveSpec.mapRemainingRatio(1024f, wide, listCollapsed = false, exploreOpen = false)
        assertTrue(exploreOnly < closed)
        assertTrue(listOnly < closed)
        assertTrue(exploreOnly <= listOnly)

        // 退化输入：零宽、极窄都不会出现负数或大于 1
        assertEquals(0f, AdaptiveSpec.mapRemainingRatio(0f, wide, listCollapsed = false, exploreOpen = true), 0.0001f)
        assertEquals(0f, AdaptiveSpec.mapRemainingRatio(300f, medium, listCollapsed = false, exploreOpen = true), 0.0001f)
        assertTrue(AdaptiveSpec.mapRemainingRatio(8000f, wide, listCollapsed = true, exploreOpen = false) <= 1f)
    }
}
