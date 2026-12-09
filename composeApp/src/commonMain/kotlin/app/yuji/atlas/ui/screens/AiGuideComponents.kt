package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.*
import app.yuji.atlas.engine.Mention
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.components.AnnotatedNarrativeText
import app.yuji.atlas.ui.components.JacketFrame
import app.yuji.atlas.ui.components.applyMentionsToAnnotated
import app.yuji.atlas.ui.text.AppLocale

@Composable
internal fun UserQuestionBubble(question: String) {
    Column(Modifier.fillMaxWidth()) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(
                question,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ToolProgressStrip(
    state: AppState,
    completedTools: List<String>,
    activeTool: String?,
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        completedTools.forEach { id ->
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            ) {
                Text(
                    "✓ ${state.text(toolLabelZh(id))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        if (activeTool != null) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    "… ${state.text(toolLabelZh(activeTool))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
internal fun OfflineGuideFallback(state: AppState, context: GuideContext) {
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
                state.text("在「设置 → AI 接入」填入自己的 OpenAI 兼容接口（支持 OpenCode Go、DeepSeek、豆包、通义、本地 Ollama）后，即可解锁故事串讲与连续追问。"),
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
internal fun StarterPromptsCard(
    state: AppState,
    context: GuideContext,
    onPick: (String) -> Unit,
) {
    val isEn = state.locale == AppLocale.En
    val label = context.entityLabel ?: context.year?.let { state.yearText(it) } ?: if (isEn) "this period" else "这段历史"
    val starters = if (isEn) {
        listOf(
            "Tell the story and key figures behind \"$label\"",
            "Why did this happen, and how did it shape later dynasties?",
            "What else was happening around the world in this era?",
        )
    } else {
        listOf(
            "讲讲「$label」背后的来龙去脉与关键人物",
            "这件事为什么发生？对后来朝代兴衰有什么影响？",
            "同时期世界其他地方在发生什么？",
        )
    }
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
internal fun GuideTurnCard(
    state: AppState,
    context: GuideContext,
    record: AiSession.TurnRecord,
    showFollowUps: Boolean,
    onCitationClick: (Citation) -> Unit,
    onFollowUpClick: (FollowUpPrompt) -> Unit,
) {
    val ans = record.answer
    val clipboard = LocalClipboardManager.current
    var copied by remember(record) { mutableStateOf(false) }
    var citationsExpanded by remember(record) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        UserQuestionBubble(record.userQuestion)

        JacketFrame(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 物理隔离区 1：AI 延伸讲解（置顶，避免大量载籍芯片把正文顶出首屏）
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        state.text("◆ AI 延伸讲解"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.text(if (copied) "已复制" else "复制"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable {
                                    clipboard.setText(AnnotatedString(ans.text))
                                    copied = true
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                        Text(
                            state.text(if (state.voice.speaking) "停读" else "朗读"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable {
                                    if (state.voice.speaking) {
                                        state.voice.stop()
                                    } else {
                                        state.voice.speakNow(ans.text)
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
                GuideAnswerBody(
                    state = state,
                    rawText = ans.text,
                    context = context,
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 物理隔离区 2：本地载籍锚点（默认折叠超长列表，采用紧凑胶囊避免视觉过载）
                if (ans.citations.isNotEmpty()) {
                    Text(
                        "${state.text("● 本地载籍锚点（点击回跳地图）")} · ${ans.citations.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    val maxCollapsed = 3
                    val visibleCitations = if (citationsExpanded) ans.citations else ans.citations.take(maxCollapsed)
                    val hiddenCount = (ans.citations.size - visibleCitations.size).coerceAtLeast(0)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        visibleCitations.forEach { cite ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.clickable { onCitationClick(cite) },
                            ) {
                                Text(
                                    "${citationKindTag(cite.kind)} · ${cite.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                        if (hiddenCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier.clickable { citationsExpanded = true },
                            ) {
                                Text(
                                    "+$hiddenCount ${state.text("条载籍")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        } else if (citationsExpanded && ans.citations.size > maxCollapsed) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.clickable { citationsExpanded = false },
                            ) {
                                Text(
                                    state.text("收起载籍"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                } else if (ans.isGroundedFallback) {
                    Text(
                        state.text("▲ 本地图集暂未收录该条目，以下为通用历史背景"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }

                // 追问芯片区：仅在最新一轮展示，避免多轮对话堆积重复大按钮
                if (showFollowUps && ans.followUps.isNotEmpty()) {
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
                                    state.text(intentLabelZh(f.intent)),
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

/**
 * AI 讲解正文：融合轻量 Markdown（加粗/列表）与 [MentionIndex] 实体高亮点击。
 */
@Composable
private fun GuideAnswerBody(
    state: AppState,
    rawText: String,
    context: GuideContext,
) {
    val md = remember(rawText) { renderSimpleMarkdown(rawText) }
    val bodyStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val effectiveDynasty = context.dynastyKey?.takeIf { it.isNotBlank() }
        ?: state.repo.dynastyKeyForYear(context.year ?: state.timeline.year()).ifBlank { null }
    AnnotatedNarrativeText(
        state = state,
        annotated = md,
        style = bodyStyle,
        focusKey = context.entityId,
        dynastyKey = effectiveDynasty,
    )
}

/** 纯函数：在保留 Markdown 加粗 span 的基础上叠加实体高亮配色与下划线。 */
internal fun applyMentionsToMarkdown(
    md: AnnotatedString,
    mentions: List<Mention>,
    focusKey: String? = null,
    darkTheme: Boolean = false,
): AnnotatedString = applyMentionsToAnnotated(md, mentions, focusKey, darkTheme)

/** 轻量 Markdown 渲染：把 `**加粗**` 与行首 `- ` / `* ` 列表转成更易读的富文本，零外部依赖。 */
internal fun renderSimpleMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    val lines = raw.replace("\r\n", "\n").lines()
    lines.forEachIndexed { lineIdx, rawLine ->
        val trimmed = rawLine.trimStart()
        val line = when {
            trimmed.startsWith("### ") -> "**${trimmed.removePrefix("### ").trim()}**"
            trimmed.startsWith("## ") -> "**${trimmed.removePrefix("## ").trim()}**"
            trimmed.startsWith("- ") -> "• ${trimmed.removePrefix("- ")}"
            trimmed.startsWith("* ") -> "• ${trimmed.removePrefix("* ")}"
            else -> rawLine
        }
        var cursor = 0
        while (cursor < line.length) {
            val boldStart = line.indexOf("**", cursor)
            if (boldStart < 0) {
                append(line.substring(cursor))
                break
            }
            val boldEnd = line.indexOf("**", boldStart + 2)
            if (boldEnd < 0) {
                append(line.substring(cursor))
                break
            }
            if (boldStart > cursor) {
                append(line.substring(cursor, boldStart))
            }
            val spanStart = length
            append(line.substring(boldStart + 2, boldEnd))
            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), spanStart, length)
            cursor = boldEnd + 2
        }
        if (lineIdx < lines.lastIndex) append('\n')
    }
}

private fun citationKindTag(kind: CitationKind): String = when (kind) {
    CitationKind.EVENT -> "事"
    CitationKind.PERSON -> "人"
    CitationKind.PLACE -> "地"
    CitationKind.CITY -> "城"
    CitationKind.PASS -> "关"
    CitationKind.POLITY -> "政"
    CitationKind.SNAPSHOT -> "图"
}

private fun intentLabelZh(intent: FollowUpIntent): String = when (intent) {
    FollowUpIntent.PERSON_LINK -> "人物关联"
    FollowUpIntent.CAUSALITY -> "兴衰因果"
    FollowUpIntent.POETRY_IDIOM -> "诗词典故"
    FollowUpIntent.MEDIA_REC -> "书影音"
    FollowUpIntent.WORLD_SYNC -> "同期世界"
}

internal fun toolLabelZh(toolId: String): String = when (toolId) {
    "events_by_year" -> "当年大事"
    "events_near" -> "周边大事"
    "snapshot_for_year" -> "疆域快照"
    "person" -> "人物档案"
    "place" -> "古今地名"
    "cities" -> "城池沿革"
    "passes" -> "关隘要冲"
    "polities" -> "政权沿革"
    "person_relations" -> "人物关系"
    "world_sync" -> "同期世界"
    else -> toolId
}
