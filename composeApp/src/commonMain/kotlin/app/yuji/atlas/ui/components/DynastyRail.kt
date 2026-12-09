package app.yuji.atlas.ui.components

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 横屏的朝代入口。
 *
 * 横屏不画书脊：屏幕只有 365dp 高，扣掉年份卡与滑轨后，十四朝里最短的秦只剩 1px——
 * 把竖带照搬过去是一排看不见的刻度。横着放就不同了：900dp 宽、十四朝每朝 57dp，
 * 「南北朝」三个字写得下。所以横屏把「一眼看全十四朝、点一朝进那一朝」这件事
 * 从竖带挪到横带：入口不丢，形状跟着屏幕走。
 *
 * 等宽而不是按年数加权：这里的主要用途是**点**，等宽才有稳定的命中区；
 * 年数权重由下方滑轨（按年份线性映射）负责表达。
 */
@Composable
fun DynastyRail(
    currentName: String,
    viewRange: IntRange,
    yearRange: IntRange,
    onPick: (Int) -> Unit,
    translate: (String) -> String = { it },
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val fullView = viewRange.first <= yearRange.first && viewRange.last >= yearRange.last

    BoxWithConstraints(modifier.fillMaxWidth().height(30.dp)) {
        val segment = maxWidth / ChronicleData.dynasties.size
        val availablePx = with(density) { (segment - 4.dp).toPx().coerceAtLeast(0f) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ChronicleData.dynasties.forEachIndexed { index, dynasty ->
                val selected = dynasty.name == currentName
                val realEnd = ChronicleData.endOf(index, yearRange)
                val inWindow = dynasty.fromYear in viewRange ||
                    realEnd in viewRange ||
                    (dynasty.fromYear < viewRange.first && realEnd > viewRange.last)
                // 放得下整名就写整名：横带的意义正是把这几个两字、三字的朝名写全
                val shown = translate(dynasty.name)
                val fits = measurer.measure(shown, style).size.width <= availablePx
                val label = if (fits) shown else shown.first().toString()
                Box(
                    Modifier.weight(1f).padding(horizontal = 1.dp)
                        .semantics { contentDescription = "进入${dynasty.name}" }
                        .clickable { onPick(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = style,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            selected -> primary
                            !fullView && !inWindow -> muted.copy(alpha = 0.35f)
                            else -> muted
                        },
                    )
                }
            }
        }
    }
}
