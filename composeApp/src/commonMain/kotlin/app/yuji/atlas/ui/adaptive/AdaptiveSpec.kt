package app.yuji.atlas.ui.adaptive

import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.unit.dp

/**
 * 平板模式断点常量集中处（设计文档第 6 节）。
 * 用标准 WindowSizeClass 判据，替换旧的 maxWidth > maxHeight 土判据。
 *
 * 批次 H6 修正：**只看宽度**是错的。横屏手机宽度 900+dp（Expanded），高度只有 400dp 左右
 * ——宽度说「这能放三栏」，实际每一栏都竖着伸不开：左列表 + 地图 + 340dp 城市卡挤在一屏，
 * 卡片把地图盖得只剩一条缝，翻年看图没地方落（真机截图实证）。
 * 三栏布局要的是**竖向空间**，所以高度 Compact 一律退回单栏。
 */
object AdaptiveSpec {
    /** 左列表面板宽度（Expanded 三栏，宽屏）。 */
    val ListPaneWidth = 288.dp

    /** 折叠屏/中宽窗口用的列表宽度——600dp 窗口里 288dp 会占近一半，收窄到 232dp。 */
    val ListPaneWidthMedium = 232.dp

    /** 导航轨道宽度。 */
    val RailWidth = 68.dp

    /** 右侧探索工作台宽度（Expanded 平板：保证 1024dp 屏与左折叠条+侧轨并存时主地图 ≥ 55%）。 */
    val ExplorePaneWidth = 362.dp

    /** 折叠屏/中宽窗口的探索工作台宽度——600dp 屏上若用 360dp 会把主地图压到不足三成。 */
    val ExplorePaneWidthMedium = 268.dp

    /**
     * 列表宽度随窗口宽度走：320dp 在 1024dp 屏上占近四成，在 600dp 折叠屏上更是过半。
     * 配合 AppState.listPaneCollapsed（可整列收起），让地图始终保有主视野。
     */
    fun listPaneWidth(size: WindowSizeClass): androidx.compose.ui.unit.Dp =
        if (size.widthSizeClass == WindowWidthSizeClass.Medium) ListPaneWidthMedium else ListPaneWidth

    fun explorePaneWidth(width: WindowWidthSizeClass): androidx.compose.ui.unit.Dp =
        if (width == WindowWidthSizeClass.Medium) ExplorePaneWidthMedium else ExplorePaneWidth

    fun explorePaneWidth(size: WindowSizeClass): androidx.compose.ui.unit.Dp =
        explorePaneWidth(size.widthSizeClass)

    /**
     * 给定窗口总宽度与左右栏开关状态，计算中央主地图的剩余视口占比（0f..1f）。
     * 保证折叠屏（600dp）开探索栏时地图占比 ≥ 40%，平板（1024dp）≥ 55%。
     */
    fun mapRemainingRatio(
        totalWidthDp: Float,
        widthClass: WindowWidthSizeClass,
        listCollapsed: Boolean,
        exploreOpen: Boolean,
    ): Float {
        if (totalWidthDp <= 0f) return 0f
        val listW = if (listCollapsed) 0f else {
            if (widthClass == WindowWidthSizeClass.Medium) ListPaneWidthMedium.value else ListPaneWidth.value
        }
        val exploreW = if (exploreOpen) explorePaneWidth(widthClass).value else 0f
        val remaining = (totalWidthDp - RailWidth.value - listW - exploreW).coerceAtLeast(0f)
        return remaining / totalWidthDp
    }

    /**
     * 单栏（手机式）判据：宽度不够**或**高度不够。
     *
     * 高度这一半不能省：Material 的宽度断点只回答「横向能放几栏」，不回答「那一栏能不能竖着
     * 排下内容」。横屏手机是宽而扁——宽度 Expanded、高度 Compact，按宽度判会进三栏，
     * 而三栏里没有任何一栏拿得到能用的高度。反过来，矮窗口里的「平板」同理。
     */
    fun isSinglePane(size: WindowSizeClass): Boolean =
        isSinglePane(size.widthSizeClass, size.heightSizeClass)

    /** 同上，纯枚举版：便于单测直接喂各种组合，不必构造 WindowSizeClass。 */
    fun isSinglePane(width: WindowWidthSizeClass, height: WindowHeightSizeClass): Boolean =
        width == WindowWidthSizeClass.Compact || height == WindowHeightSizeClass.Compact

    /**
     * 宽而扁：宽度已经够多栏，高度却只有一格——横屏手机、上下分屏。
     * 这类窗口仍走单栏，但导航要换成左侧侧轨：411dp 高的屏上，底部导航栏一占就是 80dp
     * （近两成），把本来就紧张的高度再切一刀；侧轨花的是横向的富余。
     */
    fun isWideShort(width: WindowWidthSizeClass, height: WindowHeightSizeClass): Boolean =
        height == WindowHeightSizeClass.Compact && width != WindowWidthSizeClass.Compact

    fun isWideShort(size: WindowSizeClass): Boolean =
        isWideShort(size.widthSizeClass, size.heightSizeClass)

    /** 竖向只有一格（<480dp）：横屏手机、上下分屏、小屏横置。 */
    fun isShortHeight(size: WindowSizeClass): Boolean =
        size.heightSizeClass == WindowHeightSizeClass.Compact
}
