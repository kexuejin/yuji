package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.*
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketFrame
import app.yuji.atlas.ui.components.JacketSectionTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * M7（WP-22）+ P0/P1 对话体验重构：AI 导游交互面板。
 * 子组件与 Markdown 渲染拆分至 [AiGuideComponents.kt]。
 */
@OptIn(ExperimentalLayoutApi::class)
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
    // 平板持久化工作台为全高容器，对话区应吃满剩余空间；手机抽屉保留弹性高度上限。
    fillHeight: Boolean = false,
    onInitialQuestionConsumed: (() -> Unit)? = null,
) {
    val hasKey = state.hasAiConfigured()
    val currentToken = state.currentAiToken()
    // 会话、轮次与输入都放在 AppState 里，离开组合不再丢对话。
    val convo = state.aiGuide
    // 仅在切换 AI 端点配置或更新密钥时重建会话，切换年份/同步上下文不清空已有对话
    val session = remember(state.aiProfile, currentToken) { convo.sessionFor(state) }
    val listState = rememberLazyListState()
    var profileMenuOpen by remember { mutableStateOf(false) }

    fun sendQuestion(raw: String, overrideContext: GuideContext = context) {
        val q = raw.trim()
        if (q.isEmpty() || convo.loading) return
        convo.errorMsg = null
        convo.failedQuestion = null
        convo.pendingQuestion = q
        convo.completedTools = emptyList()
        convo.activeTool = null
        convo.statusHint = null
        convo.streamingPreview = ""
        convo.loading = true
        convo.activeJob?.cancel()
        convo.activeJob = scope.launch {
            try {
                val outcome = session.ask(
                    question = q,
                    strategy = GuidedStoryStrategy,
                    context = overrideContext,
                    onProgress = { progress ->
                        when (progress) {
                            is GuideProgress.CallingTool -> {
                                val prev = convo.activeTool
                                if (prev != null && prev !in convo.completedTools) {
                                    convo.completedTools = convo.completedTools + prev
                                }
                                convo.activeTool = progress.toolId
                                convo.statusHint = "正在翻检本地载籍（${toolLabelZh(progress.toolId)}）…"
                            }
                            is GuideProgress.StreamingText -> {
                                val prev = convo.activeTool
                                if (prev != null && prev !in convo.completedTools) {
                                    convo.completedTools = convo.completedTools + prev
                                }
                                convo.activeTool = null
                                convo.statusHint = null
                                convo.streamingPreview = progress.preview
                            }
                        }
                    },
                )
                when (outcome) {
                    is AiOutcome.Ok -> {
                        convo.turns = session.history()
                        convo.pendingQuestion = null
                        convo.failedQuestion = null
                    }
                    is AiOutcome.Failed -> {
                        convo.errorMsg = outcome.reason
                        convo.failedQuestion = q
                        convo.pendingQuestion = null
                    }
                }
            } finally {
                convo.loading = false
                convo.activeTool = null
                convo.statusHint = null
                convo.streamingPreview = ""
                convo.completedTools = emptyList()
            }
        }
    }

    // 携带新 initialQuestion 进来时自动发起提问（即使已有历史轮次也能继续追加，仅用去重键防重组重发）
    LaunchedEffect(session, initialQuestion, context.entityId, context.year, hasKey) {
        val trimmed = initialQuestion.trim()
        if (!hasKey || trimmed.isEmpty()) return@LaunchedEffect
        val autoKey = "${context.year}:${context.entityId}:$trimmed"
        if (convo.lastAutoSubmittedKey != autoKey && !convo.loading) {
            convo.lastAutoSubmittedKey = autoKey
            onInitialQuestionConsumed?.invoke()
            sendQuestion(trimmed, context)
        }
    }

    // 新问题发出、新回答落盘或流式增长时自动平滑滚底（用户手动上翻较远时不打断）
    LaunchedEffect(
        convo.turns.size,
        convo.pendingQuestion,
        convo.streamingPreview.length / 32,
        convo.errorMsg,
    ) {
        val total = listState.layoutInfo.totalItemsCount
        if (total <= 0) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val nearBottom = lastVisible >= total - 3 || convo.pendingQuestion != null
        if (nearBottom) {
            runCatching { listState.animateScrollToItem(total - 1) }
        }
    }

    DisposableEffect(cancelOnLeave, convo) {
        onDispose { if (cancelOnLeave) convo.cancel() }
    }

    val containerModifier = if (fillHeight) {
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)
    } else {
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
    }

    Column(
        containerModifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (convo.turns.isNotEmpty() || convo.errorMsg != null || convo.loading) {
                    TextButton(
                        onClick = { convo.reset() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(state.text("新对话"), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (onClose != null) {
                    TextButton(
                        onClick = onClose,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(state.text("收起"), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // 顶部状态栏：仅在已配置模型时展示端点切换胶囊 + 扩展包视角标签
        val hintPackTitles = remember(context.dynastyKey, state.packRevision) {
            state.guideHintPackTitlesFor(context.dynastyKey.orEmpty())
        }
        if (hasKey || hintPackTitles.isNotEmpty()) Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasKey) Box {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.clickable { profileMenuOpen = true },
                ) {
                    Text(
                        "${state.aiProfile.label} · ${state.aiProfile.model.ifBlank { state.text("未设模型") }} ▾",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                DropdownMenu(
                    expanded = profileMenuOpen,
                    onDismissRequest = { profileMenuOpen = false },
                ) {
                    state.aiProfiles.forEach { prof ->
                        val active = prof.id == state.aiProfile.id
                        DropdownMenuItem(
                            text = {
                                Text(
                                    (if (active) "✓ " else "") + "${prof.label} · ${prof.model}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            onClick = {
                                profileMenuOpen = false
                                state.selectAiProfile(prof.id)
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                state.text("管理 AI 配置…"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                        onClick = {
                            profileMenuOpen = false
                            state.clearDetail()
                            state.screen = AtlasScreen.Settings
                        },
                    )
                }
            }

            if (hintPackTitles.isNotEmpty()) {
                Text(
                    "${state.text("扩展包视角")}：${hintPackTitles.joinToString("、")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (!hasKey) {
            OfflineGuideFallback(state, context)
            return@Column
        }

        val listModifier = if (fillHeight) {
            Modifier.fillMaxWidth().weight(1f)
        } else {
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 180.dp, max = 520.dp)
        }

        LazyColumn(
            state = listState,
            modifier = listModifier,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (convo.turns.isEmpty() && convo.pendingQuestion == null && !convo.loading) {
                item(key = "starters") {
                    StarterPromptsCard(state, context) { sendQuestion(it) }
                }
            }
            itemsIndexed(
                items = convo.turns,
                key = { idx, rec -> "$idx:${rec.userQuestion.hashCode()}" },
            ) { idx, record ->
                val isLatestTurn = idx == convo.turns.lastIndex && !convo.loading
                GuideTurnCard(
                    state = state,
                    context = context,
                    record = record,
                    showFollowUps = isLatestTurn,
                    onCitationClick = { cite -> state.jumpToCitation(cite) },
                    onFollowUpClick = { prompt ->
                        prompt.anchorYear?.let { state.timeline.seek(it) }
                        val nextCtx = buildFollowUpContext(context, prompt)
                        if (state.wideLayout) {
                            state.aiGuide.activeContextOverride = nextCtx
                        }
                        sendQuestion(prompt.label, nextCtx)
                    },
                )
            }
            convo.pendingQuestion?.let { pendingQ ->
                item(key = "pending-user-q") {
                    UserQuestionBubble(pendingQ)
                }
            }
            if (convo.loading && (convo.completedTools.isNotEmpty() || convo.activeTool != null)) {
                item(key = "tool-progress") {
                    ToolProgressStrip(
                        state = state,
                        completedTools = convo.completedTools,
                        activeTool = convo.activeTool,
                    )
                }
            }
            if (convo.loading && convo.streamingPreview.isNotBlank()) {
                item(key = "streaming-preview") {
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
                                renderSimpleMarkdown(convo.streamingPreview),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            if (convo.loading) {
                item(key = "loading-bar") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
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
        }

        // 错误恢复条固定在输入框上方，避免多轮对话较长时被顶到可视区外
        convo.errorMsg?.let { errMsg ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    convo.failedQuestion?.let { fq ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { sendQuestion(fq) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text(state.text("重试"), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = {
                                    convo.input = fq
                                    convo.errorMsg = null
                                    convo.failedQuestion = null
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(state.text("回到输入框"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        val submitInput = {
            if (!convo.loading && convo.input.isNotBlank()) {
                val q = convo.input
                convo.input = ""
                sendQuestion(q)
            }
        }

        Row(
            Modifier.fillMaxWidth().imePadding(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JacketField(
                value = convo.input,
                onValueChange = { convo.input = it },
                placeholder = state.text("继续追问人物、因果、诗词或同期世界…"),
                singleLine = false,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submitInput() }),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = submitInput,
                enabled = !convo.loading && convo.input.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(state.text("追问"))
            }
        }
    }
}

private fun buildFollowUpContext(current: GuideContext, prompt: FollowUpPrompt): GuideContext {
    val hasValidEntity = prompt.anchorKind != null && !prompt.anchorId.isNullOrBlank()
    return current.copy(
        year = prompt.anchorYear ?: current.year,
        entityKind = if (hasValidEntity) prompt.anchorKind else current.entityKind,
        entityId = if (hasValidEntity) prompt.anchorId else current.entityId,
        entityLabel = if (hasValidEntity) prompt.label.take(20) else current.entityLabel,
    )
}
