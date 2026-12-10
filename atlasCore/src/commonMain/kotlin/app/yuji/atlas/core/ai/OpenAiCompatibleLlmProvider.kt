package app.yuji.atlas.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * `/models` 连通性探测结果（借鉴 Tenon `probeEndpoint`）：
 * 设置页点击「测试连接并拉取模型」时返回可用模型清单。
 */
data class EndpointProbeResult(
    val ok: Boolean,
    val detail: String,
    val models: List<String> = emptyList(),
)

/**
 * OpenAI 兼容协议适配器（移植自 Firefly `crates/firefly-agent/src/seams/llm.rs`）：
 * 一套 `/chat/completions` 格式通吃 OpenAI、DeepSeek、豆包 Ark、通义千问、本地 Ollama，零厂商分支。
 */
class OpenAiCompatibleLlmProvider(
    private val profile: AiEndpointProfile,
    private val credentialProvider: () -> String?,
    private val transport: HttpTransport = platformHttpTransport(),
) : LlmProvider {

    override val id: String = "openai-compat:${profile.id}"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun complete(request: LlmRequest): LlmTurn {
        val url = profile.chatCompletionsUrl()
        if (url.isBlank()) {
            return LlmTurn(null, error = "未配置 Base URL", errorKind = LlmErrorKind.AUTH)
        }
        val model = profile.model.trim()
        if (model.isBlank()) {
            return LlmTurn(null, error = "未配置模型名称", errorKind = LlmErrorKind.AUTH)
        }

        val payload = buildRequestBody(request, model, stream = false)
        val headers = authHeaders()
        val resp = transport.postJson(url = url, headers = headers, body = payload.toString())
        if (resp.error != null) {
            return LlmTurn(null, error = resp.error, errorKind = LlmErrorKind.NETWORK)
        }
        if (!resp.isOk) {
            val (kind, msg) = classifyError(resp.statusCode, resp.body)
            return LlmTurn(null, error = msg, errorKind = kind)
        }
        return parseCompletionResponse(resp.body)
    }

    /**
     * SSE 流式补全（移植自 Firefly `OpenAiAdapter::stream`）：
     * 逐行解析 `data:` 帧，实时吐出 `delta.content` 文本增量并按 `index` 拼装分片 `tool_calls`。
     */
    override suspend fun completeStream(
        request: LlmRequest,
        onTextDelta: (String) -> Unit,
    ): LlmTurn {
        val url = profile.chatCompletionsUrl()
        if (url.isBlank()) return LlmTurn(null, error = "未配置 Base URL", errorKind = LlmErrorKind.AUTH)
        val model = profile.model.trim()
        if (model.isBlank()) return LlmTurn(null, error = "未配置模型名称", errorKind = LlmErrorKind.AUTH)

        val payload = buildRequestBody(request, model, stream = true)
        val textBuf = StringBuilder()
        val reasoningBuf = StringBuilder()
        val toolCallBuilders = linkedMapOf<Int, StreamToolCallAcc>()
        var streamError: Pair<LlmErrorKind, String>? = null
        var nextAutoIndex = 0
        var lastToolId = ""

        val resp = transport.postJsonStream(
            url = url,
            headers = authHeaders(),
            body = payload.toString(),
        ) { rawLine ->
            val data = parseSseFrame(rawLine) ?: return@postJsonStream
            val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return@postJsonStream
            val errObj = chunk["error"] as? JsonObject
            if (errObj != null) {
                val msg = errObj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    .ifEmpty { errObj.toString().take(200) }
                val (kind, formatted) = classifyError(0, errObj.toString())
                streamError = kind to if (msg.isNotBlank()) msg else formatted
                return@postJsonStream
            }
            val choices = chunk["choices"] as? JsonArray ?: return@postJsonStream
            for (choiceElem in choices) {
                val delta = runCatching { choiceElem.jsonObject["delta"]?.jsonObject }.getOrNull() ?: continue
                delta["content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { piece ->
                    textBuf.append(piece)
                    onTextDelta(piece)
                }
                delta["reasoning_content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { r ->
                    reasoningBuf.append(r)
                }
                val rawCalls = delta["tool_calls"] as? JsonArray ?: continue
                for (callElem in rawCalls) {
                    val obj = runCatching { callElem.jsonObject }.getOrNull() ?: continue
                    val rawId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val explicitIdx = obj["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    val idx = if (explicitIdx != null) {
                        explicitIdx
                    } else {
                        if (rawId.isNotEmpty() && rawId != lastToolId && toolCallBuilders.isNotEmpty()) {
                            nextAutoIndex++
                        }
                        if (rawId.isNotEmpty()) lastToolId = rawId
                        nextAutoIndex
                    }
                    val acc = toolCallBuilders.getOrPut(idx) { StreamToolCallAcc() }
                    if (rawId.isNotEmpty()) acc.id = rawId
                    val fn = obj["function"]?.jsonObject
                    fn?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { acc.name += it }
                    fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { acc.args.append(it) }
                }
            }
        }

        if (resp.error != null) return LlmTurn(null, error = resp.error, errorKind = LlmErrorKind.NETWORK)
        if (!resp.isOk) {
            val (kind, msg) = classifyError(resp.statusCode, resp.body)
            return LlmTurn(null, error = msg, errorKind = kind)
        }
        streamError?.let { (kind, msg) ->
            return LlmTurn(null, error = msg, errorKind = kind)
        }

        val calls = toolCallBuilders.entries.sortedBy { it.key }.mapNotNull { (_, acc) ->
            if (acc.name.isBlank()) return@mapNotNull null
            val argsObj = runCatching { json.parseToJsonElement(acc.args.toString().ifBlank { "{}" }).jsonObject }
                .getOrDefault(JsonObject(emptyMap()))
            LlmToolCall(toolId = acc.name, arguments = argsObj, callId = acc.id)
        }
        return LlmTurn(
            text = textBuf.toString().ifEmpty { null },
            toolCalls = calls,
            reasoning = reasoningBuf.toString().ifEmpty { null },
        )
    }

    private class StreamToolCallAcc(
        var id: String = "",
        var name: String = "",
        val args: StringBuilder = StringBuilder(),
    )

    /** 探测连通性并拉取远端可用模型列表（`GET {baseUrl}/models`）。 */
    suspend fun probeModels(): EndpointProbeResult {
        val url = profile.modelsUrl()
        if (url.isBlank()) return EndpointProbeResult(false, "未配置 Base URL")
        val resp = transport.getJson(url = url, headers = authHeaders(), timeoutMs = 8_000L)
        if (resp.error != null) {
            return EndpointProbeResult(false, resp.error)
        }
        if (!resp.isOk) {
            return EndpointProbeResult(false, "HTTP ${resp.statusCode}：${resp.body.take(160)}")
        }
        val models = runCatching {
            val root = json.parseToJsonElement(resp.body).jsonObject
            root["data"]?.jsonArray
                ?.mapNotNull { elem ->
                    runCatching { elem.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?.take(40)
                .orEmpty()
        }.getOrDefault(emptyList())
        return EndpointProbeResult(
            ok = true,
            detail = "连接成功（发现 ${models.size} 个模型）",
            models = models,
        )
    }

    private fun authHeaders(): Map<String, String> {
        val extra = profile.extraHeaders()
        val token = credentialProvider()?.trim().orEmpty()
        return if (token.isEmpty()) extra else extra + ("Authorization" to "Bearer $token")
    }

    internal fun buildRequestBody(request: LlmRequest, model: String, stream: Boolean = false): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", stream)
        put("temperature", (request.temperature ?: profile.temperature).toDouble())
        val maxTok = request.maxTokens ?: profile.maxTokens
        if (maxTok > 0) put("max_tokens", maxTok)

        putJsonArray("messages") {
            if (request.system.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", request.system)
                })
            }
            for (msg in request.history) {
                add(encodeMessage(msg))
            }
            if (request.user.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", request.user)
                })
            }
        }

        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                for (tool in request.tools) {
                    add(buildJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", tool.id)
                            put("description", tool.description)
                            put("parameters", tool.parameters)
                        }
                    })
                }
            }
        }
    }

    private fun encodeMessage(msg: LlmMessage): JsonObject = buildJsonObject {
        put(
            "role",
            when (msg.role) {
                LlmMessage.Role.USER -> "user"
                LlmMessage.Role.ASSISTANT -> "assistant"
                LlmMessage.Role.TOOL -> "tool"
            },
        )
        put("content", msg.content)
        msg.toolCallId?.let { put("tool_call_id", it) }
        if (msg.toolCalls.isNotEmpty()) {
            putJsonArray("tool_calls") {
                msg.toolCalls.forEachIndexed { idx, call ->
                    add(buildJsonObject {
                        put("id", call.callId.ifBlank { "call_$idx" })
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", call.toolId)
                            put("arguments", call.arguments.toString())
                        }
                    })
                }
            }
        }
    }

    internal fun parseCompletionResponse(body: String): LlmTurn {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { return LlmTurn(null, error = "响应 JSON 解析失败：${it.message}", errorKind = LlmErrorKind.OTHER) }
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return LlmTurn(null, error = "响应缺少 choices 字段", errorKind = LlmErrorKind.OTHER)
        val message = choice["message"]?.jsonObject
            ?: return LlmTurn(null, error = "响应缺少 message 字段", errorKind = LlmErrorKind.OTHER)

        val text = message["content"]?.jsonPrimitive?.contentOrNull
        val reasoning = message["reasoning_content"]?.jsonPrimitive?.contentOrNull
        val rawCalls = message["tool_calls"] as? JsonArray
        val calls = rawCalls?.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val callId = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val fn = obj["function"]?.jsonObject ?: return@mapNotNull null
            val name = fn["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val argRaw = fn["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}"
            val args = runCatching { json.parseToJsonElement(argRaw).jsonObject }
                .getOrDefault(JsonObject(emptyMap()))
            LlmToolCall(toolId = name, arguments = args, callId = callId)
        }.orEmpty()

        return LlmTurn(text = text, toolCalls = calls, reasoning = reasoning)
    }

    companion object {
        /**
         * 错误分类（移植自 Firefly `OpenAiAdapter::classify_error`）：
         * 把上下文长度溢出单独识别出来，供 `AiSession` 自动裁剪历史后重试。
         */
        fun classifyError(status: Int, body: String): Pair<LlmErrorKind, String> {
            val lowered = body.lowercase()
            val kind = when {
                lowered.contains("context_length_exceeded") ||
                    lowered.contains("maximum context length") ||
                    lowered.contains("context window") -> LlmErrorKind.CONTEXT_LENGTH_EXCEEDED
                status == 401 || status == 403 -> LlmErrorKind.AUTH
                status == 429 -> LlmErrorKind.RATE_LIMIT
                else -> LlmErrorKind.OTHER
            }
            val detail = body.trim().take(200).ifEmpty { "HTTP $status" }
            return kind to "服务商返回 $status：$detail"
        }

        /**
         * 极简 SSE 帧解析（移植自 Firefly `parse_sse_frame`）：
         * 供后续流式打字机模式复用，跳过注释心跳行与 `[DONE]`。
         */
        fun parseSseFrame(frame: String): String? {
            var data: String? = null
            for (line in frame.lineSequence()) {
                if (line.startsWith("data:")) {
                    data = line.removePrefix("data:").removePrefix(" ")
                }
            }
            return data?.trim()?.takeIf { it.isNotEmpty() && it != "[DONE]" }
        }
    }
}
