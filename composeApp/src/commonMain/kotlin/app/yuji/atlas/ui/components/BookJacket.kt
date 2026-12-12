package app.yuji.atlas.ui.components

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.theme.paperFibers

/**
 * 书衣年谱 · 册页外观组件（定稿方向的设计语言原语）。
 *
 * 全部颜色走 MaterialTheme token，不在组件里硬编码色值（继承「颜色只走主题变量」门禁）。
 * 这些原语供主页签与二级页共用，保证「每一个详情都像翻开的一页线装书」。
 */

/**
 * 回字双线框：外框 + 内框，像线装书的版心。
 * 2026-12-03 批次 C：内框改用 InkFaint 墨阶 token（不再用 onSurface.copy(alpha)——
 * 半透明叠在动态底色上对比度不可控），并在框内铺一层确定性宣纸纤维纹理。
 */
@Composable
fun JacketFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .paperFibers()
            .border(2.dp, MaterialTheme.colorScheme.onSurface)
            .padding(4.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline)
            .padding(6.dp),
    ) {
        content()
    }
}

/** 竖排题签：逐字成行，模拟线装书封面题签（中文逐字竖排）。 */
@Composable
fun VerticalTitle(
    text: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = text.map { "$it\n" }.joinToString(""),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            lineHeight = MaterialTheme.typography.headlineMedium.lineHeight,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** 朱砂方印：点缀在册页角落的印章（默认「史」字）。 */
@Composable
fun SealStamp(
    text: String = "史",
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(26.dp)
            .border(1.dp, MaterialTheme.colorScheme.primary)
            .rotate(-4f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** 册页水印：大字淡墨，铺在版心底层（不可点击、不可聚焦）。 */
@Composable
fun JacketWatermark(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.displayLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxSize().alpha(0.05f),
        textAlign = TextAlign.Center,
    )
}

/** 朱砂细线 + 印点：年份/标题上方的装饰线（年份卡签名物件的组成）。 */
@Composable
fun CinnabarRule(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(width = 48.dp, height = 1.dp)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
    )
}

/**
 * 主页签统一题头（书衣化）：左侧一枚竖排朱砂题签印 + 右侧文楷标题 + 朱砂细线 + 副题。
 *
 * 供人物/专题/寻址/古琴/设置五页共用，让每个 tab 都像翻开线装书的一卷，
 * 而不是通用 Material 列表页。颜色全走主题 token；只做外观，不碰各页功能。
 */
@Composable
fun JacketTabHeader(
    title: String,
    subtitle: String,
    sealChar: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 竖排题签：朱砂细框 + 单字，像卷轴书签
        Box(
            Modifier
                .widthIn(min = 30.dp)
                .height(58.dp)
                .border(1.dp, MaterialTheme.colorScheme.primary)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = sealChar,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.size(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary)
            CinnabarRule(Modifier.padding(vertical = 4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 章节小标题（朱砂短竖线 + 文楷标题 + 可选计数）。
 *
 * 为什么不用 Material 的默认标题：五个页签此前是 ListItem 直排，章节之间只靠字号差，
 * 长滚动时读者分不清「在哪一节」。加一条朱砂竖线，和编年带/年份卡的签名色呼应。
 */
@Composable
fun JacketSectionTitle(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val translate = app.yuji.atlas.ui.text.LocalTranslate.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 16.dp)
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(translate(title), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(translate(trailing), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 紧凑输入框（书衣口径）：48dp 高、圆角、米色底、细边，占位符单行省略。
 *
 * 为什么替换 OutlinedTextField：Material 默认描边框在宣纸底上是整屏最重的一组线条，
 * 而 search 只是页首的次要控件——实测人物页/设置页各被一个 70dp+ 的空框占掉一大块，
 * 看起来像没填完的表单。这里改成与舆图「搜地名」胶囊同一档的视觉重量。
 */
@Composable
fun JacketField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 4,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val shape = MaterialTheme.shapes.large
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(horizontal = 14.dp, vertical = if (singleLine) 0.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(8.dp)) }
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = maxLines,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

/**
 * 编号条目（一/二/三 + 标题 + 说明）：玩法、计分这类需要「读得懂」的段落。
 *
 * 用汉字序号而不是 ①②③：这套界面的签名就是竖排汉字题签，数字要跟着书的语气走。
 */
@Composable
fun JacketNumberedRow(
    index: String,
    title: String,
    desc: String,
    modifier: Modifier = Modifier,
) {
    val translate = app.yuji.atlas.ui.text.LocalTranslate.current
    Row(
        modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                .padding(1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(index, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(translate(title), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface)
            Text(translate(desc), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
