package app.yuji.atlas.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.MAX_WBITS
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

@OptIn(ExperimentalForeignApi::class)
actual fun gzipDecompress(bytes: ByteArray, maxOutputSize: Int): ByteArray {
    if (bytes.isEmpty()) return ByteArray(0)
    // 与 Android 实现保持同一契约：非 gzip 视为已解压，原样返回。
    if (!looksGzipped(bytes)) return bytes
    return memScoped {
        val stream = alloc<z_stream>()
        val initRes = inflateInit2_(stream.ptr, 16 + MAX_WBITS, ZLIB_VERSION, sizeOf<z_stream>().toInt())
        if (initRes != Z_OK) {
            throw IllegalStateException("zlib inflateInit2 失败：$initRes")
        }
        try {
            val chunkSize = 32 * 1024
            val chunk = ByteArray(chunkSize)
            var capacity = (bytes.size * 4).coerceIn(4096, maxOutputSize.coerceAtLeast(4096))
            var out = ByteArray(capacity)
            var total = 0

            bytes.usePinned { inPinned ->
                chunk.usePinned { chunkPinned ->
                    stream.next_in = inPinned.addressOf(0).reinterpret()
                    stream.avail_in = bytes.size.toUInt()

                    while (true) {
                        stream.next_out = chunkPinned.addressOf(0).reinterpret()
                        stream.avail_out = chunkSize.toUInt()

                        val status = inflate(stream.ptr, Z_NO_FLUSH)
                        val produced = chunkSize - stream.avail_out.toInt()
                        if (produced > 0) {
                            val nextTotal = total + produced
                            if (nextTotal > maxOutputSize) {
                                throw IllegalStateException("Gzip 解压结果超出上限 $maxOutputSize 字节")
                            }
                            if (nextTotal > out.size) {
                                var newCap = out.size.toLong() * 2L
                                while (newCap < nextTotal.toLong()) newCap *= 2L
                                out = out.copyOf(newCap.coerceAtMost(maxOutputSize.toLong()).toInt())
                            }
                            chunk.copyInto(out, destinationOffset = total, startIndex = 0, endIndex = produced)
                            total = nextTotal
                        }

                        when (status) {
                            Z_STREAM_END -> {
                                if (stream.avail_in > 0u) {
                                    val resetStatus = platform.zlib.inflateReset(stream.ptr)
                                    if (resetStatus != Z_OK) {
                                        throw IllegalStateException("zlib inflateReset 失败：$resetStatus")
                                    }
                                    continue
                                }
                                break
                            }
                            Z_OK -> continue
                            Z_BUF_ERROR -> {
                                if (produced == 0) {
                                    throw IllegalStateException("Gzip 数据流不完整")
                                }
                            }
                            else -> throw IllegalStateException("zlib inflate 失败：$status")
                        }
                    }
                }
            }
            if (total == out.size) out else out.copyOf(total)
        } finally {
            inflateEnd(stream.ptr)
        }
    }
}
