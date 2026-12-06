package app.yuji.atlas.core.ai

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.posix.memcpy
import kotlin.coroutines.resume

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class IosHttpTransport : HttpTransport {
    override suspend fun getJson(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): HttpResponse = execute("GET", url, headers, body = null, timeoutMs = timeoutMs)

    override suspend fun getBytes(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): BinaryHttpResponse = suspendCancellableCoroutine { cont ->
        val nsUrl = NSURL.URLWithString(url)
        if (nsUrl == null) {
            cont.resume(BinaryHttpResponse(0, error = "无效的 URL：$url"))
            return@suspendCancellableCoroutine
        }
        val req = NSMutableURLRequest.requestWithURL(nsUrl).apply {
            setHTTPMethod("GET")
            setTimeoutInterval((timeoutMs / 1000.0).coerceAtLeast(1.0))
            setValue("application/octet-stream, application/json, */*", forHTTPHeaderField = "Accept")
            headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) }
        }
        val task = NSURLSession.sharedSession.dataTaskWithRequest(req) { data: NSData?, resp, err ->
            if (!cont.isActive) return@dataTaskWithRequest
            if (err != null) {
                cont.resume(BinaryHttpResponse(0, error = err.localizedDescription))
                return@dataTaskWithRequest
            }
            val code = (resp as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            if (code !in 200..299) {
                cont.resume(BinaryHttpResponse(code, error = "HTTP $code"))
                return@dataTaskWithRequest
            }
            val size = data?.length?.toInt() ?: 0
            val out = if (data != null && size > 0) {
                ByteArray(size).apply {
                    usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
                }
            } else {
                ByteArray(0)
            }
            cont.resume(BinaryHttpResponse(code, bytes = out))
        }
        cont.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        timeoutMs: Long,
    ): HttpResponse = execute("POST", url, headers, body = body, timeoutMs = timeoutMs)

    private suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Long,
    ): HttpResponse = suspendCancellableCoroutine { cont ->
        val nsUrl = NSURL.URLWithString(url)
        if (nsUrl == null) {
            cont.resume(HttpResponse(0, "", "无效的 URL：$url"))
            return@suspendCancellableCoroutine
        }
        val req = NSMutableURLRequest.requestWithURL(nsUrl).apply {
            setHTTPMethod(method)
            setTimeoutInterval((timeoutMs / 1000.0).coerceAtLeast(1.0))
            setValue("application/json", forHTTPHeaderField = "Accept")
            headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) }
            if (body != null) {
                setValue("application/json; charset=utf-8", forHTTPHeaderField = "Content-Type")
                val data = NSString.create(string = body).dataUsingEncoding(NSUTF8StringEncoding)
                setHTTPBody(data)
            }
        }
        val task = NSURLSession.sharedSession.dataTaskWithRequest(req) { data: NSData?, resp, err ->
            if (!cont.isActive) return@dataTaskWithRequest
            if (err != null) {
                cont.resume(HttpResponse(0, "", err.localizedDescription))
                return@dataTaskWithRequest
            }
            val code = (resp as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
            val text = if (data != null) {
                NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString().orEmpty()
            } else {
                ""
            }
            cont.resume(HttpResponse(code, text))
        }
        cont.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}

actual fun platformHttpTransport(): HttpTransport = IosHttpTransport()
