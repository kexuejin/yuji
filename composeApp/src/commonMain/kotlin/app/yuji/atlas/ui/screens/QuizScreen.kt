package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.QuizEngine
import app.yuji.atlas.map.AtlasMapView
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.CinnabarRule
import app.yuji.atlas.ui.components.JacketFrame
import app.yuji.atlas.ui.components.JacketNumberedRow
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader

/**
 * 舆图寻址小游戏：隐去地名，在地图上盲猜扎针，按距离算分封官。
 * review P1-9 修复：从经纬度文本框改为真实地图点选（showMarkers=false 隐藏答案）。
 */
@Composable
fun QuizScreen(state: AppState) {
    var started by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<QuizEngine.Answer?>(null) }
    var lastPin by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var answeredTarget by remember { mutableStateOf<List<Double>?>(null) }  // UX M5：保留刚答那题的目标方位
    var answeredReveal by remember { mutableStateOf<String?>(null) }  // 揭晓才显示今名（题干不剧透）
    // UX H0-a：分片懒加载后 snapshots() 只有元信息，必须 loadSnapshot 才有几何——否则地图空白
    val mapSnapshot = remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    LaunchedEffect(Unit) {
        state.repo.snapshots().firstOrNull()?.let { meta ->
            mapSnapshot.value = state.repo.loadSnapshot(meta.name).getOrNull()
        }
    }
    val quiz = state.quiz
    // 重开新局必须清掉上一局的答案/揭晓卡，否则上一题今名会残留露出（等于剧透）
    LaunchedEffect(quiz.round) {
        if (quiz.round > 0) {
            answer = null; lastPin = null; answeredTarget = null; answeredReveal = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        JacketTabHeader(tr("舆图寻址"), "隐去地名，凭山川直觉扎针，按距离算分封官", "寻")

        if (!started) {
            // 落地页此前只有一个居中的开始按钮，整屏空场——用户第一眼看到的是「没做完」。
            // 现改成两页册页：玩法三步 + 计分封官表，让规则在开局前就读得懂。
            val begin = {
                quiz.start(); started = true; answer = null; lastPin = null
                answeredTarget = null; answeredReveal = null
            }
            Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                JacketFrame(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        JacketSectionTitle(tr("玩法"), "一局三步", horizontalPadding = 8.dp)
                        JacketNumberedRow(tr("一"), "读题", "只给古地名与山河线索，不剧透今名")
                        JacketNumberedRow(tr("二"), "扎针", "在疆域图上点出你判断的位置")
                        JacketNumberedRow(tr("三"), "揭晓", "看实际距离、得分与目标方位")
                    }
                }
                JacketFrame(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                        JacketSectionTitle(tr("计分"), "每局 10 题 · 满分 100", horizontalPadding = 8.dp)
                        Text(
                            tr("按你落点到目标的大圆距离给分：50 公里内 10 分，150 公里内 8 分，")
                                + "300 公里内 6 分，600 公里内 4 分，1000 公里内 2 分，再远不得分。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        JacketSectionTitle(tr("封官"), "按总分定品级", horizontalPadding = 8.dp)
                        RankRow("90 — 100", "太史令 · 舆图")
                        RankRow("70 — 89", "司空 · 图籍")
                        RankRow("50 — 69", "州郡从事")
                        RankRow("30 — 49", "县丞 · 舆图")
                        RankRow("0 — 29", "书吏 · 见习")
                    }
                }
                Text(state.text("每局从 214 张疆域快照里随机取 10 处古地名"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = begin,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(state.text("开始挑战（10 题）")) }
                Spacer(Modifier.height(8.dp))
            }
        } else if (quiz.isFinished()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(state.text("封官：${quiz.rank()}"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Text(state.text("总分 ${quiz.score()} / 100"), style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { quiz.start(); answer = null; lastPin = null; answeredTarget = null; answeredReveal = null }) { Text(state.text("再来一局")) }
                }
            }
        } else {
            // 题目条
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(state.text("第 ${quiz.questionNumber()} / ${quiz.totalQuestions()} 题"),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(quiz.current()?.prompt ?: "", style = MaterialTheme.typography.titleMedium)
                }
            }

            // 盲猜地图：隐藏所有地标，点击任意位置扎针
            Box(Modifier.fillMaxSize().weight(1f)) {
                AtlasMapView(
                    snapshot = mapSnapshot.value,
                    ghost = null,
                    markers = emptyList(),
                    onMarkerClick = {},
                    // 交互 S3：答完题后禁用地图点击，防止误触静默吞掉下一题（同步平板守卫）
                    onMapClick = if (answer == null) {{ lon, lat ->
                        lastPin = lon to lat
                        // 先存目标与揭晓文案再答题（answer 会推进 idx）
                        answeredTarget = quiz.current()?.target
                        answeredReveal = quiz.current()?.reveal
                        answer = quiz.answer(listOf(lon, lat))
                    }} else null,
                    showMarkers = false,
                )
                // 落点标记 + 结果反馈（浮在地图上）
                // 批次A7：揭晓卡片弹入——扎针与「出结果」之间原本是瞬间替换，像页面闪了一下，
                // 给一个自下而上的短促入场才像「揭晓」。用 graphicsLayer 驱动（Box 作用域内
                // 没有 ColumnScope 的 AnimatedVisibility 扩展，避免作用域歧义）。
                val reveal by animateFloatAsState(
                    targetValue = if (answer != null) 1f else 0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "quizReveal",
                )
                answer?.let {
                    Card(
                        Modifier.align(Alignment.BottomCenter).padding(16.dp)
                            .graphicsLayer {
                                alpha = reveal
                                translationY = (1f - reveal) * 28.dp.toPx()
                                val sc = 0.94f + 0.06f * reveal
                                scaleX = sc
                                scaleY = sc
                            },
                    ) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.text("距目标 ${it.distanceKm.toInt()} km · 得 ${it.points} 分"),
                                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            // 揭晓才给今名：题干只给古名+山河线索，扎针后才揭晓（对齐上游「不剧透今名」）
                            if (answeredReveal != null) {
                                Text(answeredReveal!!, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
                            // UX M5：揭晓目标的大致方位，让「按距离学地理」闭环
                            val target = answeredTarget
                            val pin = lastPin
                            if (target != null && pin != null && target.size >= 2) {
                                val dLon = target[0] - pin.first
                                val dLat = target[1] - pin.second
                                val dir = when {
                                    kotlin.math.abs(dLon) > kotlin.math.abs(dLat) -> if (dLon > 0) "东" else "西"
                                    else -> if (dLat > 0) "北" else "南"
                                }
                                Text(state.text("目标在你落点的${dir}方"), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
                            Button(onClick = { answer = null; lastPin = null; answeredTarget = null; answeredReveal = null }) {
                                Text(if (quiz.isFinished()) "看封官" else "下一题")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 封官品级一行：分数段 + 官名（朱砂细线分隔，像册页里的名录）。 */
@Composable
private fun RankRow(range: String, rank: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(range, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(78.dp))
        CinnabarRule(Modifier.padding(end = 8.dp))
        Text(rank, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface)
    }
}
