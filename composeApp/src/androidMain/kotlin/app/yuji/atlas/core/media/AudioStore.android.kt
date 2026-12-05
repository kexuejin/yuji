package app.yuji.atlas.core.media

import app.yuji.atlas.core.platformDataDir
import java.io.File
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun audioDir(): File? {
    val root = audioRoot() ?: return null
    return File(root, "audio").apply { mkdirs() }
}

actual fun platformLocalAudioUri(fileName: String): String? =
    audioDir()?.resolve(fileName)?.takeIf { it.isFile && it.length() > MIN_BYTES }?.toURI()?.toString()

actual suspend fun platformDownloadAudio(fileName: String, url: String): String = withContext(Dispatchers.IO) {
    val dir = audioDir() ?: throw IllegalStateException("没有可写的数据目录")
    val target = File(dir, fileName)
    if (target.isFile && target.length() > MIN_BYTES) return@withContext target.toURI().toString()
    val tmp = File(dir, "$fileName.part")
    URI(url).toURL().openConnection().apply {
        connectTimeout = 15_000
        readTimeout = 90_000
        setRequestProperty("User-Agent", "Yuji/0.2 (atlas audio)")
    }.getInputStream().use { input ->
        tmp.outputStream().use { input.copyTo(it) }
    }
    val head = tmp.inputStream().use { it.readNBytes(4) }
    if (String(head) != "OggS") { tmp.delete(); throw IllegalStateException("下载内容不是 Ogg 音频") }
    if (tmp.length() <= MIN_BYTES) { tmp.delete(); throw IllegalStateException("下载内容过小") }
    if (!tmp.renameTo(target)) { tmp.delete(); throw IllegalStateException("无法保存音频") }
    target.toURI().toString()
}

private const val MIN_BYTES = 100_000L
