package app.yuji.atlas.core.ai

import app.yuji.atlas.core.pack.Dimension
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenAiCompatibleLlmProviderTest {

    private class FakeTransport(
        private val onPost: (url: String, headers: Map<String, String>, body: String) -> HttpResponse = { _, _, _ ->
            HttpResponse(200, "{}")
        },
        private val onGet: (url: String, headers: Map<String, String>) -> HttpResponse = { _, _ ->
            HttpResponse(200, "{}")
        },
    ) : HttpTransport {
        override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResponse =
            onGet(url, headers)

        override suspend fun postJson(
            url: String,
            headers: Map<String, String>,
            body: String,
            timeoutMs: Long,
        ): HttpResponse = onPost(url, headers, body)
    }

    @Test
    fun ollama_url_auto_appends_v1_and_secret_is_masked() {
        val ollama = AiEndpointProfile(
            id = "local",
            label = "Ollama",
            preset = AiProviderPreset.OLLAMA,
            baseUrl = "http://localhost:11434/",
            model = "qwen2.5:7b",
        )
        assertEquals("http://localhost:11434/v1/chat/completions", ollama.chatCompletionsUrl())
        assertEquals("http://localhost:11434/v1/models", ollama.modelsUrl())
        assertEquals(emptyList(), ollama.validate())

        assertEquals("未配置", maskSecretText(""))
        assertEquals("****", maskSecretText("12345678"))
        assertEquals("abcd****wxyz", maskSecretText("abcdef123456wxyz"))
    }

    @Test
    fun parses_tool_calls_and_reasoning_content() = runTest {
        var capturedAuth: String? = null
        val responseJson = """
            {
              "choices": [{
                "message": {
                  "content": null,
                  "reasoning_content": "先查公元 755 年事件",
                  "tool_calls": [{
                    "id": "call_1",
                    "type": "function",
                    "function": {
                      "name": "events_by_year",
                      "arguments": "{\"year\":755}"
                    }
                  }]
                }
              }]
            }
        """.trimIndent()
        val transport = FakeTransport(onPost = { _, headers, _ ->
            capturedAuth = headers["Authorization"]
            HttpResponse(200, responseJson)
        })
        val profile = AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK)
        val provider = OpenAiCompatibleLlmProvider(profile, { "test-token-value" }, transport)
        val turn = provider.complete(
            LlmRequest(system = "sys", user = "755 年发生了什么", tools = emptyList(), maxTokens = 512),
        )
        assertEquals("Bearer test-token-value", capturedAuth)
        assertEquals("先查公元 755 年事件", turn.reasoning)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("events_by_year", turn.toolCalls[0].toolId)
        assertEquals("call_1", turn.toolCalls[0].callId)
        assertEquals("755", turn.toolCalls[0].arguments["year"].toString())
    }

    @Test
    fun classifies_context_overflow_and_probes_models() = runTest {
        val overflow = OpenAiCompatibleLlmProvider.classifyError(
            400,
            """{"error":{"code":"context_length_exceeded"}}""",
        )
        assertEquals(LlmErrorKind.CONTEXT_LENGTH_EXCEEDED, overflow.first)

        val auth = OpenAiCompatibleLlmProvider.classifyError(401, "unauthorized")
        assertEquals(LlmErrorKind.AUTH, auth.first)

        val transport = FakeTransport(onGet = { _, _ ->
            HttpResponse(200, """{"data":[{"id":"deepseek-chat"},{"id":"deepseek-reasoner"}]}""")
        })
        val profile = AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK)
        val probe = OpenAiCompatibleLlmProvider(profile, { "tok" }, transport).probeModels()
        assertTrue(probe.ok)
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), probe.models)
    }

    @Test
    fun sse_frame_parser_and_tool_package_activation() {
        assertEquals("""{"a":1}""", OpenAiCompatibleLlmProvider.parseSseFrame("event: msg\ndata: {\"a\":1}\n\n"))
        assertEquals(null, OpenAiCompatibleLlmProvider.parseSseFrame(": keepalive\n\n"))
        assertEquals(null, OpenAiCompatibleLlmProvider.parseSseFrame("data: [DONE]\n\n"))

        val corePkg = object : AtlasToolPackage {
            override val id = "core"
            override fun tools() = listOf(dummyTool("events_by_year"))
        }
        val geoPkg = object : AtlasToolPackage {
            override val id = "geo-extra"
            override val requiredDimensions = setOf(Dimension.GEOMETRY)
            override fun tools() = listOf(dummyTool("region_detail"))
        }
        val pkgReg = ToolPackageRegistry(listOf(corePkg, geoPkg))
        assertEquals(listOf("core"), pkgReg.activePackageIds(setOf(Dimension.EVENTS)))
        assertFalse(pkgReg.buildRegistry(setOf(Dimension.EVENTS)).specs().any { it.id == "region_detail" })
        assertTrue(pkgReg.buildRegistry(setOf(Dimension.EVENTS, Dimension.GEOMETRY)).specs().any { it.id == "region_detail" })
    }

    @Test
    fun multi_step_tool_wire_order_matches_openai_spec() = runTest {
        val postedBodies = mutableListOf<String>()
        var callCount = 0
        val transport = FakeTransport(onPost = { _, _, body ->
            postedBodies += body
            callCount++
            if (callCount == 1) {
                HttpResponse(
                    200,
                    """{"choices":[{"message":{"content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"events_by_year","arguments":"{\"year\":755}"}}]}}]}""",
                )
            } else {
                HttpResponse(200, """{"choices":[{"message":{"content":"755 年爆发安史之乱。"}}]}""")
            }
        })
        val tool = object : AtlasTool {
            override val spec = ToolSpec("events_by_year", "查年", buildJsonObject { put("type", "object") })
            override suspend fun run(args: JsonObject) = ToolResult(
                ok = true,
                data = buildJsonObject { put("year", 755) },
                citations = listOf(Citation(CitationKind.EVENT, "e1", "安史之乱", 755)),
            )
        }
        val provider = OpenAiCompatibleLlmProvider(
            AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK),
            { "tok" },
            transport,
        )
        val outcome = AiOrchestrator(ToolRegistry(listOf(tool)), provider).ask("755 年发生了什么？")
        assertTrue(outcome is AiOutcome.Ok)
        assertEquals(2, postedBodies.size)
        // 第二次请求必须严格为 [system, user, assistant(tool_calls), tool]，末尾绝不重复追加 user
        val secondBody = postedBodies[1]
        val userIdx = secondBody.indexOf("\"role\":\"user\"")
        val assistantIdx = secondBody.indexOf("\"role\":\"assistant\"")
        val toolIdx = secondBody.indexOf("\"role\":\"tool\"")
        assertTrue(userIdx in 0 until assistantIdx && assistantIdx < toolIdx)
        assertEquals(userIdx, secondBody.lastIndexOf("\"role\":\"user\""))
    }

    @Test
    fun completeStream_emits_deltas_and_assembles_fragmented_tool_calls() = runTest {
        val ssePayload = listOf(
            """data: {"choices":[{"delta":{"content":"公元前 119 年，"}}]}""",
            """data: {"choices":[{"delta":{"content":"卫青与霍去病出击漠北。"}}]}""",
            """data: [DONE]""",
        ).joinToString("\n")

        val streamingTransport = object : HttpTransport {
            override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long) =
                HttpResponse(200, "{}")

            override suspend fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long) =
                HttpResponse(200, ssePayload)

            override suspend fun postJsonStream(
                url: String,
                headers: Map<String, String>,
                body: String,
                timeoutMs: Long,
                onLine: suspend (String) -> Unit,
            ): HttpResponse {
                assertTrue(body.contains("\"stream\":true"))
                for (line in ssePayload.lineSequence()) onLine(line)
                return HttpResponse(200, "")
            }
        }

        val deltas = mutableListOf<String>()
        val provider = OpenAiCompatibleLlmProvider(
            AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK),
            { "tok" },
            streamingTransport,
        )
        val turn = provider.completeStream(
            LlmRequest(system = "sys", user = "讲讲漠北之战", tools = emptyList()),
        ) { delta -> deltas += delta }

        assertEquals(listOf("公元前 119 年，", "卫青与霍去病出击漠北。"), deltas)
        assertEquals("公元前 119 年，卫青与霍去病出击漠北。", turn.text)
        assertTrue(turn.toolCalls.isEmpty())

        // 验证分片到达的 tool_calls 组装（先发 id/name，再分两段发 arguments JSON）
        val toolSseLines = listOf(
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_42","function":{"name":"events_by_year","arguments":"{\"ye"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ar\":-119}"}}]}}]}""",
            """data: [DONE]""",
        )
        val toolTransport = object : HttpTransport {
            override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long) =
                HttpResponse(200, "{}")

            override suspend fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long) =
                HttpResponse(200, "")

            override suspend fun postJsonStream(
                url: String,
                headers: Map<String, String>,
                body: String,
                timeoutMs: Long,
                onLine: suspend (String) -> Unit,
            ): HttpResponse {
                for (line in toolSseLines) onLine(line)
                return HttpResponse(200, "")
            }
        }
        val toolTurn = OpenAiCompatibleLlmProvider(
            AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK),
            { "tok" },
            toolTransport,
        ).completeStream(
            LlmRequest(system = "sys", user = "查 -119", tools = emptyList()),
        ) {}
        assertEquals(1, toolTurn.toolCalls.size)
        assertEquals("call_42", toolTurn.toolCalls[0].callId)
        assertEquals("events_by_year", toolTurn.toolCalls[0].toolId)
        assertEquals("-119", toolTurn.toolCalls[0].arguments["year"].toString())
    }

    @Test
    fun completeStream_returns_error_on_inline_sse_error_and_separates_unindexed_tool_calls() = runTest {
        val errorSse = listOf(
            """data: {"choices":[{"delta":{"content":"前半句"}}]}""",
            """data: {"error":{"code":"context_length_exceeded","message":"context window full"}}""",
        )
        val errorTransport = object : HttpTransport {
            override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long) =
                HttpResponse(200, "{}")

            override suspend fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long) =
                HttpResponse(200, "")

            override suspend fun postJsonStream(
                url: String,
                headers: Map<String, String>,
                body: String,
                timeoutMs: Long,
                onLine: suspend (String) -> Unit,
            ): HttpResponse {
                for (line in errorSse) onLine(line)
                return HttpResponse(200, "")
            }
        }
        val provider = OpenAiCompatibleLlmProvider(
            AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK),
            { "tok" },
            errorTransport,
        )
        val errTurn = provider.completeStream(LlmRequest(system = "sys", user = "hi", tools = emptyList())) {}
        assertEquals("context window full", errTurn.error)
        assertEquals(LlmErrorKind.CONTEXT_LENGTH_EXCEEDED, errTurn.errorKind)

        // 验证无 index 字段时按 rawId 变化分配独立槽位
        val noIndexLines = listOf(
            """data: {"choices":[{"delta":{"tool_calls":[{"id":"call_a","function":{"name":"events_by_year","arguments":"{\"year\":755}"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"id":"call_b","function":{"name":"places_by_year","arguments":"{\"year\":755}"}}]}}]}""",
            """data: [DONE]""",
        )
        val noIndexTransport = object : HttpTransport {
            override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long) =
                HttpResponse(200, "{}")

            override suspend fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long) =
                HttpResponse(200, "")

            override suspend fun postJsonStream(
                url: String,
                headers: Map<String, String>,
                body: String,
                timeoutMs: Long,
                onLine: suspend (String) -> Unit,
            ): HttpResponse {
                for (line in noIndexLines) onLine(line)
                return HttpResponse(200, "")
            }
        }
        val turn = OpenAiCompatibleLlmProvider(
            AiEndpointProfile.fromPreset("ds", AiProviderPreset.DEEPSEEK),
            { "tok" },
            noIndexTransport,
        ).completeStream(LlmRequest(system = "sys", user = "hi", tools = emptyList())) {}
        assertEquals(2, turn.toolCalls.size)
        assertEquals("call_a", turn.toolCalls[0].callId)
        assertEquals("events_by_year", turn.toolCalls[0].toolId)
        assertEquals("call_b", turn.toolCalls[1].callId)
        assertEquals("places_by_year", turn.toolCalls[1].toolId)
    }

    private fun dummyTool(id: String) = object : AtlasTool {
        override val spec = ToolSpec(id, "desc", buildJsonObject { put("type", "object") })
        override suspend fun run(args: JsonObject) = ToolResult(ok = true)
    }
}
