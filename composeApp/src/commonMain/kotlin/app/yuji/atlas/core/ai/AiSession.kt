package app.yuji.atlas.core.ai

/**
 * 导游多轮会话统一接口：由既有 [AiSession] 与 Hearth 引擎驱动的 [YujiHearthSession] 共同实现，
 * 供 [app.yuji.atlas.ui.AiGuideConversation] 与 [app.yuji.atlas.ui.screens.AiGuideSheet] 无缝切换。
 */
interface AiGuideSession {
    fun history(): List<AiSession.TurnRecord>
    fun clear()
    suspend fun ask(
        question: String,
        strategy: GuideStrategy = GuidedStoryStrategy,
        context: GuideContext = GuideContext(),
        onProgress: ((GuideProgress) -> Unit)? = null,
    ): AiOrchestrator.Outcome
}

/**
 * 多轮导游会话管理器：
 * 1. 滑动窗口上限默认 6 轮（[maxTurns]），避免无限追问烧干 BYO 额度；
 * 2. 超过 2 轮的历史回合仅保留问答正文、自动剥离原始 TOOL JSON 载荷（防止二次方 token 膨胀）；
 * 3. 若服务商返回 [LlmErrorKind.CONTEXT_LENGTH_EXCEEDED]，自动裁掉最早一半历史并重试一次。
 */
class AiSession(
    private val orchestrator: AiOrchestrator,
    private val maxTurns: Int = 6,
) : AiGuideSession {
    data class TurnRecord(
        val userQuestion: String,
        val answer: Answer,
    )

    private val turns = mutableListOf<TurnRecord>()

    override fun history(): List<TurnRecord> = turns.toList()

    override fun clear() {
        turns.clear()
    }

    override suspend fun ask(
        question: String,
        strategy: GuideStrategy,
        context: GuideContext,
        onProgress: ((GuideProgress) -> Unit)?,
    ): AiOrchestrator.Outcome {
        val first = orchestrator.ask(
            question = question,
            strategy = strategy,
            context = context,
            priorHistory = buildWindowedMessages(turns),
            onProgress = onProgress,
        )
        val outcome = if (first is AiOrchestrator.Outcome.Failed &&
            first.errorKind == LlmErrorKind.CONTEXT_LENGTH_EXCEEDED &&
            turns.isNotEmpty()
        ) {
            // 上下文溢出：裁掉较早一半历史，自动重试一次
            val compacted = turns.takeLast((turns.size / 2).coerceAtLeast(1))
            turns.clear()
            turns.addAll(compacted)
            orchestrator.ask(
                question = question,
                strategy = strategy,
                context = context,
                priorHistory = buildWindowedMessages(turns),
                onProgress = onProgress,
            )
        } else {
            first
        }

        if (outcome is AiOrchestrator.Outcome.Ok) {
            turns += TurnRecord(question, outcome.answer)
            while (turns.size > maxTurns) {
                turns.removeAt(0)
            }
        }
        return outcome
    }

    internal fun buildWindowedMessages(records: List<TurnRecord>): List<LlmMessage> {
        val recent = records.takeLast(maxTurns)
        return recent.flatMap { rec ->
            listOf(
                LlmMessage(LlmMessage.Role.USER, rec.userQuestion),
                LlmMessage(LlmMessage.Role.ASSISTANT, rec.answer.text),
            )
        }
    }
}
