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
import app.yuji.atlas.ui.components.JacketNumberedRow
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader
import app.yuji.atlas.ui.components.PaperCard

/**
 * 舆图寻址小游戏（v0.4 轻邀请卡直达开局）：
 * 去掉大段厚重黑框说明书墙，首屏直达「开始挑战」，计分与封官规则收进右上角轻弹窗。
 */
@Composable
fun QuizScreen(state: AppState) {
    var started by remember { mutableStateOf(false) }
    var showRules by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<QuizEngine.Answer?>(null) }
    var lastPin by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var answeredTarget by remember { mutableStateOf<List<Double>?>(null) }
    var answeredReveal by remember { mutableStateOf<String?>(null) }
    val mapSnapshot = remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    LaunchedEffect(Unit) {
        state.repo.snapshots().firstOrNull()?.let { meta ->
            mapSnapshot.value = state.repo.loadSnapshot(meta.name).getOrNull()
        }
    }
    val quiz = state.quiz
    LaunchedEffect(quiz.round) {
        if (quiz.round > 0) {
            answer = null; lastPin = null; answeredTarget = null; answeredReveal = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                JacketTabHeader(tr("舆图寻址"), "隐去地名，凭山川直觉扎针，按距离算分封官", "寻")
            }
            if (!started) {
                TextButton(
                    onClick = { showRules = true },
                    modifier = Modifier.padding(end = 12.dp),
                ) {
                    Text(state.text("计分"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        if (!started) {
            val begin = {
                quiz.start(); started = true; answer = null; lastPin = null
                answeredTarget = null; answeredReveal = null
            }
            Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 首屏朱砂邀请卡：一屏直达开局
                PaperCard(Modifier.fillMaxWidth(), highlighted = true) {
                    Text(
                        state.text("标准局 · 10 题定品级"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        state.text("从 214 张疆域快照里随机取 10 处古地名"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        state.text("只给古地名与山河线索，不剧透今名；按落点到目标的大圆距离给分封官。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = begin,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) { Text(state.text("开始挑战（10 题）")) }
                }

                // 轻宣纸玩法三步
                PaperCard(Modifier.fillMaxWidth()) {
                    JacketSectionTitle(tr("玩法"), "一局三步", horizontalPadding = 0.dp)
                    JacketNumberedRow(tr("一"), "读题", "只给古地名与山河线索，不剧透今名")
                    JacketNumberedRow(tr("二"), "扎针", "在疆域图上点出你判断的位置")
                    JacketNumberedRow(tr("三"), "揭晓", "看实际距离、得分与目标方位")
                }
                Spacer(Modifier.height(8.dp))
            }
        } else if (quiz.isFinished()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PaperCard(Modifier.padding(24.dp), highlighted = true) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(state.text("封官：${quiz.rank()}"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text(state.text("总分 ${quiz.score()} / 100"), style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { quiz.start(); answer = null; lastPin = null; answeredTarget = null; answeredReveal = null }) {
                            Text(state.text("再来一局"))
                        }
                    }
                }
            }
        } else {
            PaperCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), highlighted = true) {
                Text(
                    state.text("第 ${quiz.questionNumber()} / ${quiz.totalQuestions()} 题"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(quiz.current()?.prompt ?: "", style = MaterialTheme.typography.titleMedium)
            }

            Box(Modifier.fillMaxSize().weight(1f)) {
                AtlasMapView(
                    snapshot = mapSnapshot.value,
                    ghost = null,
                    markers = emptyList(),
                    onMarkerClick = {},
                    onMapClick = if (answer == null) {{ lon, lat ->
                        lastPin = lon to lat
                        answeredTarget = quiz.current()?.target
                        answeredReveal = quiz.current()?.reveal
                        answer = quiz.answer(listOf(lon, lat))
                    }} else null,
                    showMarkers = false,
                )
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
                            if (answeredReveal != null) {
                                Text(answeredReveal!!, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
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

    if (showRules) {
        AlertDialog(
            onDismissRequest = { showRules = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(state.text("计分"), color = MaterialTheme.colorScheme.primary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        tr("按你落点到目标的大圆距离给分：50 公里内 10 分，150 公里内 8 分，")
                            + "300 公里内 6 分，600 公里内 4 分，1000 公里内 2 分，再远不得分。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    RankRow("90 — 100", "太史令 · 舆图")
                    RankRow("70 — 89", "司空 · 图籍")
                    RankRow("50 — 69", "州郡从事")
                    RankRow("30 — 49", "县丞 · 舆图")
                    RankRow("0 — 29", "书吏 · 见习")
                }
            },
            confirmButton = {
                TextButton(onClick = { showRules = false }) { Text(state.text("关闭")) }
            },
        )
    }
}

@Composable
private fun RankRow(range: String, rank: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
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
