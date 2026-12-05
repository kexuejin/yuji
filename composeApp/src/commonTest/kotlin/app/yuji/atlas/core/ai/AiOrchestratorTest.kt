package app.yuji.atlas.core.ai

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiOrchestratorTest {
    private val events = ToolResult(
        ok = true,
        data = buildJsonObject { put("events", "[e1]") },
        citations = listOf(Citation(CitationKind.EVENT, "e1", "安史之乱", 755)),
    )

    private fun eventsTool() = object : AtlasTool {
        override val spec = ToolSpec("events_by_year", "查年", buildJsonObject { put("type", "object") })
        override suspend fun run(args: JsonObject): ToolResult = events
    }

    private fun registry() = ToolRegistry(listOf(eventsTool()))

    private class Scripted(private val turns: List<LlmTurn>) : LlmProvider {
        override val id = "fake"
        private var i = 0
        override suspend fun complete(request: LlmRequest): LlmTurn = turns[i++]
    }

    @Test
    fun tool_then_answer_is_grounded() = runTest {
        val provider = Scripted(
            listOf(
                LlmTurn(text = null, toolCalls = listOf(LlmToolCall("events_by_year", buildJsonObject { put("year", 755) }))),
                LlmTurn(text = "755 年发生安史之乱。"),
            ),
        )
        val outcome = AiOrchestrator(registry(), provider).ask("755 年发生了什么？")
        assertTrue(outcome is AiOrchestrator.Outcome.Ok)
        val answer = (outcome as AiOrchestrator.Outcome.Ok).answer
        assertEquals(listOf("e1"), answer.citations.map { it.id })
        assertEquals(listOf("events_by_year"), answer.toolTrace)
    }

    @Test
    fun answer_without_citations_fails_closed() = runTest {
        val provider = Scripted(listOf(LlmTurn(text = "755 年发生了安史之乱。")))
        val outcome = AiOrchestrator(registry(), provider).ask("755 年发生了什么？")
        assertTrue(outcome is AiOrchestrator.Outcome.Failed)
    }

    @Test
    fun tool_failure_is_not_swallowed() = runTest {
        val failing = object : AtlasTool {
            override val spec = ToolSpec("events_by_year", "查年", buildJsonObject { put("type", "object") })
            override suspend fun run(args: JsonObject) = ToolResult.failure("该年没有收录")
        }
        val provider = Scripted(
            listOf(LlmTurn(text = null, toolCalls = listOf(LlmToolCall("events_by_year", buildJsonObject {})))),
        )
        val outcome = AiOrchestrator(ToolRegistry(listOf(failing)), provider).ask("1066 年发生了什么？")
        assertTrue(outcome is AiOrchestrator.Outcome.Failed)
        assertTrue((outcome as AiOrchestrator.Outcome.Failed).reason.contains("没有收录"))
    }

    @Test
    fun provider_error_and_step_limit_are_reported() = runTest {
        val noKey = AiOrchestrator(registry(), NoLlm).ask("755 年发生了什么？")
        assertTrue(noKey is AiOrchestrator.Outcome.Failed)

        val looping = Scripted(List(5) {
            LlmTurn(text = null, toolCalls = listOf(LlmToolCall("events_by_year", buildJsonObject { put("year", 755) })))
        })
        val outcome = AiOrchestrator(registry(), looping, maxSteps = 3).ask("755 年发生了什么？")
        assertTrue((outcome as AiOrchestrator.Outcome.Failed).reason.contains("超过 3 步"))
    }
}
