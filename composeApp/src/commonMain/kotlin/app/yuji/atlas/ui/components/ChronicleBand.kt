package app.yuji.atlas.ui.components

import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.TimelineEngine
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * 书衣年谱 · 编年带（签名物件）。
 *
 * 段高 = 该朝在位年数（秦 15 年细如线，唐/宋/明/清占大块，比例约 1:19）。
 * 当前朝朱砂实点；点段跳到该朝起始年；带内竖直拖动 scrub 年份（按拖动位置落在哪一段、
 * 该段内按比例插值），使「拖年份看疆域重绘」在整个 App 都以同一只手完成。
 *
 * 用 Canvas 按实测高度比例绘制，而不是 Column+weight——后者在 wrap-content 的
 * bottom sheet（高度无上界）里会因 weight 需要有限高度而崩。Canvas 在受限/非受限
 * 高度下都成立，且段高比例精确（与原型 dir-5 一致）。
 *
 * @param compact 手机为窄带。批次H16 起朝代名统一竖排（书脊的本分），
 *                该参数只保留给调用点，不再影响文字排布。
 */
@Composable
fun ChronicleBand(
    timeline: TimelineEngine,
    yearRange: IntRange,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
    width: Dp = 28.dp,
    // 批次4：时间视窗——编年带保留「段高=在位年数」的签名物件语义，
    // 只把点/拖定位结果 clamp 到视窗内（视窗由时间轴双手柄设置）。缺省=整段年范围，兼容旧调用。
    viewRange: IntRange = yearRange,
    // 朝代名是数据（战国/汉/南北朝），界面切繁体时同样要转，所以由调用方传进来。
    translate: (String) -> String = { it },
    // 批次H15：单指点书脊 = 进这一朝（把时间窗设成该朝区间），再点一次退出去。
    // 这是唯一「一根手指就能缩放」的入口——真机上双指捏合捏不动，双击也常常被
    // 系统当成两次单击（adb 两次 input tap 的间隔就超过双击超时）。
    onDynastyPick: (Int) -> Unit = {},
) {
    val dynasties = ChronicleData.dynasties
    // 直接读引擎的可观察年份（TimelineEngine.currentYear 是 mutableStateOf）：
    // 时间轴抽屉/滑块/深链改年份时本组件跟着重组、朱砂当前段实时高亮。
    val year = timeline.year()
    val current = ChronicleData.dynastyForYear(year)
    // 批次A3：换朝时当前段做三次呼吸，作为「换了个时代」的落点提示。
    // 曾经写成「无限循环」——但永不停歇的动画有两个坏处：
    // ①静止页面一直在重绘，golden 采集的稳定性判据（连续截图 md5 相同）永远不成立，整条回归链被卡死；
    // ②编年带是「书脊」这种静态参照物，一直闪反而分心。
    // 所以只在朝代变化时脉冲若干次就停，静止态完全不动。
    val pulseAnim = remember { Animatable(1f) }
    // 性能（2026-12-06 真机实测）：Compose 一帧重绘整棵树——编年带自己只是 26dp 的 Canvas，
    // 但它的动画会连带地图 Canvas 每帧重画（地图单帧 ~30ms）。冷启动时 current.name 从默认值
    // 变成快照朝代，会触发 3 次呼吸 = 2.5 秒连续重绘（实测 70 帧/0.7s），正好和首屏窗口叠加。
    // 冷启动不算「换朝」：只对之后的真实跳变做呼吸；另外首 1 秒内的跳变是数据加载噪声，一并跳过。
    var pulseSeenName by remember { mutableStateOf<String?>(null) }
    val bandStartMark = remember { TimeSource.Monotonic.markNow() }
    LaunchedEffect(current.name) {
        val firstEmission = pulseSeenName == null
        pulseSeenName = current.name
        if (firstEmission || bandStartMark.elapsedNow() < 1.seconds) return@LaunchedEffect
        repeat(3) {
            pulseAnim.animateTo(0.62f, animationSpec = tween(420))
            pulseAnim.animateTo(1f, animationSpec = tween(420))
        }
    }
    // 批次A3：拖拽时整条"书脊"轻微放大——按下有反馈，松手回落。
    var dragging by remember { mutableStateOf(false) }
    val bandScale by animateFloatAsState(
        targetValue = if (dragging) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "bandPress",
    )
    val totalYears = dynasties.sumOf { it.years }.toFloat()
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    // 0.88 时底图地名/地形会透上来，朝代字和地图字叠在一起（真机实测「元」与「阿」重叠）
    val surface = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textMeasurer = rememberTextMeasurer()
    val bandStyle = MaterialTheme.typography.labelSmall
    val onPrimaryColor = onPrimary

    // 批次H11：位置 → 年份（供点击/拖动共用）。算术搬进 ChronicleBandMath（可单测），
    // 这里只把「拉伸坐标」换算成年份并钳在视窗内。k=1（全域）时与旧 yearAt 逐位一致。
    fun yearAt(frac: Float, h: Float): Int =
        ChronicleBandMath.bandYearAt(frac, viewRange, yearRange, h)

    Canvas(
        modifier
            .width(width)
            .graphicsLayer {
                scaleX = bandScale
                scaleY = bandScale
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            .clipToBounds()
            .semantics(mergeDescendants = true) {
                contentDescription = "编年带，当前${current.name}。点朝代跳转，上下拖动可逐年查看疆域。"
                // 批次H16：书脊是一个整块的 Canvas 节点，读屏用户原本只能听到「编年带，当前唐」，
                // 十四朝一个都点不进去。把每一朝作为自定义操作暴露出来，
                // TalkBack 的「操作」菜单里就能逐个「进入某朝」——与点书脊是同一个回调。
                customActions = dynasties.mapIndexed { i, dd ->
                    CustomAccessibilityAction("进入${dd.name}") { onDynastyPick(i); true }
                }
            }
            // 视窗变化后手势的坐标换算也跟着变，所以把 viewRange 作为 key
            .pointerInput(viewRange, yearRange) {
                val h = size.height.toFloat()
                detectTapGestures { offset ->
                    timeline.seek(yearAt((offset.y / h).coerceIn(0f, 1f), h))
                    // 命中哪一行就报哪一行（与绘制同一套算术；窄行不额外扩命中带，见 rowAt 注释）
                    onDynastyPick(ChronicleBandMath.rowAt(offset.y, h))
                }
            }
            .pointerInput(viewRange, yearRange) {
                val h = size.height.toFloat()
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    timeline.seek(yearAt((change.position.y / h).coerceIn(0f, 1f), h))
                }
            },
    ) {
        val h = size.height
        val w = size.width
        // 米纸底衬：编年带是"书脊"，必须和底图区分开，否则压在绿色疆域上读不清朝代字。
        drawRect(
            color = surface,
            size = Size(w, h),
        )
        // 批次H15 真机判定后改回：书脊**永远按全域比例画**，不跟时间窗拉伸。
        // H11 让书脊跟着窗口放大，真机上缩到「秦」时整条带子变成一块实色朱砂——
        // 书脊唯一的职责「一眼看全十四朝、知道自己站在哪」当场失效（用户实测原话：
        // 「缩了之后难看/没用」）。现在窗口只用两件事表达：窗外压暗 + 窗内朱砂高亮。
        val view = viewRange.first..viewRange.last
        // 全域时不染色：否则一进 App 十四条带子全变浅朱砂，"当前朝代"那一条反而没了对比。
        val fullView = view.first <= yearRange.first && view.last >= yearRange.last
        // 两遍画：先铺所有行的底色，再写字。
        // 一遍里「铺下一行底色」会把上一行溢出的字盖掉——五代（53 年，行高 41px）
        // 的字身 47px，画在第一遍里等于被宋的底色刷掉，真机上就是「唐和宋之间空一格」。
        var yb = 0f
        for (d in dynasties) {
            val segH = (d.years / totalYears) * h
            val winStart = ChronicleBandMath.yOf(d.fromYear, yearRange, h)
            val winEnd = ChronicleBandMath.yOf(
                ChronicleData.endOf(ChronicleData.dynasties.indexOf(d), yearRange), yearRange, h,
            )
            val inWindow = winEnd > view.first && winStart < view.last
            val selected = d.name == current.name
            val selAlpha = if (selected) pulseAnim.value else 1f
            val color = when {
                selected -> primary.copy(alpha = selAlpha)
                fullView -> track
                inWindow -> primary.copy(alpha = 0.5f)
                else -> track.copy(alpha = 0.45f)
            }
            if (segH > 0f) {
                drawRect(color = color, topLeft = Offset(0f, yb), size = Size(w, segH))
            }
            yb += segH
        }

        var y = 0f
        for (d in dynasties) {
            val segH = (d.years / totalYears) * h
            val top = y
            val selected = d.name == current.name
            val color = if (selected) onPrimaryColor else labelColor
            // 批次H16：竖排书名试过并否决，数字留在这里免得下一批再试一遍。
            // 真机实测（1080×2400 / 473dpi，书脊高 1451px）：labelSmall 12sp 的字身 51px，
            // 判据 0.68×51 = 34.7px/字 → 南北朝 3 字需要 104.0px，而它那一行只有 103.1px，
            // 差 1px；三国（36.6px）与五代（32.3px）要 69px，差得更远；秦 9px 无解。
            // 为 1px 把系数调到 0.72 会在不同密度上翻来覆去，不如承认几何事实：
            // 26dp 宽的书脊只放得下一个字，剩下的靠年份卡（当前朝）和抽屉里的朝代视窗。
            val shown = translate(d.name)
            val glyph = textMeasurer.measure(shown.first().toString(), style = bandStyle)
            if (segH >= glyph.size.height * 0.68f) {
                drawText(
                    glyph,
                    color = color,
                    topLeft = Offset((w - glyph.size.width) / 2f, top + (segH - glyph.size.height) / 2f),
                )
            } else if (selected && segH >= 2f) {
                // 极短朝代（秦 15 年 / 9px）细如线时画一道短横提示当前位置
                drawRect(
                    color = onPrimaryColor,
                    topLeft = Offset(w * 0.25f, top + segH / 2f - 1f),
                    size = Size(w * 0.5f, 2f),
                )
            }
            y += segH
        }
    }
}
