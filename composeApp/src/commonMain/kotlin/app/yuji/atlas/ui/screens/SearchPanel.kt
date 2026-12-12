package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState

/**
 * 地图左上角的搜索：收拢的胶囊 → 展开的输入框 → 就地结果浮层。
 *
 * 批次 H14 从 `MapScreenContent` 里整段搬出来，**为了能同屏验一次**：H12 的
 * `SearchOverlayTest` 只渲染了浮层、喂的是 `repo.searchAll(tr("长安"))` 的结果，
 * 中间那条「输入框 → onValueChange → searchAll → 浮层」的胶水从来没有被跑过
 * （H13 报告 §六.2 把它记为诚实边界）。搬出来之后可以挂上真实输入框、
 * 真实打字进去，断言浮层写的是「长安（今 西安）」。
 *
 * 注意：状态（收拢/展开、查询词、未找到）本来就只属于这一块，搬出来没有
 * 「状态上移」的副作用；`MapScreenContent` 那一层不需要知道搜索框开没开。
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SearchPanel(
    state: AppState,
    initialExpanded: Boolean = false,
    onDismiss: (() -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    var miss by remember { mutableStateOf(false) }
    var expanded by remember(initialExpanded) { mutableStateOf(initialExpanded) }

    fun reset() {
        query = ""
        miss = false
        if (onDismiss != null) {
            onDismiss()
        } else {
            expanded = false
        }
    }

    // 交互 L1：抽出搜索动作，空查询给提示；接 IME 回车键。
    fun doSearch() {
        if (query.isBlank()) {
            miss = true
            return
        }
        // 批次 H12：有明确城池命中就直接开卡（老用户已经形成的肌肉记忆），
        // 没有就留在浮层里让人自己挑——不再一律「未找到」。
        val hit = state.searchPlace(query)
        miss = !hit
        if (hit && onDismiss != null) reset()
    }

    // 批次 H12：输入即搜。757 条大事 + 87 城 + 148 人（含已启用扩展包），四组各取前 6。
    val results = remember(query, state.packRevision) {
        if (query.isBlank()) null else state.repo.searchAll(query)
    }

    // 真机：230dp 的空输入框常年杵在地图中央偏左，placeholder 折成两行、
    // 「找」浮在框里——首屏最显眼的控件是个空盒子。默认收成一枚搜索胶囊，
    // 点开才展开输入（ExpandableSearch），搜索框只在要用时占地方。
    if (!expanded) {
        Surface(
            onClick = { expanded = true },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SearchGlyph()
                Text(state.text("搜索"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it; miss = false },
            placeholder = { Text(state.text("搜地名/人物"), style = MaterialTheme.typography.bodySmall) },
            modifier = Modifier.width(232.dp),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            keyboardActions = KeyboardActions(onSearch = { doSearch() }, onDone = { doSearch() }),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { doSearch() }) { Text(state.text("找")) }
                    TextButton(onClick = { reset() }) { Text("×") }
                }
            },
        )
    }

    // 批次 H12：浮层展开时，返回键必须先收起浮层。
    // 没有这一行时，真机上按返回键会**直接退出 App**——读屏用户在浮层里
    // 想退回地图，结果把应用关了。（H12 真机手测发现，原计划没有这一条。）
    androidx.compose.ui.backhandler.BackHandler(enabled = expanded) { reset() }

    // 批次 H12：结果浮层。做成就地展开而不新开一页，是因为平板右栏只认
    // Selection、列表类 Sheet 在平板上没有位子——搜索必须两端都能用。
    if (expanded && results != null) {
        SearchOverlay(state, results) { reset() }
    }
    if (miss) {
        Text(
            if (query.isBlank()) state.text("请输入地名") else state.text("未找到「{0}」", query),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * 搜索放大镜：手画两笔（圆环 + 手柄），不引 `material-icons-extended`（那个包 3MB+）。
 * 颜色写死 `0xFF6B6152`（墨褐）而不是取 token：它是图例里最小的一枚符号，
 * 跟数字/箭头一类 pencil icon 同一档，跟着 onSurfaceVariant 会偏绿。
 */
@Composable
internal fun SearchGlyph() {
    androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
        val r = size.minDimension * 0.30f
        val c = Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(color = Color(0xFF6B6152), radius = r, center = c, style = Stroke(width = size.minDimension * 0.11f))
        drawLine(
            color = Color(0xFF6B6152),
            start = Offset(c.x + r * 0.75f, c.y + r * 0.75f),
            end = Offset(size.width * 0.95f, size.height * 0.95f),
            strokeWidth = size.minDimension * 0.11f,
        )
    }
}
