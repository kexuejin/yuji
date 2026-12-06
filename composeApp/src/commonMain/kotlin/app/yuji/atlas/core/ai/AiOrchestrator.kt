package app.yuji.atlas.core.ai

import kotlinx.coroutines.CancellationException

/**
 * 一次问答的编排器：模型 → 工具 → 模型 → 带引用的回答。
 *
 * 两条模式分工：
 * - [AiMode.STRICT_FACT]（默认，兼容既有 R10 纪律）：工具失败立即中止，无引用即判失败；
 * - [AiMode.GUIDED_STORY]（v0.3.0 导游串讲）：工具未命中作为观察回传模型以便转查或优雅降级，
 *   解析末尾追问芯片并做本地锚点白名单校验。
 */
class AiOrchestrator(
    private val registry: ToolRegistry,
    private val provider: LlmProvider,
    private val maxSteps: Int = 4,
    private val anchorValidator: AnchorValidator? = null,
) {
    sealed interface Outcome {
        data class Ok(val answer: Answer) : Outcome
        data class Failed(
            val reason: String,
            val errorKind: LlmErrorKind = LlmErrorKind.OTHER,
        ) : Outcome
    }

    /** 兼容旧调用：默认走严谨查库模式（[StrictFactStrategy]）。 */
    suspend fun ask(question: String): Outcome = ask(
        question = question,
        strategy = StrictFactStrategy,
        context = GuideContext(),
        priorHistory = emptyList(),
    )

    suspend fun askGuided(
        question: String,
        context: GuideContext = GuideContext(),
        priorHistory: List<LlmMessage> = emptyList(),
        onProgress: ((GuideProgress) -> Unit)? = null,
    ): Outcome = ask(
        question = question,
        strategy = GuidedStoryStrategy,
        context = context,
        priorHistory = priorHistory,
        onProgress = onProgress,
    )

    suspend fun ask(
        question: String,
        strategy: GuideStrategy,
        context: GuideContext = GuideContext(),
        priorHistory: List<LlmMessage> = emptyList(),
        onProgress: ((GuideProgress) -> Unit)? = null,
    ): Outcome {
        if (question.isBlank()) return Outcome.Failed("问题为空")
        var request = LlmRequest(
            system = strategy.buildSystemPrompt(context),
            user = question,
            tools = registry.specs(),
            history = priorHistory,
            maxTokens = strategy.defaultMaxTokens,
        )
        val citations = mutableListOf<Citation>()
        val trace = mutableListOf<String>()
        var sawToolMiss = false

        repeat(maxSteps) { step ->
            val turn = try {
                if (onProgress != null) {
                    val stepBuffer = StringBuilder()
                    provider.completeStream(request) { delta ->
                        stepBuffer.append(delta)
                        val preview = stripFollowUpFenceForPreview(stepBuffer.toString())
                        if (preview.isNotEmpty()) {
                            onProgress(GuideProgress.StreamingText(preview))
                        }
                    }
                } else {
                    provider.complete(request)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return Outcome.Failed(t.message ?: "模型调用失败", LlmErrorKind.NETWORK)
            }
            turn.error?.let { return Outcome.Failed(it, turn.errorKind) }

            if (turn.toolCalls.isEmpty()) {
                val text = turn.text?.trim().orEmpty()
                if (text.isEmpty()) return Outcome.Failed("模型没有返回内容")
                return finalizeAnswer(strategy, text, citations, trace, context, sawToolMiss)
            }

            val assistantMsg = LlmMessage(
                role = LlmMessage.Role.ASSISTANT,
                content = turn.text.orEmpty(),
                toolCalls = turn.toolCalls,
            )
            val toolMsgs = mutableListOf<LlmMessage>()

            for (call in turn.toolCalls) {
                trace += call.toolId
                onProgress?.invoke(GuideProgress.CallingTool(call.toolId))
                val result = try {
                    registry.execute(call.toolId, call.arguments)
                } catch (ce: CancellationException) {
                    throw ce
                }
                if (!result.ok) {
                    if (strategy.failOnToolError) {
                        return Outcome.Failed("工具 ${call.toolId} 失败：${result.error}")
                    }
                    sawToolMiss = true
                    toolMsgs += LlmMessage(
                        role = LlmMessage.Role.TOOL,
                        content = "${call.toolId} 未命中：${result.error ?: "无记录"}",
                        toolCallId = call.callId.ifBlank { null },
                    )
                } else {
                    citations += result.citations
                    toolMsgs += LlmMessage(
                        role = LlmMessage.Role.TOOL,
                        content = "${call.toolId} → ${result.data ?: "{}"}",
                        toolCallId = call.callId.ifBlank { null },
                    )
                }
            }
            // Review 修复（P0）：首次进入工具循环时把本轮 user 消息归位到 assistant(tool_calls) 之前，
            // 并将后续步的 request.user 置空，确保 OpenAI wire 顺序严格为
            // [system, ...priorHistory, user, assistant(tool_calls), tool]。
            val nextHistory = if (step == 0) {
                request.history + LlmMessage(LlmMessage.Role.USER, question) + assistantMsg + toolMsgs
            } else {
                request.history + assistantMsg + toolMsgs
            }
            request = request.copy(user = "", history = nextHistory)
        }
        return Outcome.Failed("工具调用超过 $maxSteps 步")
    }

    internal companion object {
        private const val FOLLOWUP_FENCE = "```followups"

        /**
         * 流式预览剥离末尾追问块：避免 ` ```followups ` 与原始 JSON 在打字机阶段一闪而过。
         */
        fun stripFollowUpFenceForPreview(raw: String): String {
            val fullIdx = raw.indexOf(FOLLOWUP_FENCE)
            val beforeFull = if (fullIdx >= 0) raw.substring(0, fullIdx) else raw
            val tickIdx = beforeFull.lastIndexOf("```")
            if (tickIdx >= 0) {
                val tail = beforeFull.substring(tickIdx)
                if (FOLLOWUP_FENCE.startsWith(tail)) {
                    return beforeFull.substring(0, tickIdx).trimEnd()
                }
            }
            return beforeFull.trimEnd()
        }
    }

    private fun finalizeAnswer(
        strategy: GuideStrategy,
        rawText: String,
        citations: List<Citation>,
        trace: List<String>,
        context: GuideContext,
        sawToolMiss: Boolean,
    ): Outcome = when (strategy.mode) {
        AiMode.STRICT_FACT -> AnswerBuilder.grounded(rawText, citations, trace.toList())
            .fold({ Outcome.Ok(it) }, { Outcome.Failed(it.message ?: "回答没有引用") })

        AiMode.GUIDED_STORY -> {
            val parsed = FollowUpParser.parse(rawText, citations, context, anchorValidator)
            AnswerBuilder.guided(
                text = parsed.body,
                citations = citations,
                followUps = parsed.followUps,
                toolTrace = trace.toList(),
                isGroundedFallback = sawToolMiss && citations.isEmpty(),
            ).fold({ Outcome.Ok(it) }, { Outcome.Failed(it.message ?: "回答为空") })
        }
    }
}
