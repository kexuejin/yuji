package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.*
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketFrame
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.text.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * M7（WP-22）：AI 导游交互抽屉。
 *
 * 严格遵循三条视觉与产品不变量：
 * 1. 本地载籍（可点击回跳地图）与 AI 延伸讲解物理分区；
 * 2. 未配置 Key 时给出明确离线兜底与直达设置入口，绝不空白报错；
 * 3. 支持随时「停止生成」取消协程，防止用户离开后白烧 BYO 额度。
 */
@Composable
fun AiGuideSheet(
    state: AppState,
    context: GuideContext,
    initialQuestion: String = "",
    // 协程由宿主给：手机抽屉用抽屉自己的 scope（关闭即取消，防止离开后白烧额度），
    // 平板工作台用外壳的 scope（切页签不取消）。
    scope: CoroutineScope = rememberCoroutineScope(),
    // 宿主自己有「收起」语义时才显示收起按钮；在工作台里 closeSheet() 是错的（会误关别的 sheet）。
    onClose: (() -> Unit)? = null,
    cancelOnLeave: Boolean = true,
) {
    val hasKey = state.hasAiConfigured()
    val currentToken = state.currentAiToken()
    // review P1：会话、轮次与输入都放在 AppState 里，离开组合不再丢对话。
    val convo = state.aiGuide
    // 仅在切换 AI 端点配置或更新密钥时重建会话，切换年份/同步上下文不清空已有对话
    val session = remember(state.aiProfile, currentToken) { convo.sessionFor(state) }

    fun sendQuestion(raw: String) {
        val q = raw.trim()
        if (q.isEmpty() || convo.loading) return
        convo.errorMsg = null
        convo.statusHint = null
        convo.streamingPreview = ""
        convo.loading = true
        convo.activeJob?.cancel()
        convo.activeJob = scope.launch {
            try {
                val outcome = session.ask(
                    question = q,
                    strategy = GuidedStoryStrategy,
                    context = context,
                    onProgress = { progress ->
                        when (progress) {
                            is GuideProgress.CallingTool -> {
                                convo.statusHint = "正在翻检本地载籍（${toolLabelZh(progress.toolId)}）…"
                            }
                            is GuideProgress.StreamingText -> {
                                convo.statusHint = null
                                convo.streamingPreview = progress.preview
                            }
                        }
                    },
                )
                when (outcome) {
                    is AiOrchestrator.Outcome.Ok -> {
                        convo.turns = session.history()
                    }
                    is AiOrchestrator.Outcome.Failed -> {
                        convo.errorMsg = outcome.reason
                    }
                }
            } finally {
                convo.loading = false
                convo.statusHint = null
                convo.streamingPreview = ""
            }
        }
    }

    LaunchedEffect(session, initialQuestion, hasKey) {
        if (hasKey && initialQuestion.isNotBlank() && convo.turns.isEmpty()) {
            sendQuestion(initialQuestion)
        }
    }

    DisposableEffect(cancelOnLeave, convo) {
        onDispose { if (cancelOnLeave) convo.cancel() }
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                JacketSectionTitle(
                    state.text("讲活这段历史"),
                    context.entityLabel ?: context.year?.let { state.yearText(it) } ?: state.text("AI 导游"),
                    horizontalPadding = 4.dp,
                )
            }
            // 只有宿主自己有「收起」语义时才给按钮：在工作台里 closeSheet() 会误关别的 sheet。
            if (onClose != null) {
                TextButton(onClick = onClose) {
                    Text(state.text("收起"))
                }
            }
        }

        if (!hasKey) {
            OfflineGuideFallback(state, context)
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 200.dp, max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (convo.turns.isEmpty() && !convo.loading) {
                item {
                    StarterPromptsCard(state, context) { sendQuestion(it) }
                }
            }
            items(convo.turns) { record ->
                GuideTurnCard(
                    state = state,
                    record = record,
                    onCitationClick = { cite -> state.jumpToCitation(cite) },
                    onFollowUpClick = { prompt ->
                        prompt.anchorYear?.let { state.timeline.seek(it) }
                        sendQuestion(prompt.label)
                    },
                )
            }
            if (convo.loading && convo.streamingPreview.isNotBlank()) {
                item {
                    JacketFrame(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                state.text("◆ AI 延伸讲解（生成中…）"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                convo.streamingPreview,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            if (convo.loading) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            convo.statusHint ?: state.text("正在结合本地载籍整理故事…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { convo.cancel() }) {
                            Text(state.text("停止"))
                        }
                    }
                }
            }
            if (convo.errorMsg != null) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            convo.errorMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }

        Row(
            // review P2：输入框在右栏底部，键盘弹出时会被遮住。
            Modifier.fillMaxWidth().imePadding(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JacketField(
                value = convo.input,
                onValueChange = { convo.input = it },
                placeholder = state.text("继续追问人物、因果、诗词或同期世界…"),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val q = convo.input
                    convo.input = ""
                    sendQuestion(q)
                },
                enabled = !convo.loading && convo.input.isNotBlank(),
            ) {
                Text(state.text("追问"))
            }
        }
    }
}

@Composable
private fun OfflineGuideFallback(state: AppState, context: GuideContext) {
    JacketFrame(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                state.text("尚未配置 AI 接入（离线图集功能不受影响）"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                state.text("在「设置 → AI 接入」填入自己的 OpenAI 兼容接口（支持豆包、DeepSeek、通义、本地 Ollama）后，即可解锁故事串讲与连续追问。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val fallbackPrompts = remember(context) { LocalFollowUpGenerator.generate(emptyList(), context) }
            if (fallbackPrompts.isNotEmpty()) {
                Text(
                    state.text("配置后可直接探索："),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                fallbackPrompts.forEach { p ->
                    Text(
                        "· ${p.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Button(
                onClick = {
                    state.clearDetail()
                    state.screen = AtlasScreen.Settings
                },
            ) {
                Text(state.text("前往设置配置 AI"))
            }
        }
    }
}

@Composable
private fun StarterPromptsCard(
    state: AppState,
    context: GuideContext,
    onPick: (String) -> Unit,
) {
    val label = context.entityLabel ?: context.year?.let { state.yearText(it) } ?: "这段历史"
    val starters = listOf(
        "讲讲「$label」背后的来龙去脉与关键人物",
        "这件事为什么发生？对后来朝代兴衰有什么影响？",
        "同时期世界其他地方在发生什么？",
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            state.text("选一个切入点开始："),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        starters.forEach { q ->
            OutlinedButton(
                onClick = { onPick(q) },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(q, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideTurnCard(
    state: AppState,
    record: AiSession.TurnRecord,
    onCitationClick: (Citation) -> Unit,
    onFollowUpClick: (FollowUpPrompt) -> Unit,
) {
    val ans = record.answer
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(
                record.userQuestion,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        JacketFrame(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 物理隔离区 1：本地载籍锚点
                if (ans.citations.isNotEmpty()) {
                    Text(
                        state.text("● 本地载籍锚点（点击回跳地图）"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ans.citations.forEach { cite ->
                            AssistChip(
                                onClick = { onCitationClick(cite) },
                                label = { Text(cite.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                } else if (ans.isGroundedFallback) {
                    Text(
                        state.text("▲ 本地图集暂未收录该条目，以下为通用历史背景"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 物理隔离区 2：AI 延伸讲解
                Text(
                    state.text("◆ AI 延伸讲解"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    ans.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                // 追问芯片区
                if (ans.followUps.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        state.text("继续探索"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ans.followUps.forEach { f ->
                        OutlinedButton(
                            onClick = { onFollowUpClick(f) },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    f.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    intentLabelZh(f.intent),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun intentLabelZh(intent: FollowUpIntent): String = when (intent) {
    FollowUpIntent.PERSON_LINK -> "人物关联"
    FollowUpIntent.CAUSALITY -> "兴衰因果"
    FollowUpIntent.POETRY_IDIOM -> "诗词典故"
    FollowUpIntent.MEDIA_REC -> "书影音"
    FollowUpIntent.WORLD_SYNC -> "同期世界"
}

private fun toolLabelZh(toolId: String): String = when (toolId) {
    "events_by_year" -> "当年大事"
    "person" -> "人物档案"
    "place" -> "古今地名"
    "cities" -> "城池沿革"
    "passes" -> "关隘要冲"
    "polities" -> "政权沿革"
    "person_relations" -> "人物关系"
    "world_sync" -> "同期世界"
    else -> toolId
}
