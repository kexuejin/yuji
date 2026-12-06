package app.yuji.atlas.core

/**
 * 平台原生 Gzip 解压，替代纯 Kotlin 的 KFlate 热路径以显著降低冷启与切换快照耗时。
 *
 * @param bytes Gzip 压缩字节流
 * @param maxOutputSize 解压产物上限（防 zip bomb），超限抛出 [IllegalStateException]
 */
expect fun gzipDecompress(bytes: ByteArray, maxOutputSize: Int = 16 * 1024 * 1024): ByteArray
