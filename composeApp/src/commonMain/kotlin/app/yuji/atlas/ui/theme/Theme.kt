package app.yuji.atlas.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/**
 * 宣纸设色主题。所有颜色走主题 token，禁止在 UI 组件里硬编码色值（质量门禁）。
 * 参考江山时序古舆图：羊皮纸底、墨色文字、朱砂强调。
 */
object AtlasColors {
    val Paper = Color(0xFFEDE3CF)          // 宣纸底
    val PaperDark = Color(0xFF2B2620)      // 深色模式底
    val Ink = Color(0xFF2A2622)            // 墨
    val InkSoft = Color(0xFF6B6155)        // 淡墨
    val Cinnabar = Color(0xFFA83B24)       // 朱砂（强调/年份/图钉）
    val CinnabarSoft = Color(0xFFC96A50)
    val Jade = Color(0xFF4A7C59)           // 青（疆域兜底色/成功）
    val Water = Color(0xFF5B7F96)          // 黛青（河流/湖泊）——舆图里水系只能是这个色系，
                                           // 用 Jade 会和疆域混成一团，用 Cinnabar 又抢朱砂的强调位。
    val Neighbor = Color(0xFFA87A4C)       // 邻邦陆块淡赭（上游 polity.neighbor 的 rgba(168,122,76)）
    val Gold = Color(0xFFB08D3F)           // 赭金（边框/年号）
    val Surface = Color(0xFFF5EEDC)
    val SurfaceVariant = Color(0xFFE5D9C0)
    val Error = Color(0xFFA83224)
    val OnPaper = Color(0xFF2A2622)
    val OnPaperDark = Color(0xFFEDE3CF)

    // 2026-12-03 批次 C（超越网页版）：补齐墨色层次。
    // 之前只有 Ink / InkSoft 两级，于是所有「次要信息」都用 onSurface.copy(alpha=…) 临时调——
    // 半透明叠在动态底（地图/晕渲）上对比度不可控，同一层级在不同页面深浅不一。
    // 这里给足四级墨 + 纸面高光/暗纤维，UI 直接用 token，不再撒 alpha。
    val InkMuted = Color(0xFF8A7E6C)       // 三级墨：说明文/副标题/计数
    val InkFaint = Color(0xFFB5A88F)       // 四级墨：占位符/分隔线/禁用态
    val Shade = Color(0xFF221E18)          // 纸面暗纤维（宣纸纹理的深色纹路）
    val Highlight = Color(0xFFFBF5E7)      // 纸面高光（纹理亮纹 + 卡片提亮）
    /** 多人并看轨道色：只从既有主题 token 取，超过 6 人循环，禁止 UI 里硬编码新色。 */
    val MultiTrackPalette = listOf(Cinnabar, Jade, Gold, Ink, CinnabarSoft, InkSoft)
}

private val LightScheme = lightColorScheme(
    primary = AtlasColors.Cinnabar,
    onPrimary = Color.White,
    primaryContainer = AtlasColors.CinnabarSoft,
    // 批次 C：NavigationBar 选中指示器默认取 secondaryContainer —— 不填就是 Material 基线紫，
    // 在宣纸底上是一块突兀的淡紫（真机一眼可见）。这里收进朱砂淡底。
    secondaryContainer = Color(0xFFF3DDD4),
    onSecondaryContainer = AtlasColors.Cinnabar,
    secondary = AtlasColors.Jade,
    tertiary = AtlasColors.Gold,
    background = AtlasColors.Paper,
    onBackground = AtlasColors.Ink,
    surface = AtlasColors.Surface,
    onSurface = AtlasColors.Ink,
    surfaceVariant = AtlasColors.SurfaceVariant,
    onSurfaceVariant = AtlasColors.InkMuted,
    // 批次 C2：Material3 1.9 的 NavigationBar / ModalBottomSheet / Menu 等默认取 surfaceContainer*
    // 一族，不填就落到 Material 基线色（淡紫 #F3EDF7）——真机上「底栏和抽屉一圈淡紫」就是这么来的。
    // 这里用宣纸色阶显式填满五级，UI 再也不用逐个组件覆盖 containerColor。
    surfaceContainerLowest = Color(0xFFFCF7EA),
    surfaceContainerLow = AtlasColors.Surface,
    surfaceContainer = Color(0xFFEFE6D2),
    surfaceContainerHigh = Color(0xFFE9DEC7),
    surfaceContainerHighest = AtlasColors.SurfaceVariant,
    surfaceDim = Color(0xFFE3D8C1),
    surfaceBright = Color(0xFFFDF9EF),
    outline = AtlasColors.InkFaint,
    outlineVariant = AtlasColors.InkFaint,
    surfaceTint = AtlasColors.Cinnabar,
    error = AtlasColors.Error,
)

private val DarkScheme = darkColorScheme(
    primary = AtlasColors.CinnabarSoft,
    onPrimary = Color.White,
    // UX L3：补齐深色容器对，避免时间轴胶囊沿用 Material 默认紫色
    primaryContainer = Color(0xFF6B2E1E),
    onPrimaryContainer = Color(0xFFFFEDE3),
    secondaryContainer = Color(0xFF5A2C21),
    onSecondaryContainer = Color(0xFFFFD9CB),
    secondary = AtlasColors.Jade,
    tertiary = AtlasColors.Gold,
    background = AtlasColors.PaperDark,
    onBackground = AtlasColors.OnPaperDark,
    surface = Color(0xFF382F27),
    onSurface = AtlasColors.OnPaperDark,
    surfaceVariant = Color(0xFF4A4034),
    onSurfaceVariant = Color(0xFFC4B8A4),
    surfaceContainerLowest = Color(0xFF1C1814),
    surfaceContainerLow = AtlasColors.PaperDark,
    surfaceContainer = Color(0xFF332C24),
    surfaceContainerHigh = Color(0xFF3C332A),
    surfaceContainerHighest = Color(0xFF463C31),
    surfaceDim = Color(0xFF221E19),
    surfaceBright = Color(0xFF4A4036),
    error = AtlasColors.Error,
)

// 界面视觉精修 · 形状系统（设计第 2 节）：小圆角宣纸纸片感，不再是 Material 默认大圆角
val AtlasShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),   // 按钮：方正如印章
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),       // 卡片：宣纸纸片
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

// 间距系统（设计第 2 节）：统一节奏，组件不再随手填 padding
object AtlasSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
}

/**
 * 宣纸纤维纹理（批次 C）。之前所有「纸」只是一块纯色 #EDE3CF，看起来像塑料板——
 * 真实宣纸有纤维与云斑。这里用**固定种子**的确定性伪随机画 120 根短纤维 + 40 个云斑，
 * 同一尺寸每次渲染完全一致（golden 采集要求确定性，不能用默认随机源）。
 * 深色模式下交换纤维/高光方向，避免在深底上出现「白毛」。
 */
@Composable
fun Modifier.paperFibers(): Modifier {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val fiber = if (dark) AtlasColors.Highlight else AtlasColors.Shade
    val glow = if (dark) AtlasColors.Shade else AtlasColors.Highlight
    return drawBehind {
        val rnd = Random(0x5A17)
        val w = size.width
        val h = size.height
        val unit = (size.minDimension / 700f).coerceAtLeast(0.6f)
        repeat(120) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val len = (2f + rnd.nextFloat() * 9f) * unit
            val dx = (rnd.nextFloat() - 0.5f) * 6f
            drawLine(
                color = fiber.copy(alpha = 0.05f + rnd.nextFloat() * 0.07f),
                start = Offset(x, y),
                end = Offset((x + dx).coerceIn(0f, w), (y + len).coerceIn(0f, h)),
                strokeWidth = 0.7f + rnd.nextFloat() * 0.7f,
            )
        }
        repeat(40) {
            drawCircle(
                color = glow.copy(alpha = 0.06f + rnd.nextFloat() * 0.06f),
                radius = (0.7f + rnd.nextFloat() * 2.2f) * unit,
                center = Offset(rnd.nextFloat() * w, rnd.nextFloat() * h),
            )
        }
    }
}

/**
 * 手动主题覆盖（null=跟随系统，true=深色墨韵，false=浅色宣纸）。
 * 由 AtlasApp 持有并注入，设置页读写；不落盘，重启回到跟随系统。
 */
val LocalThemeMode = staticCompositionLocalOf<MutableState<Boolean?>?> { null }

@Composable
fun AtlasTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = atlasTypography(),
        shapes = AtlasShapes,
        content = content,
    )
}
