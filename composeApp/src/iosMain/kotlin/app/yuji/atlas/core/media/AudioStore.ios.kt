package app.yuji.atlas.core.media

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSURL
import platform.Foundation.dataWithBytes

private fun fileUri(path: String): String =
    NSURL.fileURLWithPath(path).absoluteString ?: "file://$path"

@OptIn(ExperimentalForeignApi::class)
private fun isValidAudioFile(path: String): Boolean {
    val fm = NSFileManager.defaultManager
    if (!fm.fileExistsAtPath(path)) return false
    val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return false
    val size = (attrs[NSFileSize] as? Number)?.toLong() ?: 0L
    return size > AUDIO_MIN_BYTES
}

@OptIn(ExperimentalForeignApi::class)
actual fun platformLocalAudioUri(fileName: String): String? {
    val root = audioRoot() ?: return null
    val path = "$root/audio/$fileName"
    return if (isValidAudioFile(path)) fileUri(path) else null
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun platformSaveAudio(fileName: String, bytes: ByteArray): String {
    val root = audioRoot() ?: throw IllegalStateException("没有可写的数据目录")
    val fm = NSFileManager.defaultManager
    val dir = "$root/audio"
    fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    val target = "$dir/$fileName"
    if (isValidAudioFile(target)) return fileUri(target)
    if (bytes.isEmpty()) throw IllegalStateException("无法保存空音频")
    val part = "$target.part"
    if (fm.fileExistsAtPath(part)) fm.removeItemAtPath(part, error = null)
    val data = bytes.usePinned { pinned ->
        NSData.dataWithBytes(bytes = pinned.addressOf(0), length = bytes.size.toULong())
    }
    if (!fm.createFileAtPath(part, contents = data, attributes = null)) {
        throw IllegalStateException("无法保存音频")
    }
    if (fm.fileExistsAtPath(target)) fm.removeItemAtPath(target, error = null)
    if (!fm.moveItemAtPath(part, toPath = target, error = null)) {
        fm.removeItemAtPath(part, error = null)
        throw IllegalStateException("无法写入音频目标文件")
    }
    return fileUri(target)
}
