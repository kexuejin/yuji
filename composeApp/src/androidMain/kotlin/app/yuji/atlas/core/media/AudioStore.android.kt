package app.yuji.atlas.core.media

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun audioDir(): File? {
    val root = audioRoot() ?: return null
    return File(root, "audio").apply { mkdirs() }
}

actual fun platformLocalAudioUri(fileName: String): String? =
    audioDir()?.resolve(fileName)?.takeIf { it.isFile && it.length() > AUDIO_MIN_BYTES }?.toURI()?.toString()

/** 把内置音频落到外部数据目录；先写 .part 再改名，避免半截文件被当成可播。 */
actual suspend fun platformSaveAudio(fileName: String, bytes: ByteArray): String = withContext(Dispatchers.IO) {
    val dir = audioDir() ?: throw IllegalStateException("没有可写的数据目录")
    val target = File(dir, fileName)
    if (target.isFile && target.length() > AUDIO_MIN_BYTES) return@withContext target.toURI().toString()
    val tmp = File(dir, "$fileName.part")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(target)) {
        tmp.delete()
        throw IllegalStateException("无法保存音频")
    }
    target.toURI().toString()
}
