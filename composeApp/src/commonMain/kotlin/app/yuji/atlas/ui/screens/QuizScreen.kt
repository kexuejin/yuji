package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.QuizEngine
import app.yuji.atlas.map.AtlasMapView
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.CinnabarRule
import app.yuji.atlas.ui.components.JacketNumberedRow
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader
import app.yuji.atlas.ui.components.PaperCard
import app.yuji.atlas.ui.components.PaperIsland

/**
 * 舆图寻址小游戏（v0.4 对齐新原型）：
 * - 首页：今日一题朱砂 Hero 卡 + 标准局（全史随机 / 汉唐关隘专题）+ 轻宣纸玩法三步；
 * - 答题态：全屏沉浸盲猜地图 + 顶部浮动寻址条（带退出）+ 底部浮出揭晓卡。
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
    val dayIndex = remember { (state.timeline.year() + 2026).coerceAtLeast(0) }
    val dailyPreview = remember(dayIndex) { quiz.dailyPreview(dayIndex) }

    fun resetRoundState() {
        answer = null; lastPin = null; answeredTarget = null; answeredReveal = null
    }
    LaunchedEffect(quiz.round) {
        if (quiz.round > 0) resetRoundState()
    }

    Column(Modifier.fillMaxSize()) {
        if (!started) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    JacketTabHeader(tr("舆图寻址"), "隐去地名，凭山川直觉扎针，按距离算分封官", "寻")
                }
                TextButton(
                    onClick = { showRules = true },
                    modifier = Modifier.padding(end = 12.dp),
                ) {
                    Text(state.text("计分"), style = MaterialTheme.typography.labelLarge)
                }
            }

            Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 今日一题朱砂 Hero 卡：一屏直达单题沉浸体验
                PaperCard(Modifier.fillMaxWidth(), highlighted = true) {
                    Text(
                        state.text("今日一题"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = dailyPreview?.prompt?.lineSequence()?.firstOrNull()
                            ?: state.text("从古关隘山川线索中辨认方位"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val clueLine = dailyPreview?.prompt?.lineSequence()?.drop(1)?.joinToString("\n").orEmpty()
                    if (clueLine.isNotBlank()) {
                        Text(
                            text = clueLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            quiz.startDaily(dayIndex)
                            resetRoundState()
                            started = true
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(state.text("开始扎针体验 →")) }
                }

                // 标准局：全史随机 / 汉唐关隘专题
                PaperCard(Modifier.fillMaxWidth()) {
                    Text(
                        state.text("标准局 · 十题定品级"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Surface(
                        onClick = {
                            quiz.start()
                            resetRoundState()
                            started = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(state.text("全史随机（10 题）"), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    state.text("从古关隘题库随机抽取 10 处要冲"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("→", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Surface(
                        onClick = {
                            quiz.startTangHan()
                            resetRoundState()
                            started = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(state.text("汉唐关隘专题"), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    state.text("聚焦关中、丝路与中原咽喉要道"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("→", color = MaterialTheme.colorScheme.primary)
                        }
                    }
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
                        val maxScore = (quiz.totalQuestions() * 10).coerceAtLeast(10)
                        Text(state.text("封官：{0}", state.text(quiz.rank())), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                        Text(state.text("总分 {0} / {1}", quiz.score(), maxScore), style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { started = false; resetRoundState() }) {
                                Text(state.text("返回"))
                            }
                            Button(onClick = { quiz.start(); resetRoundState() }) {
                                Text(state.text("再来一局"))
                            }
                        }
                    }
                }
            }
        } else {
            // 沉浸答题态：全屏盲猜舆图 + 顶部浮动宣纸寻址条 + 底部揭晓卡
            Box(Modifier.fillMaxSize()) {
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
                    quizPin = lastPin,
                    quizTarget = answeredTarget?.takeIf { it.size >= 2 }?.let { it[0] to it[1] },
                    modifier = Modifier.fillMaxSize(),
                )

                // 顶部浮动寻址条（对齐原型 quiz-active-bar）
                PaperIsland(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    borderHighlighted = true,
                    elevation = 6.dp,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val era = state.timeline.currentEra()
                            val eraSuffix = era?.era?.takeIf { it.isNotBlank() }
                                ?.let { " · ${state.text(it)} (${state.timeline.year()})" }
                                .orEmpty()
                            Text(
                                state.text("舆图寻址 · 第 {0} / {1} 题", quiz.questionNumber(), quiz.totalQuestions()) + eraSuffix,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                state.text("退出"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clickable { started = false; resetRoundState() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        val prompt = quiz.current()?.prompt.orEmpty()
                        val promptTitle = prompt.lineSequence().firstOrNull().orEmpty()
                        val promptClue = prompt.lineSequence().drop(1).joinToString(" ")
                        Text(
                            text = state.text("请扎针定址：") + "「$promptTitle」",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (promptClue.isNotBlank()) {
                            Text(
                                text = promptClue,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // 原型 mQuizHint：落针前给操作口径，落针后同一行换成距离/得分回执。
                        Text(
                            text = answer?.let {
                                state.text("落针距目标约 {0} km · 本题 +{1} 分 · 点「下一题」继续", it.distanceKm.toInt(), it.points)
                            } ?: state.text("地名已隐藏 · 凭山河线索，在地图上轻点落针"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val reveal by animateFloatAsState(
                    targetValue = if (answer != null) 1f else 0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "quizReveal",
                )
                answer?.let {
                    PaperIsland(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .graphicsLayer {
                                alpha = reveal
                                translationY = (1f - reveal) * 28.dp.toPx()
                                val sc = 0.94f + 0.06f * reveal
                                scaleX = sc
                                scaleY = sc
                            },
                        borderHighlighted = true,
                        elevation = 8.dp,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(state.text("距目标 {0} km · 得 {1} 分", it.distanceKm.toInt(), it.points),
                                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            answeredReveal?.let { revealText ->
                                Text(revealText, style = MaterialTheme.typography.bodyMedium,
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
                                Text(state.text("目标在你落点的{0}方", state.text(dir)), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(4.dp))
                            Button(onClick = { resetRoundState() }) {
                                Text(if (quiz.isFinished()) state.text("看封官") else state.text("下一题"))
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
