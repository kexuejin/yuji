package app.yuji.atlas.core.ai

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiSessionTest {

    private fun emptyRegistry() = ToolRegistry(emptyList())

    @Test
    fun sliding_window_caps_history_at_max_turns() = runTest {
        val seenHistorySizes = mutableListOf<Int>()
        val provider = object : LlmProvider {
            override val id = "echo"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                seenHistorySizes += request.history.size
                return LlmTurn(text = "回答：${request.user}")
            }
        }
        val session = AiSession(AiOrchestrator(emptyRegistry(), provider), maxTurns = 3)
        repeat(5) { idx ->
            val res = session.ask("问题 $idx")
            assertTrue(res is AiOrchestrator.Outcome.Ok)
        }
        assertEquals(3, session.history().size)
        // 每轮 2 条消息（user + assistant），最多 3 轮 = 6 条历史消息
        assertEquals(listOf(0, 2, 4, 6, 6), seenHistorySizes)
    }

    @Test
    fun context_overflow_compacts_history_and_retries_once() = runTest {
        var calls = 0
        val historySizes = mutableListOf<Int>()
        val provider = object : LlmProvider {
            override val id = "overflow-once"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                calls++
                historySizes += request.history.size
                if (calls == 5) {
                    return LlmTurn(
                        text = null,
                        error = "context_length_exceeded",
                        errorKind = LlmErrorKind.CONTEXT_LENGTH_EXCEEDED,
                    )
                }
                return LlmTurn(text = "答复 #$calls")
            }
        }
        val session = AiSession(AiOrchestrator(emptyRegistry(), provider), maxTurns = 6)
        repeat(4) { i -> assertTrue(session.ask("第 $i 轮") is AiOrchestrator.Outcome.Ok) }
        val retried = session.ask("触发溢出的第 5 轮")
        assertTrue(retried is AiOrchestrator.Outcome.Ok)
        // 第 5 次调用带 8 条历史触发溢出，裁半后第 6 次调用只带 4 条历史重试成功
        assertEquals(listOf(0, 2, 4, 6, 8, 4), historySizes)
        assertEquals(3, session.history().size)
    }

    @Test
    fun tool_payloads_are_not_carried_into_subsequent_session_turns() = runTest {
        val tool = object : AtlasTool {
            override val spec = ToolSpec("big_tool", "返回大段数据", buildJsonObject { put("type", "object") })
            override suspend fun run(args: JsonObject) = ToolResult(
                ok = true,
                data = buildJsonObject { put("huge", "X".repeat(500)) },
                citations = listOf(Citation(CitationKind.EVENT, "e1", "事件", 755)),
            )
        }
        val recordedRequests = mutableListOf<LlmRequest>()
        var step = 0
        val provider = object : LlmProvider {
            override val id = "tool-once"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                recordedRequests += request
                return when (step++) {
                    0 -> LlmTurn(null, listOf(LlmToolCall("big_tool", buildJsonObject {})))
                    1 -> LlmTurn("第一轮回答正文")
                    else -> LlmTurn("第二轮回答正文")
                }
            }
        }
        val session = AiSession(AiOrchestrator(ToolRegistry(listOf(tool)), provider))
        assertTrue(session.ask("第一轮") is AiOrchestrator.Outcome.Ok)
        assertTrue(session.ask("第二轮") is AiOrchestrator.Outcome.Ok)

        val secondTurnReq = recordedRequests.last()
        assertTrue(secondTurnReq.history.none { it.role == LlmMessage.Role.TOOL })
        assertTrue(secondTurnReq.history.none { it.content.contains("XXXXX") })
    }
}
