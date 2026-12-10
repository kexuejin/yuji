package app.yuji.atlas.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

private class AndroidHttpTransport : HttpTransport {
    override suspend fun getJson(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): HttpResponse = execute("GET", url, headers, body = null, timeoutMs = timeoutMs)

    override suspend fun getBytes(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): BinaryHttpResponse = getBytesCapped(url, headers, timeoutMs, Int.MAX_VALUE, null)

    override suspend fun getBytesCapped(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        maxBytes: Int,
        urlValidator: ((String) -> Boolean)?,
    ): BinaryHttpResponse = withContext(Dispatchers.IO) {
        var currentUrl = url
        var redirects = 0
        while (true) {
            if (urlValidator != null && !urlValidator(currentUrl)) {
                return@withContext BinaryHttpResponse(
                    statusCode = 0,
                    error = "拒绝访问不允许的地址：$currentUrl",
                )
            }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                    readTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                    setRequestProperty("Accept", "application/octet-stream, application/json, */*")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) {
                        return@withContext BinaryHttpResponse(code, error = "重定向缺少 Location（$currentUrl）")
                    }
                    if (redirects >= 5) {
                        return@withContext BinaryHttpResponse(code, error = "重定向次数过多（$currentUrl）")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    return@withContext BinaryHttpResponse(statusCode = code, error = "HTTP $code")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > maxBytes.toLong()) {
                    return@withContext BinaryHttpResponse(
                        statusCode = code,
                        error = "响应体积超出上限（$contentLength > $maxBytes 字节）",
                    )
                }
                val buf = ByteArray(32 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                conn.inputStream?.use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            return@withContext BinaryHttpResponse(
                                statusCode = code,
                                error = "响应体积超出上限（最大 $maxBytes 字节）",
                            )
                        }
                        out.write(buf, 0, n)
                    }
                }
                return@withContext BinaryHttpResponse(statusCode = code, bytes = out.toByteArray())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return@withContext BinaryHttpResponse(
                    statusCode = 0,
                    error = "下载失败（$currentUrl）：${t.message ?: t::class.simpleName ?: "网络异常"}",
                )
            } finally {
                conn?.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        BinaryHttpResponse(0, error = "下载失败")
    }

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        timeoutMs: Long,
    ): HttpResponse = execute("POST", url, headers, body = body, timeoutMs = timeoutMs)

    override suspend fun postJsonStream(
        url: String,
        headers: Map<String, String>,
        body: String,
        timeoutMs: Long,
        onLine: suspend (String) -> Unit,
    ): HttpResponse = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                readTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                doOutput = true
                setRequestProperty("Accept", "text/event-stream, application/json")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errText = conn.errorStream
                    ?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }
                    .orEmpty()
                return@withContext HttpResponse(statusCode = code, body = errText)
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
            HttpResponse(statusCode = code, body = "")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            HttpResponse(statusCode = 0, body = "", error = t.message ?: t::class.simpleName ?: "流式请求失败")
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Long,
    ): HttpResponse = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                readTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            HttpResponse(statusCode = code, body = text)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            HttpResponse(statusCode = 0, body = "", error = t.message ?: t::class.simpleName ?: "网络请求失败")
        } finally {
            conn?.disconnect()
        }
    }
}

actual fun platformHttpTransport(): HttpTransport = AndroidHttpTransport()
