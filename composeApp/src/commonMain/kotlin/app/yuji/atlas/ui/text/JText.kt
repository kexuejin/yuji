package app.yuji.atlas.ui.text

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

/**
 * 会翻译的 [androidx.compose.material3.Text]。
 *
 * 为什么要有它：全站 450 条文案、34 个文件，逐个调用点包 `state.text(...)`
 * 试过两次，第一次 443 处里只有 140 处包得动（私有 Composable 拿不到 state），
 * 第二次用正则批量包在跨行模板串上翻车。与其和语法较劲，不如把收口放在
 * **渲染层**：文件顶部写一行 `import app.yuji.atlas.ui.text.Text`，
 * 这个文件里所有 `Text("中文")` 就都经过 [LocalTranslate] 了，调用点一个字不改。
 *
 * 显式 import 优先于 `import androidx.compose.material3.*` 的通配导入，
 * 所以只要在文件里加这一行就生效，去掉这一行就退回原样——可逐文件回滚。
 *
 * 参数表照抄 Material3 的 Text，少一个参数就会在编译期暴露，不会静默丢样式。
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    MaterialText(
        text = LocalTranslate.current(text),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style,
    )
}
