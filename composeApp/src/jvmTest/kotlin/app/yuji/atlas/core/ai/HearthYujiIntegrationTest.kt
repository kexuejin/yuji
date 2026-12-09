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

        val ok = assertIs<AiOutcome.Ok>(outcome)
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
        assertIs<AiOutcome.Ok>(t1)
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
        val ok3 = assertIs<AiOutcome.Ok>(t3)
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

    @Test
    fun openCodePresetInjectsSessionHeaderIntoHearthRequests() = runTest {
        val capturedHeaders = mutableListOf<Map<String, String>>()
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
                capturedHeaders += headers
                onLine("""data: {"choices":[{"delta":{"content":"贞观之治始于公元627年。"},"finish_reason":"stop"}]}""")
                onLine("")
                onLine("data: [DONE]")
                onLine("")
                return HttpResponse(200, "")
            }
        }

        val profile = AiEndpointProfile.fromPreset("opencode", AiProviderPreset.OPENCODE)
        assertEquals("https://opencode.ai/zen/go/v1", profile.normalizedBaseUrl())
        assertEquals("deepseek-v4.1-flash", profile.model)
        assertTrue(profile.isOpenCodeEndpoint())

        val session = YujiHearthSession(
            registry = ToolRegistry(listOf(FakeEventsTool())),
            profile = profile,
            apiKeyProvider = { "oc_sk_unit_test_dummy" },
            transport = transport,
            sessionId = "yuji-guide-opencode",
        )
        val outcome = session.ask("贞观之治从哪年开始？")
        val ok = assertIs<AiOutcome.Ok>(outcome)
        assertTrue(ok.answer.text.contains("627"))
        assertEquals(1, capturedHeaders.size)
        assertEquals("yuji-guide-opencode", capturedHeaders.first()["x-opencode-session"])
    }

    @Test
    fun liveOpenCodeDeepSeekHearthEndToEnd() = kotlinx.coroutines.runBlocking {
        val apiKey = System.getenv("YUJI_OPENCODE_API_KEY")?.trim().orEmpty()
        if (apiKey.isEmpty()) return@runBlocking

        val loreFile = listOf(
            java.io.File("src/commonMain/composeResources/files/atlas/lore.json.gz"),
            java.io.File("../composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
        ).firstOrNull { it.isFile } ?: error("找不到 lore.json.gz")
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPInputStream(loreFile.inputStream()).use { it.copyTo(out) }
        val repo = app.yuji.atlas.data.AtlasRepository()
        check(repo.loadFromJsonText("""{"lore":${out.toString("UTF-8")},"snapshots":[]}""").isSuccess)

        val corePkg = object : AtlasToolPackage {
            override val id = "core-atlas"
            override fun tools() = AtlasQueryTools(repo).all()
        }
        val registry = ToolPackageRegistry(
            listOf(corePkg, NarrativeToolPackage()),
        ).buildRegistry(
            setOf(
                app.yuji.atlas.core.pack.Dimension.EVENTS,
                app.yuji.atlas.core.pack.Dimension.PERSONS,
                app.yuji.atlas.core.pack.Dimension.RELATIONS,
                app.yuji.atlas.core.pack.Dimension.WORLD_SYNC,
            ),
        )
        val anchorValidator = AnchorValidator { kind, id ->
            when (kind) {
                CitationKind.EVENT -> repo.findEventById(id) != null
                CitationKind.PERSON -> repo.findPerson(id) != null
                CitationKind.PLACE -> repo.findPlace(id) != null
                CitationKind.CITY -> repo.cities().any { it.modern == id }
                CitationKind.PASS -> repo.passes().any { it.key == id }
                CitationKind.POLITY -> repo.polities().any { it.key == id }
                CitationKind.SNAPSHOT -> repo.snapshots().any { it.name == id }
            }
        }

        val profile = AiEndpointProfile.fromPreset("opencode-live", AiProviderPreset.OPENCODE)
        val transport = platformHttpTransport()

        // 1. Probe /models via OpenAiCompatibleLlmProvider
        val probe = OpenAiCompatibleLlmProvider(
            profile = profile,
            credentialProvider = { apiKey },
            transport = transport,
        ).probeModels()
        println("[LIVE] probe ok=${probe.ok} detail=${probe.detail} models=${probe.models.take(8)}")
        assertTrue(probe.ok, "OpenCode Go /models probe failed: ${probe.detail}")
        assertTrue("deepseek-v4.1-flash" in probe.models, "Expected deepseek-v4.1-flash in ${probe.models}")

        // 2. Live Hearth multi-turn session with real Yuji atlas tools
        val session = YujiHearthSession(
            registry = registry,
            profile = profile,
            apiKeyProvider = { apiKey },
            transport = transport,
            anchorValidator = anchorValidator,
            sessionId = "yuji-live-verify-${System.currentTimeMillis()}",
        )

        val t1Start = System.currentTimeMillis()
        var t1StreamEvents = 0
        val t1Tools = mutableListOf<String>()
        val t1Outcome = session.ask(
            question = "公元755年发生了什么大事？请先查询图集工具，用中文简要概括当时的局势。",
            strategy = GuidedStoryStrategy,
            context = GuideContext(year = 755, dynastyKey = "tang", entityLabel = "安史之乱", locale = "zh-Hans"),
        ) { p ->
            when (p) {
                is GuideProgress.CallingTool -> t1Tools += p.toolId
                is GuideProgress.StreamingText -> t1StreamEvents++
            }
        }
        val t1Ms = System.currentTimeMillis() - t1Start
        val t1Ok = assertIs<AiOutcome.Ok>(t1Outcome, "Turn 1 failed: $t1Outcome")
        println("[LIVE] Turn1 ${t1Ms}ms tools=$t1Tools trace=${t1Ok.answer.toolTrace} streamEvents=$t1StreamEvents citations=${t1Ok.answer.citations.size} followUps=${t1Ok.answer.followUps.size}")
        println("[LIVE] Turn1 citations detail=${t1Ok.answer.citations.take(6).map { "${it.kind}:${it.id}(${it.label})" }}")
        println("[LIVE] Turn1 answer=${t1Ok.answer.text}")
        assertTrue(t1Ok.answer.text.isNotBlank())
        assertTrue(t1Ok.answer.toolTrace.isNotEmpty(), "Expected Hearth to invoke at least one Yuji atlas tool")
        assertTrue(t1Ok.answer.citations.isNotEmpty(), "Expected grounded citations from Yuji atlas")
        assertTrue(t1StreamEvents > 0, "Expected streaming preview events")

        val t2Start = System.currentTimeMillis()
        var t2StreamEvents = 0
        val t2Outcome = session.ask(
            question = "这件事和李白有什么关联？请查询李白的人物信息后简要回答。",
            strategy = GuidedStoryStrategy,
            context = GuideContext(year = 755, dynastyKey = "tang", entityLabel = "李白", locale = "zh-Hans"),
        ) { p ->
            if (p is GuideProgress.StreamingText) t2StreamEvents++
        }
        val t2Ms = System.currentTimeMillis() - t2Start
        val t2Ok = assertIs<AiOutcome.Ok>(t2Outcome, "Turn 2 failed: $t2Outcome")
        println("[LIVE] Turn2 ${t2Ms}ms trace=${t2Ok.answer.toolTrace} streamEvents=$t2StreamEvents citations=${t2Ok.answer.citations.size} followUps=${t2Ok.answer.followUps.size}")
        println("[LIVE] Turn2 answer=${t2Ok.answer.text}")
        assertEquals(2, session.history().size)
        val snap = session.snapshotJson()
        println("[LIVE] snapshotJson length=${snap?.length ?: 0}")
        assertTrue(!snap.isNullOrBlank())
    }
}
