package app.yuji.atlas.core.media

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithBytes

@OptIn(ExperimentalForeignApi::class)
actual fun platformLocalAudioUri(fileName: String): String? {
    val root = audioRoot() ?: return null
    val path = "$root/audio/$fileName"
    return if (NSFileManager.defaultManager.fileExistsAtPath(path)) "file://$path" else null
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun platformSaveAudio(fileName: String, bytes: ByteArray): String {
    val root = audioRoot() ?: throw IllegalStateException("没有可写的数据目录")
    val dir = "$root/audio"
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    val target = "$dir/$fileName"
    if (NSFileManager.defaultManager.fileExistsAtPath(target)) return "file://$target"
    val data = bytes.usePinned { pinned ->
        NSData.dataWithBytes(bytes = pinned.addressOf(0), length = bytes.size.toULong())
    }
    if (!NSFileManager.defaultManager.createFileAtPath(target, contents = data, attributes = null)) {
        throw IllegalStateException("无法保存音频")
    }
    return "file://$target"
}
