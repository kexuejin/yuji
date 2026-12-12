package app.yuji.atlas.ui.share

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/** JVM 测试/桌面调试钩子：允许单测截获导出的海报字节与文件名。 */
object JvmShareHook {
    var onShareImage: ((pngBytes: ByteArray, fileName: String, caption: String) -> Boolean)? = null
}

/** JVM 目标没有系统分享面板：用于测试与桌面调试，静默忽略。 */
actual fun platformShare(text: String) = Unit

actual fun encodeImageBitmapToPng(bitmap: ImageBitmap): ByteArray? = runCatching {
    Image.makeFromBitmap(bitmap.asSkiaBitmap())
        .encodeToData(EncodedImageFormat.PNG)
        ?.bytes
}.getOrNull()

actual fun platformShareImage(pngBytes: ByteArray, fileName: String, caption: String): Boolean {
    if (pngBytes.isEmpty()) return false
    JvmShareHook.onShareImage?.let { return it(pngBytes, fileName, caption) }
    return runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "yuji_poster.png" }
        val out = File(System.getProperty("java.io.tmpdir"), safeName)
        out.writeBytes(pngBytes)
        true
    }.getOrDefault(false)
}
