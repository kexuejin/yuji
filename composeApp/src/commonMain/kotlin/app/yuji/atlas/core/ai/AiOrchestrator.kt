package app.yuji.atlas.core.ai

/**
 * 一次问答的编排器：模型 → 工具 → 模型 → 带引用的回答。
 *
 * 它不做网络、不认 provider，只负责三条纪律（DEVELOPMENT.md R10/R11）：
 * 1. 模型要事实就必须调工具，工具结果是唯一事实来源；
 * 2. 最终回答必须引用此前工具返回过的实体 id，否则判失败——宁可说"没有载籍"；
 * 3. 工具调用有步数上限，防止模型在失败循环里空转烧 token。
 */
class AiOrchestrator(
    private val registry: ToolRegistry,
    private val provider: LlmProvider,
    private val maxSteps: Int = 4,
) {
    sealed interface Outcome {
        data class Ok(val answer: Answer) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private companion object {
        const val SYSTEM = "你是禹迹的历史查询助手。只依据工具返回的事实回答；" +
            "每条事实都要能被引用回本地实体。找不到就直说没有载籍，不要推测。"
    }

    suspend fun ask(question: String): Outcome {
        if (question.isBlank()) return Outcome.Failed("问题为空")
        var request = LlmRequest(system = SYSTEM, user = question, tools = registry.specs())
        val citations = mutableListOf<Citation>()
        val trace = mutableListOf<String>()

        repeat(maxSteps) {
            val turn = provider.complete(request)
            turn.error?.let { return Outcome.Failed(it) }

            if (turn.toolCalls.isEmpty()) {
                val text = turn.text?.trim().orEmpty()
                if (text.isEmpty()) return Outcome.Failed("模型没有返回内容")
                return AnswerBuilder.grounded(text, citations, trace.toList())
                    .fold({ Outcome.Ok(it) }, { Outcome.Failed(it.message ?: "回答没有引用") })
            }

            for (call in turn.toolCalls) {
                trace += call.toolId
                val result = registry.execute(call.toolId, call.arguments)
                if (!result.ok) return Outcome.Failed("工具 ${call.toolId} 失败：${result.error}")
                citations += result.citations
                request = request.copy(
                    history = request.history + LlmMessage(LlmMessage.Role.ASSISTANT, turn.text.orEmpty()) +
                        LlmMessage(LlmMessage.Role.TOOL, "${call.toolId} → ${result.data ?: "{}"}"),
                )
            }
        }
        return Outcome.Failed("工具调用超过 $maxSteps 步")
    }
}
