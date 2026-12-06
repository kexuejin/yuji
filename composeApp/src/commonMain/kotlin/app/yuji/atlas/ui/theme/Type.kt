package app.yuji.atlas.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.Font
import app.yuji.atlas.generated.resources.Res
import app.yuji.atlas.generated.resources.lxgw_subset

/**
 * 界面视觉精修 · 排版系统（设计文档 2026-11-24 第 1 节）。
 * 文楷用于年份/标题/引导（古风签名感），正文/注释用系统无衬线（长文可读性）。
 * 文楷子集由 tools/build-data/subset_font.py 生成，OFL-1.1 授权。
 *
 * 2026-12-03 批次 C（超越网页版）：中文排版参数。
 * Material 默认 Latin 行高（约 1.25em）是给拉丁字母设计的，中文方块字按这个行距会「挤」——
 * 网页版排版更松（Serif + 1.7 行高），这也是它读起来更「书」的原因之一。这里把
 * 正文/标签的行高提到约 1.6-1.75em，标题按字号递减收紧；并给正文补 0.1-0.15sp 字距，
 * 小字号中文才不会糊成一团（12sp 尤其明显）。
 * 注意：改行高会改变所有页面的文本块高度，golden 基准必须重录（见批次 C 报告）。
 */
@Composable
fun atlasTypography(): Typography {
    val wenkaiFont = Font(Res.font.lxgw_subset, weight = FontWeight.Normal)
    return remember(wenkaiFont) {
        val wenkai = FontFamily(wenkaiFont)
        val base = Typography()
        base.copy(
        // 大字号文楷：字距略放开（1.5-2sp），避免大标题「黏」成一排
        displayLarge = base.displayLarge.copy(
            fontFamily = wenkai, fontSize = 40.sp, lineHeight = 52.sp, letterSpacing = 2.sp,
        ),
        displayMedium = base.displayMedium.copy(
            fontFamily = wenkai, fontSize = 36.sp, lineHeight = 48.sp, letterSpacing = 2.sp,
        ),
        displaySmall = base.displaySmall.copy(
            fontFamily = wenkai, fontSize = 34.sp, lineHeight = 46.sp, letterSpacing = 1.5.sp,
        ),
        headlineLarge = base.headlineLarge.copy(
            fontFamily = wenkai, fontSize = 26.sp, lineHeight = 36.sp, letterSpacing = 1.sp,
        ),
        headlineMedium = base.headlineMedium.copy(
            fontFamily = wenkai, fontSize = 24.sp, lineHeight = 34.sp, letterSpacing = 1.sp,
        ),
        headlineSmall = base.headlineSmall.copy(
            fontFamily = wenkai, fontSize = 22.sp, lineHeight = 32.sp, letterSpacing = 0.8.sp,
        ),
        titleLarge = base.titleLarge.copy(
            fontFamily = wenkai, fontSize = 20.sp, lineHeight = 30.sp, letterSpacing = 0.5.sp,
        ),
        titleMedium = base.titleMedium.copy(
            fontSize = 16.sp, lineHeight = 26.sp, letterSpacing = 0.15.sp,
        ),
        titleSmall = base.titleSmall.copy(
            fontSize = 14.sp, lineHeight = 22.sp, letterSpacing = 0.1.sp,
        ),
        // 正文：1.65em 行高，中文长句的呼吸感来源
        bodyLarge = base.bodyLarge.copy(
            fontSize = 16.sp, lineHeight = 26.sp, letterSpacing = 0.15.sp,
        ),
        bodyMedium = base.bodyMedium.copy(
            fontSize = 14.sp, lineHeight = 23.sp, letterSpacing = 0.15.sp,
        ),
        bodySmall = base.bodySmall.copy(
            fontSize = 12.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,   // 设计第1节：11→12sp
        ),
        labelLarge = base.labelLarge.copy(
            fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp,
        ),
        labelMedium = base.labelMedium.copy(
            fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.1.sp,
        ),
        labelSmall = base.labelSmall.copy(
            fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.1.sp,
        ),
        )
    }
}

/**
 * 单段「书页正文」样式：批次 C 新增，给长叙述文本（人物小传/事件正文/史料引文）用。
 * 相对 bodyMedium 再松一档并做首行缩进等宽——中文书籍的段落习惯，网页版正文没有。
 */
fun bookProseStyle(style: TextStyle): TextStyle = style.copy(
    lineHeight = style.fontSize * 1.75f,
    letterSpacing = 0.2.sp,
)
