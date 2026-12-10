package app.yuji.atlas.core.ai

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseCancel
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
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
    ): BinaryHttpResponse = getBytesCapped(url, headers, timeoutMs, Int.MAX_VALUE, null)

    override suspend fun getBytesCapped(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        maxBytes: Int,
        urlValidator: ((String) -> Boolean)?,
    ): BinaryHttpResponse {
        if (urlValidator != null && !urlValidator(url)) {
            return BinaryHttpResponse(0, error = "拒绝访问不允许的地址：$url")
        }
        val nsUrl = NSURL.URLWithString(url)
            ?: return BinaryHttpResponse(0, error = "无效的 URL：$url")
        val req = NSMutableURLRequest.requestWithURL(nsUrl).apply {
            setHTTPMethod("GET")
            setTimeoutInterval((timeoutMs / 1000.0).coerceAtLeast(1.0))
            setValue("application/octet-stream, application/json, */*", forHTTPHeaderField = "Accept")
            headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) }
        }
        val channel = Channel<StreamPacket>(Channel.UNLIMITED)
        var statusCode = 0
        var redirects = 0
        val delegate = object : NSObject(), NSURLSessionDataDelegateProtocol {
            override fun URLSession(
                session: NSURLSession,
                task: NSURLSessionTask,
                willPerformHTTPRedirection: NSHTTPURLResponse,
                newRequest: NSURLRequest,
                completionHandler: (NSURLRequest?) -> Unit,
            ) {
                val target = newRequest.URL?.absoluteString.orEmpty()
                if (redirects >= 5 || (urlValidator != null && !urlValidator(target))) {
                    channel.trySend(StreamPacket.Error(0, "拒绝不安全的重定向：$target"))
                    completionHandler(null)
                    task.cancel()
                    return
                }
                redirects++
                completionHandler(newRequest)
            }

            override fun URLSession(
                session: NSURLSession,
                dataTask: NSURLSessionDataTask,
                didReceiveResponse: NSURLResponse,
                completionHandler: (NSURLSessionResponseDisposition) -> Unit,
            ) {
                val httpResp = didReceiveResponse as? NSHTTPURLResponse
                statusCode = httpResp?.statusCode?.toInt() ?: 0
                val expected = didReceiveResponse.expectedContentLength
                if (expected > maxBytes.toLong()) {
                    channel.trySend(StreamPacket.Error(statusCode, "响应体积超出上限（$expected > $maxBytes 字节）"))
                    completionHandler(NSURLSessionResponseCancel)
                    return
                }
                completionHandler(NSURLSessionResponseAllow)
            }

            override fun URLSession(
                session: NSURLSession,
                dataTask: NSURLSessionDataTask,
                didReceiveData: NSData,
            ) {
                val chunk = didReceiveData.toByteArray()
                if (chunk.isNotEmpty()) {
                    channel.trySend(StreamPacket.Data(chunk))
                }
            }

            override fun URLSession(
                session: NSURLSession,
                task: NSURLSessionTask,
                didCompleteWithError: NSError?,
            ) {
                if (didCompleteWithError != null) {
                    channel.trySend(StreamPacket.Error(statusCode, didCompleteWithError.localizedDescription))
                } else {
                    channel.trySend(StreamPacket.Done(statusCode))
                }
                channel.close()
            }
        }
        val session = NSURLSession.sessionWithConfiguration(
            NSURLSessionConfiguration.ephemeralSessionConfiguration(),
            delegate = delegate,
            delegateQueue = null,
        )
        val task = session.dataTaskWithRequest(req)
        task.resume()
        val acc = ArrayList<ByteArray>()
        var total = 0
        try {
            for (pkt in channel) {
                when (pkt) {
                    is StreamPacket.Data -> {
                        total += pkt.bytes.size
                        if (total > maxBytes) {
                            task.cancel()
                            return BinaryHttpResponse(statusCode, error = "响应体积超出上限（最大 $maxBytes 字节）")
                        }
                        acc += pkt.bytes
                    }
                    is StreamPacket.Error -> {
                        return BinaryHttpResponse(pkt.statusCode, error = pkt.message)
                    }
                    is StreamPacket.Done -> {
                        if (pkt.statusCode !in 200..299) {
                            return BinaryHttpResponse(pkt.statusCode, error = "HTTP ${pkt.statusCode}")
                        }
                        val merged = ByteArray(total)
                        var offset = 0
                        for (part in acc) {
                            part.copyInto(merged, destinationOffset = offset)
                            offset += part.size
                        }
                        return BinaryHttpResponse(pkt.statusCode, bytes = merged)
                    }
                }
            }
            return BinaryHttpResponse(statusCode, error = "下载提前结束")
        } catch (ce: CancellationException) {
            task.cancel()
            throw ce
        } finally {
            session.finishTasksAndInvalidate()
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
    ): HttpResponse {
        val nsUrl = NSURL.URLWithString(url)
            ?: return HttpResponse(0, "", "无效的 URL：$url")
        val req = NSMutableURLRequest.requestWithURL(nsUrl).apply {
            setHTTPMethod("POST")
            setTimeoutInterval((timeoutMs / 1000.0).coerceAtLeast(1.0))
            setValue("text/event-stream, application/json", forHTTPHeaderField = "Accept")
            setValue("application/json; charset=utf-8", forHTTPHeaderField = "Content-Type")
            headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) }
            val data = NSString.create(string = body).dataUsingEncoding(NSUTF8StringEncoding)
            setHTTPBody(data)
        }
        val channel = Channel<StreamPacket>(Channel.UNLIMITED)
        var statusCode = 0
        val delegate = object : NSObject(), NSURLSessionDataDelegateProtocol {
            override fun URLSession(
                session: NSURLSession,
                dataTask: NSURLSessionDataTask,
                didReceiveResponse: NSURLResponse,
                completionHandler: (NSURLSessionResponseDisposition) -> Unit,
            ) {
                statusCode = (didReceiveResponse as? NSHTTPURLResponse)?.statusCode?.toInt() ?: 0
                completionHandler(NSURLSessionResponseAllow)
            }

            override fun URLSession(
                session: NSURLSession,
                dataTask: NSURLSessionDataTask,
                didReceiveData: NSData,
            ) {
                val chunk = didReceiveData.toByteArray()
                if (chunk.isNotEmpty()) {
                    channel.trySend(StreamPacket.Data(chunk))
                }
            }

            override fun URLSession(
                session: NSURLSession,
                task: NSURLSessionTask,
                didCompleteWithError: NSError?,
            ) {
                if (didCompleteWithError != null) {
                    channel.trySend(StreamPacket.Error(statusCode, didCompleteWithError.localizedDescription))
                } else {
                    channel.trySend(StreamPacket.Done(statusCode))
                }
                channel.close()
            }
        }
        val session = NSURLSession.sessionWithConfiguration(
            NSURLSessionConfiguration.ephemeralSessionConfiguration(),
            delegate = delegate,
            delegateQueue = null,
        )
        val task = session.dataTaskWithRequest(req)
        task.resume()
        val pendingLine = StringBuilder()
        val errorBody = StringBuilder()
        try {
            for (pkt in channel) {
                when (pkt) {
                    is StreamPacket.Data -> {
                        val piece = pkt.bytes.decodeToString()
                        if (statusCode !in 200..299) {
                            if (errorBody.length < 4096) errorBody.append(piece)
                        } else {
                            pendingLine.append(piece)
                            while (true) {
                                val nl = pendingLine.indexOf('\n')
                                if (nl < 0) break
                                val line = pendingLine.substring(0, nl).trimEnd('\r')
                                pendingLine.deleteRange(0, nl + 1)
                                onLine(line)
                            }
                        }
                    }
                    is StreamPacket.Error -> {
                        return HttpResponse(pkt.statusCode, errorBody.toString(), pkt.message)
                    }
                    is StreamPacket.Done -> {
                        if (pkt.statusCode !in 200..299) {
                            return HttpResponse(pkt.statusCode, errorBody.toString())
                        }
                        if (pendingLine.isNotEmpty()) {
                            onLine(pendingLine.toString().trimEnd('\r'))
                        }
                        return HttpResponse(pkt.statusCode, "")
                    }
                }
            }
            return HttpResponse(statusCode, "")
        } catch (ce: CancellationException) {
            task.cancel()
            throw ce
        } finally {
            session.finishTasksAndInvalidate()
        }
    }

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
            val text = data?.toByteArray()?.decodeToString().orEmpty()
            cont.resume(HttpResponse(code, text))
        }
        cont.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}

private sealed interface StreamPacket {
    class Data(val bytes: ByteArray) : StreamPacket
    class Error(val statusCode: Int, val message: String) : StreamPacket
    class Done(val statusCode: Int) : StreamPacket
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size <= 0) return ByteArray(0)
    return ByteArray(size).apply {
        usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    }
}

actual fun platformHttpTransport(): HttpTransport = IosHttpTransport()