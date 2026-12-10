package app.yuji.atlas.core.ai

/**
 * 传输接缝（Seam）：把网络 IO 隔离在最小方法里，零第三方依赖。
 *
 * - 生产端走平台原生实现（Android/JVM: `HttpURLConnection`，iOS: `NSURLSession`）；
 * - 支持非流式 [postJson] 与逐行流式 [postJsonStream]（用于 OpenAI SSE 打字机输出）；
 * - 单测可注入确定性回放实现；日后切 Ktor 上层零改动。
 */
data class HttpResponse(
    val statusCode: Int,
    val body: String,
    val error: String? = null,
) {
    val isOk: Boolean get() = error == null && statusCode in 200..299
}

/** 二进制响应（用于下载 `.json.gz` 扩展包等非文本资源）。 */
data class BinaryHttpResponse(
    val statusCode: Int,
    val bytes: ByteArray = ByteArray(0),
    val error: String? = null,
) {
    val isOk: Boolean get() = error == null && statusCode in 200..299
}

interface HttpTransport {
    suspend fun getJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 10_000L,
    ): HttpResponse

    /** 下载原始字节；默认回退到 [getJson] 以便既有测试桩零改动兼容。 */
    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 30_000L,
    ): BinaryHttpResponse {
        val resp = getJson(url, headers, timeoutMs)
        return BinaryHttpResponse(
            statusCode = resp.statusCode,
            bytes = if (resp.isOk) resp.body.encodeToByteArray() else ByteArray(0),
            error = resp.error,
        )
    }

    /**
     * 带流式字节上限与重定向目标校验的下载；
     * 平台实现应在读取流时即按 [maxBytes] 熔断（防 OOM），并在每次重定向前校验 [urlValidator]。
     */
    suspend fun getBytesCapped(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 30_000L,
        maxBytes: Int = Int.MAX_VALUE,
        urlValidator: ((String) -> Boolean)? = null,
    ): BinaryHttpResponse {
        val resp = getBytes(url, headers, timeoutMs)
        if (!resp.isOk) return resp
        if (resp.bytes.size > maxBytes) {
            return BinaryHttpResponse(resp.statusCode, error = "响应体积超出上限（最大 $maxBytes 字节）")
        }
        return resp
    }

    suspend fun postJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String,
        timeoutMs: Long = 45_000L,
    ): HttpResponse

    /**
     * 逐行流式 POST（SSE）：每读到一行回调 [onLine]，HTTP 错误时返回带 [HttpResponse.body] 的失败响应。
     * 默认实现回退到 [postJson] 并按行拆分，便于测试桩与简易传输实现零改动兼容。
     */
    suspend fun postJsonStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String,
        timeoutMs: Long = 60_000L,
        onLine: suspend (String) -> Unit,
    ): HttpResponse {
        val resp = postJson(url, headers, body, timeoutMs)
        if (resp.isOk && resp.body.isNotEmpty()) {
            resp.body.lineSequence().forEach { onLine(it) }
        }
        return resp
    }
}

expect fun platformHttpTransport(): HttpTransport
