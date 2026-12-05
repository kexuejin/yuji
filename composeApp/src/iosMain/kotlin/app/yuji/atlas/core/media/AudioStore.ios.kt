package app.yuji.atlas.core.media

import app.yuji.atlas.core.platformDataDir
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL

@OptIn(ExperimentalForeignApi::class)
actual fun platformLocalAudioUri(fileName: String): String? {
    val root = audioRoot() ?: return null
    val path = "$root/audio/$fileName"
    return if (NSFileManager.defaultManager.fileExistsAtPath(path)) "file://$path" else null
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun platformDownloadAudio(fileName: String, url: String): String {
    val root = audioRoot() ?: throw IllegalStateException("没有可写的数据目录")
    val dir = "$root/audio"
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    val target = "$dir/$fileName"
    val nsUrl = NSURL(string = url) ?: throw IllegalStateException("无效的下载地址")
    val data = NSData.dataWithContentsOfURL(nsUrl) ?: throw IllegalStateException("下载失败")
    if (data.length.toLong() <= 100_000L) throw IllegalStateException("下载内容过小")
    if (!NSFileManager.defaultManager.createFileAtPath(target, contents = data, attributes = null)) {
        throw IllegalStateException("无法保存音频")
    }
    return "file://$target"
}
