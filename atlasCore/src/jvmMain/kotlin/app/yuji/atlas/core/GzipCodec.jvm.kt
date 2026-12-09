package app.yuji.atlas.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

actual fun gzipDecompress(bytes: ByteArray, maxOutputSize: Int): ByteArray {
    if (bytes.isEmpty()) return ByteArray(0)
    // 与 Android 实现保持同一契约：非 gzip 视为已解压，原样返回。
    if (!looksGzipped(bytes)) return bytes
    val initialCapacity = (bytes.size * 4).coerceIn(4096, maxOutputSize.coerceAtLeast(4096))
    val out = ByteArrayOutputStream(initialCapacity)
    val buf = ByteArray(16 * 1024)
    GZIPInputStream(ByteArrayInputStream(bytes), 16 * 1024).use { gis ->
        var total = 0
        while (true) {
            val read = gis.read(buf)
            if (read < 0) break
            total += read
            if (total > maxOutputSize) {
                throw IllegalStateException("Gzip 解压结果超出上限 $maxOutputSize 字节")
            }
            out.write(buf, 0, read)
        }
    }
    return out.toByteArray()
}
