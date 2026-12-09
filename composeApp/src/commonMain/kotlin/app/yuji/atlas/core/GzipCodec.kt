package app.yuji.atlas.core

/**
 * 平台原生 Gzip 解压，替代纯 Kotlin 的 KFlate 热路径以显著降低冷启与切换快照耗时。
 *
 * @param bytes Gzip 压缩字节流
 * @param maxOutputSize 解压产物上限（防 zip bomb），超限抛出 [IllegalStateException]
 */
expect fun gzipDecompress(bytes: ByteArray, maxOutputSize: Int = 16 * 1024 * 1024): ByteArray

/**
 * 是否为 gzip 流（魔数 1f 8b）。
 *
 * Android 把 composeResources 里的 `x.json.gz` 拷进 assets 时会去掉后缀并透明解压，
 * 按去后缀路径读出来的是**已解压**的 JSON；[gzipDecompress] 见到非 gzip 就直接原样返回，
 * 免得这条合法路径被当成坏数据抛出。
 */
internal fun looksGzipped(bytes: ByteArray): Boolean =
    bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
