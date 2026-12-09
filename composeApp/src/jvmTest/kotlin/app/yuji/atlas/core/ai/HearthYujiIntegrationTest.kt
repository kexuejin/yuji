package app.yuji.atlas.core.ai

import io.github.kexuejin.hearth.HearthJson
import io.github.kexuejin.hearth.SessionConfig
import io.github.kexuejin.hearth.SubagentSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import uniffi.hearth_uniffi.HearthSession
import uniffi.hearth_uniffi.providerPresetsJson
import uniffi.hearth_uniffi.sessionConfigFromPresetJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HearthYujiIntegrationTest {

    private class FakeEventsTool : AtlasTool {
        override val spec = ToolSpec(
            id = "events_by_year",
            description = "Query historical events for a given year",
            parameters = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("year", buildJsonObject { put("type", "integer") })
                })
                put("required", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("year"))))
            },
        )

        override suspend fun run(args: JsonObject): ToolResult {
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("year", 208)
                    put("event", "赤壁之战")
                },
                citations = listOf(
                    Citation(
                        kind = CitationKind.EVENT,
                        id = "evt_chibi_208",
                        label = "赤壁之战（208年）",
                        year = 208,
                    ),
                ),
            )
        }
    }

    private class ScriptedSseTransport(
        private val responses: List<List<String>>,
    ) : HttpTransport {
        private var idx = 0
        val capturedBodies = mutableListOf<String>()

        override suspend fun getJson(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Long,
        ): HttpResponse = HttpResponse(200, "{}")

        override suspend fun postJson(
            url: String,
            headers: Map<String, String>,
            body: String,
            timeoutMs: Long,
        ): HttpResponse = HttpResponse(200, "")

        override suspend fun postJsonStream(
            url: String,
            headers: Map<String, String>,
            body: String,
            timeoutMs: Long,
            onLine: suspend (String) -> Unit,
        ): HttpResponse {
            capturedBodies += body
            val lines = responses.getOrElse(idx++) { emptyList() }
            for (line in lines) {
                onLine(line)
            }
            return HttpResponse(200, "")
        }
    }

    @Test
    fun hearthGuideExecutesYujiToolCollectsCitationsStreamsPreviewAndPersistsSnapshot() = runTest {
        val registry = ToolRegistry(listOf(FakeEventsTool()))
        val transport = ScriptedSseTransport(
            responses = listOf(
                listOf(
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_ev_1","type":"function","function":{"name":"events_by_year","arguments":"{\"year\":208}"}}]},"finish_reason":"tool_calls"}]}""",
                    "",
                    "data: [DONE]",
                    "",
                ),
                listOf(
                    """data: {"choices":[{"delta":{"content":"公元208年爆发赤壁之战，"}}]}""",
                    "",
                    """data: {"choices":[{"delta":{"content":"奠定三国鼎立雏形。\n```followups\n[{\"label\":\"孙刘联军如何破曹？\",\"intent\":\"CAUSALITY\"}]\n```"},"finish_reason":"stop"}],"usage":{"prompt_tokens":120,"completion_tokens":36,"total_tokens":156}}""",
                    "",
                    "data: [DONE]",
                    "",
                ),
            ),
        )

        val profile = AiEndpointProfile.fromPreset("local", AiProviderPreset.OPENAI_COMPAT)
        val guide = YujiHearthGuide(
            registry = registry,
            profile = profile,
            apiKey = "sk-yuji-verify",
            transport = transport,
            context = GuideContext(year = 208, entityLabel = "赤壁之战"),
        )

        val progressLog = mutableListOf<GuideProgress>()
        val outcome = guide.askGuided("讲讲公元208年的赤壁之战") { progressLog += it }

        val ok = assertIs<AiOrchestrator.Outcome.Ok>(outcome)
        assertTrue(ok.answer.text.contains("赤壁之战"), ok.answer.text)
        assertFalse(ok.answer.text.contains("```followups"), "followups fence should be stripped")
        assertEquals(listOf("evt_chibi_208"), ok.answer.citations.map { it.id })
        assertEquals(listOf("events_by_year"), ok.answer.toolTrace)
        assertTrue(progressLog.any { it is GuideProgress.CallingTool && it.toolId == "events_by_year" })
        assertTrue(progressLog.any { it is GuideProgress.StreamingText })
        assertEquals(2, transport.capturedBodies.size)
        assertTrue(transport.capturedBodies[1].contains("赤壁之战"))

        // Verify snapshot serialization & restore across restarts.
        val snap = guide.snapshotJson()
        assertTrue(snap.contains("evt_chibi_208") || snap.contains("赤壁之战"))
        val restored = YujiHearthGuide(
            registry = registry,
            profile = profile,
            apiKey = "sk-yuji-verify",
            transport = ScriptedSseTransport(emptyList()),
            initialSnapshotJson = snap,
        )
        assertTrue(restored.snapshotJson().isNotBlank())
    }

    @Test
    fun hearthNativePresetsCheckpointsAndSubagentWorkInsideYujiJvm() {
        val presets = HearthJson.parseToJsonElement(providerPresetsJson()).jsonArray
        assertTrue(presets.size >= 22, "expected >=22 presets, got ${presets.size}")

        val claudeCfgJson = sessionConfigFromPresetJson(
            "claude",
            "sk-ant-test",
            null,
            null,
            "You are Yuji historical guide.",
        )
        val claudeCfg = HearthJson.decodeFromString(SessionConfig.serializer(), claudeCfgJson)
        assertEquals("anthropic_messages", claudeCfg.provider)

        val session = HearthSession.fromConfigJson(claudeCfgJson)
        val cp1 = session.createCheckpoint("init")
        assertTrue(cp1.startsWith("cp_"))

        val subSpecJson = HearthJson.encodeToString(
            SubagentSpec.serializer(),
            SubagentSpec(
                role = "chronicle_checker",
                systemPrompt = "Verify dynasty dates concisely.",
                maxTurns = 2,
            ),
        )
        val child = session.spawnSubagentJson(subSpecJson)
        child.pushUserMessage("check 208 CE")
        val childStep = child.stepJson()
        assertTrue(childStep.contains("send_http"), childStep)
        assertTrue(childStep.contains("Verify dynasty dates concisely."), childStep)
    }

    @Test
    fun yujiHearthSessionSupportsMultiTurnContextSwitchAndCancellationRecovery() = runTest {
        val registry = ToolRegistry(listOf(FakeEventsTool()))
        var callCount = 0
        val capturedBodies = mutableListOf<String>()
        val transport = object : HttpTransport {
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
                capturedBodies += body
                when (++callCount) {
                    1 -> {
                        onLine("""data: {"choices":[{"delta":{"content":"赤壁之战发生于208年。"},"finish_reason":"stop"}]}""")
                        onLine("")
                        onLine("data: [DONE]")
                        onLine("")
                    }
                    2 -> {
                        // Simulate user tapping "停止" mid-stream
                        throw CancellationException("user cancelled")
                    }
                    else -> {
                        onLine("""data: {"choices":[{"delta":{"content":"此后刘备入蜀，曹魏稳固北方。"},"finish_reason":"stop"}]}""")
                        onLine("")
                        onLine("data: [DONE]")
                        onLine("")
                    }
                }
                return HttpResponse(200, "")
            }
        }

        val profile = AiEndpointProfile.fromPreset("ollama", AiProviderPreset.OLLAMA)
        val session = YujiHearthSession(
            registry = registry,
            profile = profile,
            apiKeyProvider = { null }, // Ollama allows blank API key
            transport = transport,
        )

        // Turn 1: initial context
        val t1 = session.ask(
            question = "讲讲赤壁之战",
            context = GuideContext(year = 208, entityLabel = "赤壁之战"),
        )
        assertIs<AiOrchestrator.Outcome.Ok>(t1)
        assertEquals(1, session.history().size)

        // Turn 2: cancelled mid-stream -> must rethrow CancellationException & roll back Rust state
        var cancelled = false
        try {
            session.ask(
                question = "这轮会被中途取消",
                context = GuideContext(year = 214, entityLabel = "益州"),
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled, "CancellationException should propagate")
        assertEquals(1, session.history().size)

        // Turn 3: follow-up with updated context -> must succeed cleanly on the same session
        val t3 = session.ask(
            question = "战后三方格局如何演变？",
            context = GuideContext(year = 220, entityLabel = "洛阳"),
        )
        val ok3 = assertIs<AiOrchestrator.Outcome.Ok>(t3)
        assertTrue(ok3.answer.text.contains("刘备入蜀"), ok3.answer.text)
        assertEquals(2, session.history().size)
        assertEquals("战后三方格局如何演变？", session.history()[1].userQuestion)
        // Verify updated viewport context was injected on Turn 3
        assertTrue(capturedBodies.last().contains("year=220"), capturedBodies.last())
        assertTrue(capturedBodies.last().contains("entity=洛阳"), capturedBodies.last())
        // Verify snapshot contains both completed turns
        val snap = session.snapshotJson()
        assertTrue(!snap.isNullOrBlank() && snap.contains("赤壁之战") && snap.contains("刘备入蜀"))
    }
}
