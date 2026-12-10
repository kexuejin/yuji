package app.yuji.atlas.core.ai

import io.github.kexuejin.hearth.AgentController
import io.github.kexuejin.hearth.ApprovalDecision
import io.github.kexuejin.hearth.ApprovalRequest
import io.github.kexuejin.hearth.HearthEnginePort
import io.github.kexuejin.hearth.HearthJson
import io.github.kexuejin.hearth.HttpRequestSpec
import io.github.kexuejin.hearth.HttpStreamPort
import io.github.kexuejin.hearth.HttpStreamResult
import io.github.kexuejin.hearth.InteractionPort
import io.github.kexuejin.hearth.RiskLevel
import io.github.kexuejin.hearth.SessionConfig
import io.github.kexuejin.hearth.SessionStorePort
import io.github.kexuejin.hearth.ToolCallRequest
import io.github.kexuejin.hearth.ToolExecutionResult
import io.github.kexuejin.hearth.ToolExecutorPort
import io.github.kexuejin.hearth.TurnOutcome
import io.github.kexuejin.hearth.UniffiHearthEngineAdapter
import io.github.kexuejin.hearth.UserQuestionRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import io.github.kexuejin.hearth.ToolSpec as HearthToolSpec

/**
 * Bridges Yuji's zero-dependency [HttpTransport] to Hearth's [HttpStreamPort].
 */
class YujiHttpStreamPort(
    private val transport: HttpTransport,
    private val extraHeaders: Map<String, String> = emptyMap(),
) : HttpStreamPort {
    override suspend fun stream(
        request: HttpRequestSpec,
        onChunk: (ByteArray) -> Unit,
    ): HttpStreamResult {
        val headers = buildMap {
            putAll(extraHeaders)
            request.headers
                .filter { it.size >= 2 }
                .forEach { put(it[0], it[1]) }
        }
        val resp = transport.postJsonStream(
            url = request.url,
            headers = headers,
            body = request.body,
        ) { line ->
            onChunk("$line\n".encodeToByteArray())
        }
        return HttpStreamResult(
            statusCode = resp.statusCode,
            transportError = resp.error ?: if (!resp.isOk && resp.body.isNotBlank()) resp.body else null,
        )
    }
}

/**
 * Drop-in single-context AI guide adapter powered by Hearth's Rust Sans-IO core (`hearth-kmp`),
 * reusing Yuji's read-only [ToolRegistry], [Citation] grounding, [FollowUpParser],
 * and [GuideProgress] streaming callbacks.
 */
class YujiHearthGuide(
    private val registry: ToolRegistry,
    private val profile: AiEndpointProfile,
    private val apiKey: String,
    private val transport: HttpTransport,
    private val strategy: GuideStrategy = GuidedStoryStrategy,
    private val context: GuideContext = GuideContext(),
    private val anchorValidator: AnchorValidator? = null,
    private val store: SessionStorePort? = null,
    private val sessionId: String = "yuji-guide",
    private val providerKind: String = "open_ai_compatible",
    private val maxTurns: Int = 6,
    initialSnapshotJson: String? = null,
) {
    private var engine: HearthEnginePort = if (!initialSnapshotJson.isNullOrBlank()) {
        UniffiHearthEngineAdapter.fromSnapshot(initialSnapshotJson)
    } else {
        UniffiHearthEngineAdapter.fromConfig(
            buildHearthSessionConfig(
                registry = registry,
                profile = profile,
                apiKey = apiKey,
                strategy = strategy,
                context = context,
                providerKind = providerKind,
                maxTurns = maxTurns,
            ),
        )
    }

    /** Export a full JSON snapshot of the underlying Hearth session for persistence across restarts. */
    fun snapshotJson(): String = engine.snapshotJson()

    /** Run one guided historical Q&A turn through Hearth's state machine + SSE decoder. */
    suspend fun askGuided(
        question: String,
        onProgress: ((GuideProgress) -> Unit)? = null,
    ): AiOutcome = runHearthTurn(
        engine = engine,
        registry = registry,
        transport = transport,
        extraHeaders = profile.extraHeaders(sessionId),
        strategy = strategy,
        context = context,
        anchorValidator = anchorValidator,
        store = store,
        sessionId = sessionId,
        prompt = question,
        onProgress = onProgress,
        onEngineRollback = { engine = it },
    )
}

/**
 * 面向 [app.yuji.atlas.ui.AiGuideConversation] 与 [app.yuji.atlas.ui.screens.AiGuideSheet] 的
 * 真实多轮导游会话实现（由 Hearth Rust Sans-IO 引擎驱动）：
 * 1. 按首轮真实 [GuideContext] 延迟初始化 Hearth 会话，后续轮次若地图视口/实体切换，自动向模型补充上下文更新；
 * 2. 取消生成（用户点「停止」或关闭手机抽屉）时，按回合前快照回滚 Rust 状态机，避免中途打断导致后续提问报状态错；
 * 3. 若上游返回 `context_length_exceeded`，自动裁掉较早一半轮次并重建会话重试一次；
 * 4. 完整保留 [Citation] 锚点、流式预览（剥离 ```followups 围栏）与本地兜底追问。
 */
class YujiHearthSession(
    private val registry: ToolRegistry,
    private val profile: AiEndpointProfile,
    private val apiKeyProvider: () -> String?,
    private val transport: HttpTransport,
    private val anchorValidator: AnchorValidator? = null,
    private val store: SessionStorePort? = null,
    private val sessionId: String = "yuji-guide",
    private val providerKind: String = "open_ai_compatible",
    private val maxTurns: Int = 6,
    private val maxStepsPerTurn: Int = 6,
    initialSnapshotJson: String? = null,
) : AiGuideSession {
    private val turns = mutableListOf<AiSession.TurnRecord>()
    private var engine: HearthEnginePort? = initialSnapshotJson
        ?.takeIf { it.isNotBlank() }
        ?.let { UniffiHearthEngineAdapter.fromSnapshot(it) }
    private var lastContext: GuideContext? = null

    override fun history(): List<AiSession.TurnRecord> = turns.toList()

    override fun clear() {
        turns.clear()
        engine = null
        lastContext = null
    }

    /** 导出当前 Hearth 会话 JSON 快照（尚未发起首轮对话时返回 null）。 */
    fun snapshotJson(): String? = engine?.snapshotJson()

    override suspend fun ask(
        question: String,
        strategy: GuideStrategy,
        context: GuideContext,
        onProgress: ((GuideProgress) -> Unit)?,
    ): AiOutcome {
        val cleaned = question.trim()
        if (cleaned.isEmpty()) return AiOutcome.Failed("问题为空")

        val validationErrors = profile.validate()
        if (validationErrors.isNotEmpty()) {
            return AiOutcome.Failed(validationErrors.first(), LlmErrorKind.AUTH)
        }
        val rawKey = apiKeyProvider()?.trim().orEmpty()
        val effectiveKey = when {
            rawKey.isNotEmpty() -> rawKey
            profile.preset == AiProviderPreset.OLLAMA -> "ollama"
            else -> return AiOutcome.Failed("尚未配置 AI 密钥", LlmErrorKind.AUTH)
        }

        val currentEngine = engine ?: UniffiHearthEngineAdapter.fromConfig(
            buildHearthSessionConfig(
                registry = registry,
                profile = profile,
                apiKey = effectiveKey,
                strategy = strategy,
                context = context,
                providerKind = providerKind,
                maxTurns = maxStepsPerTurn,
            ),
        ).also {
            engine = it
            lastContext = context
        }

        val prompt = buildTurnPrompt(cleaned, context, previousContext = lastContext)
        val extraHeaders = profile.extraHeaders(sessionId)
        val first = runHearthTurn(
            engine = currentEngine,
            registry = registry,
            transport = transport,
            extraHeaders = extraHeaders,
            strategy = strategy,
            context = context,
            anchorValidator = anchorValidator,
            store = store,
            sessionId = sessionId,
            prompt = prompt,
            onProgress = onProgress,
            onEngineRollback = { engine = it },
        )

        val outcome = if (first is AiOutcome.Failed &&
            first.errorKind == LlmErrorKind.CONTEXT_LENGTH_EXCEEDED &&
            turns.isNotEmpty()
        ) {
            // 上下文长度溢出：先在临时副本上压缩并新建引擎重试；仅当重试成功才提交裁剪后的 turns 与新引擎
            val compacted = turns.takeLast((turns.size / 2).coerceAtLeast(1))
            val freshEngine = UniffiHearthEngineAdapter.fromConfig(
                buildHearthSessionConfig(
                    registry = registry,
                    profile = profile,
                    apiKey = effectiveKey,
                    strategy = strategy,
                    context = context,
                    providerKind = providerKind,
                    maxTurns = maxStepsPerTurn,
                    compactedHistorySummary = buildCompactedDigest(compacted),
                ),
            )
            var activeRetryEngine: HearthEnginePort = freshEngine
            val retryPrompt = buildTurnPrompt(cleaned, context, previousContext = null)
            val retried = runHearthTurn(
                engine = freshEngine,
                registry = registry,
                transport = transport,
                extraHeaders = extraHeaders,
                strategy = strategy,
                context = context,
                anchorValidator = anchorValidator,
                store = store,
                sessionId = sessionId,
                prompt = retryPrompt,
                onProgress = onProgress,
                onEngineRollback = { activeRetryEngine = it },
            )
            if (retried is AiOutcome.Ok) {
                turns.clear()
                turns.addAll(compacted)
                engine = activeRetryEngine
                lastContext = context
            }
            retried
        } else {
            first
        }

        if (outcome is AiOutcome.Ok) {
            lastContext = context
            turns += AiSession.TurnRecord(cleaned, outcome.answer)
            while (turns.size > maxTurns) {
                turns.removeAt(0)
            }
        }
        return outcome
    }

    private fun buildTurnPrompt(
        question: String,
        context: GuideContext,
        previousContext: GuideContext?,
    ): String {
        if (previousContext == null || previousContext == context) return question
        val summary = formatContextSummary(context)
        if (summary.isBlank()) return question
        val isEnglish = context.locale.startsWith("en", ignoreCase = true)
        return if (isEnglish) {
            "[Updated atlas viewport context: $summary]\n$question"
        } else {
            "【当前图集上下文已更新：$summary】\n$question"
        }
    }

    private fun buildCompactedDigest(records: List<AiSession.TurnRecord>): String =
        records.joinToString("\n") { rec ->
            val snippet = rec.answer.text.take(180).replace('\n', ' ')
            "- 问：${rec.userQuestion}；答：$snippet"
        }
}

private fun formatContextSummary(context: GuideContext): String = buildList {
    context.year?.let { add("year=$it") }
    context.dynastyKey?.takeIf { it.isNotBlank() }?.let { add("dynasty=$it") }
    context.entityLabel?.takeIf { it.isNotBlank() }?.let { add("entity=$it") }
    context.entityId?.takeIf { it.isNotBlank() }?.let { add("entityId=$it") }
}.joinToString(", ")

private fun buildHearthSessionConfig(
    registry: ToolRegistry,
    profile: AiEndpointProfile,
    apiKey: String,
    strategy: GuideStrategy,
    context: GuideContext,
    providerKind: String,
    maxTurns: Int,
    compactedHistorySummary: String? = null,
): SessionConfig {
    val hearthTools = registry.specs().map { spec ->
        HearthToolSpec(
            name = spec.id,
            description = spec.description,
            inputSchema = spec.parameters,
            risk = RiskLevel.READ_ONLY,
        )
    }
    val basePrompt = strategy.buildSystemPrompt(context)
    val fullPrompt = if (!compactedHistorySummary.isNullOrBlank()) {
        "$basePrompt\n\n此前对话要点：\n$compactedHistorySummary"
    } else {
        basePrompt
    }
    val maxTokens = (strategy.defaultMaxTokens ?: profile.maxTokens).coerceAtLeast(256)
    return SessionConfig(
        provider = providerKind,
        baseUrl = profile.normalizedBaseUrl(),
        apiKey = apiKey,
        model = profile.model,
        systemPrompt = fullPrompt,
        maxTurns = maxTurns,
        maxOutputTokens = maxTokens,
        temperature = profile.temperature,
        tools = hearthTools,
    )
}

private suspend fun runHearthTurn(
    engine: HearthEnginePort,
    registry: ToolRegistry,
    transport: HttpTransport,
    extraHeaders: Map<String, String> = emptyMap(),
    strategy: GuideStrategy,
    context: GuideContext,
    anchorValidator: AnchorValidator?,
    store: SessionStorePort?,
    sessionId: String,
    prompt: String,
    onProgress: ((GuideProgress) -> Unit)?,
    onEngineRollback: (HearthEnginePort) -> Unit,
): AiOutcome {
    if (prompt.isBlank()) return AiOutcome.Failed("问题为空")

    val preTurnSnapshot = runCatching { engine.snapshotJson() }.getOrNull()
    val citations = mutableListOf<Citation>()
    val trace = mutableListOf<String>()
    var sawToolMiss = false

    val toolExecutor = object : ToolExecutorPort {
        override suspend fun execute(call: ToolCallRequest): ToolExecutionResult {
            trace += call.name
            onProgress?.invoke(GuideProgress.CallingTool(call.name))
            val argsObj = (call.arguments as? JsonObject) ?: buildJsonObject {}
            val result = try {
                registry.execute(call.name, argsObj)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                ToolResult.failure("工具执行异常：${t.message ?: t::class.simpleName ?: "未知错误"}")
            }
            return if (!result.ok) {
                sawToolMiss = true
                val payload = buildJsonObject {
                    put("ok", false)
                    put("error", result.error ?: "无记录")
                }
                ToolExecutionResult(
                    outputJson = HearthJson.encodeToString(JsonObject.serializer(), payload),
                    isError = strategy.failOnToolError,
                )
            } else {
                citations += result.citations
                val dataStr = result.data?.toString() ?: "{}"
                ToolExecutionResult(outputJson = dataStr, isError = false)
            }
        }
    }

    val interaction = object : InteractionPort {
        override suspend fun requestApproval(request: ApprovalRequest): ApprovalDecision =
            ApprovalDecision(approved = false, reason = "Yuji 导游仅允许只读查询工具")

        override suspend fun askUser(question: UserQuestionRequest): String = ""
    }

    val controller = AgentController(
        sessionId = sessionId,
        engine = engine,
        http = YujiHttpStreamPort(transport, extraHeaders),
        tools = toolExecutor,
        interaction = interaction,
        store = store,
    )

    val turnOutcome = try {
        coroutineScope {
            val streamJob = if (onProgress != null) {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    val buf = StringBuilder()
                    controller.events.collect { env ->
                        when (env.type) {
                            "tool_called", "tool_result" -> buf.clear()
                            "assistant_delta" -> {
                                val delta = env.data?.jsonObject?.get("delta")?.jsonPrimitive?.content.orEmpty()
                                if (delta.isNotEmpty()) {
                                    buf.append(delta)
                                    val preview = stripFollowUpFenceForPreview(buf.toString())
                                    if (preview.isNotEmpty()) {
                                        onProgress(GuideProgress.StreamingText(preview))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                null
            }
            try {
                controller.runTurn(prompt)
            } finally {
                streamJob?.cancel()
            }
        }
    } catch (e: CancellationException) {
        // 中途取消时状态机可能停留在 WaitingForLlm，立即用回合前快照回滚，确保下一次提问可用
        preTurnSnapshot?.let { onEngineRollback(UniffiHearthEngineAdapter.fromSnapshot(it)) }
        throw e
    } catch (t: Throwable) {
        preTurnSnapshot?.let { onEngineRollback(UniffiHearthEngineAdapter.fromSnapshot(it)) }
        return AiOutcome.Failed(t.message ?: "导游引擎异常", LlmErrorKind.OTHER)
    }

    return when (turnOutcome) {
        is TurnOutcome.Done -> {
            val rawText = turnOutcome.finalText.trim()
            if (rawText.isEmpty()) {
                AiOutcome.Failed("模型没有返回内容")
            } else {
                val parsed = FollowUpParser.parse(rawText, citations, context, anchorValidator)
                AnswerBuilder.guided(
                    text = parsed.body,
                    citations = citations,
                    followUps = parsed.followUps,
                    toolTrace = trace.toList(),
                    isGroundedFallback = sawToolMiss && citations.isEmpty(),
                ).fold(
                    onSuccess = { AiOutcome.Ok(it) },
                    onFailure = { AiOutcome.Failed(it.message ?: "回答为空") },
                )
            }
        }

        is TurnOutcome.Failed -> {
            val kind = when (turnOutcome.error.code) {
                "auth_failed" -> LlmErrorKind.AUTH
                "rate_limited" -> LlmErrorKind.RATE_LIMIT
                "context_length_exceeded" -> LlmErrorKind.CONTEXT_LENGTH_EXCEEDED
                "http_failed" -> LlmErrorKind.NETWORK
                else -> LlmErrorKind.OTHER
            }
            preTurnSnapshot?.let { onEngineRollback(UniffiHearthEngineAdapter.fromSnapshot(it)) }
            AiOutcome.Failed(turnOutcome.error.message, kind)
        }
    }
}
