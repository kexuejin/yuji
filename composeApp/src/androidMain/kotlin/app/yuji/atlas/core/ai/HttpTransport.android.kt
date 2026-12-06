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
    ): BinaryHttpResponse = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                readTimeout = timeoutMs.toInt().coerceAtLeast(1_000)
                setRequestProperty("Accept", "application/octet-stream, application/json, */*")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val data = stream?.use { it.readBytes() } ?: ByteArray(0)
            BinaryHttpResponse(statusCode = code, bytes = if (code in 200..299) data else ByteArray(0),
                error = if (code in 200..299) null else "HTTP $code")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // 把 URL 与失败原因一起带回上层：在线包源 404/断流时用户要能看出是哪个地址失败，
            // 只抛 "unexpected end of stream" 等于什么都没说。
            BinaryHttpResponse(
                statusCode = 0,
                error = "下载失败（$url）：${t.message ?: t::class.simpleName ?: "网络异常"}",
            )
        } finally {
            conn?.disconnect()
        }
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
                val errText = (conn.errorStream ?: conn.inputStream)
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
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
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
