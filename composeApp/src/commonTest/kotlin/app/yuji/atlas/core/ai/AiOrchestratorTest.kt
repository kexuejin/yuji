package app.yuji.atlas.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        val requests = mutableListOf<LlmRequest>()
        override suspend fun complete(request: LlmRequest): LlmTurn {
            requests += request
            return turns[i++]
        }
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
        val answer = outcome.answer
        assertEquals(AiMode.STRICT_FACT, answer.mode)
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
        assertTrue(outcome.reason.contains("没有收录"))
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

    @Test
    fun guided_story_recovers_on_tool_miss_and_strips_invalid_anchors() = runTest {
        val missingPerson = object : AtlasTool {
            override val spec = ToolSpec("person", "查人", buildJsonObject { put("type", "object") })
            override suspend fun run(args: JsonObject) = ToolResult.failure("没有找到人物：平阳公主")
        }
        val replyWithFollowUps = """
            平阳公主是汉武帝长姐，早年府中提拔了卫子夫与卫青。
            ```followups
            {"followUps":[
              {"label":"卫青与霍去病是什么关系？","intent":"PERSON_LINK","anchorKind":"PERSON","anchorId":"weiqing","anchorYear":-119},
              {"label":"看看编造锚点","intent":"CAUSALITY","anchorKind":"EVENT","anchorId":"fake_id_999"}
            ]}
            ```
        """.trimIndent()
        val provider = Scripted(
            listOf(
                LlmTurn(null, listOf(LlmToolCall("person", buildJsonObject { put("name", "平阳公主") }, "c1"))),
                LlmTurn(text = replyWithFollowUps),
            ),
        )
        val validator = AnchorValidator { kind, id -> kind == CitationKind.PERSON && id == "weiqing" }
        val outcome = AiOrchestrator(ToolRegistry(listOf(missingPerson)), provider, anchorValidator = validator)
            .askGuided("讲讲平阳公主", GuideContext(year = -119, dynastyKey = "xihan"))

        assertTrue(outcome is AiOrchestrator.Outcome.Ok)
        val ans = outcome.answer
        assertEquals(AiMode.GUIDED_STORY, ans.mode)
        assertTrue(ans.isGroundedFallback)
        assertFalse(ans.text.contains("```followups"))
        assertEquals(2, ans.followUps.size)
        assertEquals("weiqing", ans.followUps[0].anchorId)
        assertNull(ans.followUps[1].anchorId)
        assertNull(ans.followUps[1].anchorKind)
    }

    @Test
    fun guided_story_falls_back_to_local_followups_when_json_is_malformed() = runTest {
        val provider = Scripted(
            listOf(
                LlmTurn(null, listOf(LlmToolCall("events_by_year", buildJsonObject { put("year", 755) }))),
                LlmTurn(text = "天宝十四载安史之乱爆发。\n```followups\n{not valid json"),
            ),
        )
        val outcome = AiOrchestrator(registry(), provider).askGuided("讲讲安史之乱", GuideContext(year = 755))
        assertTrue(outcome is AiOrchestrator.Outcome.Ok)
        val ans = outcome.answer
        assertEquals("天宝十四载安史之乱爆发。", ans.text)
        assertTrue(ans.followUps.isNotEmpty())
        assertFalse(ans.isGroundedFallback)
    }

    @Test
    fun cancellation_exception_is_propagated_not_swallowed() = runTest {
        val cancelling = object : LlmProvider {
            override val id = "cancel"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                throw CancellationException("user stopped")
            }
        }
        assertFailsWith<CancellationException> {
            AiOrchestrator(registry(), cancelling).askGuided("讲讲长安")
        }
    }

    @Test
    fun progress_callback_reports_tool_calls_and_hides_followup_fence_in_preview() = runTest {
        val streamingProvider = object : LlmProvider {
            override val id = "stream-fake"
            private var step = 0
            override suspend fun complete(request: LlmRequest): LlmTurn = completeStream(request) {}
            override suspend fun completeStream(request: LlmRequest, onTextDelta: (String) -> Unit): LlmTurn {
                step++
                return if (step == 1) {
                    LlmTurn(null, listOf(LlmToolCall("events_by_year", buildJsonObject { put("year", 755) }, "c1")))
                } else {
                    val chunks = listOf(
                        "天宝十四载，",
                        "安史之乱爆发。\n",
                        "```fol",
                        "lowups\n{\"followUps\":[{\"label\":\"查李白\",\"intent\":\"PERSON_LINK\"}]}\n```",
                    )
                    val full = StringBuilder()
                    for (c in chunks) {
                        full.append(c)
                        onTextDelta(c)
                    }
                    LlmTurn(text = full.toString())
                }
            }
        }
        val progressLog = mutableListOf<GuideProgress>()
        val outcome = AiOrchestrator(registry(), streamingProvider).askGuided(
            question = "讲讲安史之乱",
            context = GuideContext(year = 755),
            onProgress = { progressLog += it },
        )
        assertTrue(outcome is AiOrchestrator.Outcome.Ok)
        assertTrue(progressLog.any { it == GuideProgress.CallingTool("events_by_year") })
        val previews = progressLog.filterIsInstance<GuideProgress.StreamingText>().map { it.preview }
        assertTrue(previews.isNotEmpty())
        assertTrue(previews.all { !it.contains("```") && !it.contains("followUps") })
        assertEquals("天宝十四载，安史之乱爆发。", previews.last())
    }
}
