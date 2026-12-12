package app.yuji.atlas.ui.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

/** 分享需要 Activity/Context；由 [MainActivity] 在 onCreate 注入 applicationContext。 */
object AndroidShare {
    internal var context: Context? = null

    fun init(context: Context) {
        this.context = context.applicationContext
    }
}

actual fun platformShare(text: String) {
    val ctx = AndroidShare.context ?: return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, null).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    ctx.startActivity(chooser)
}

actual fun encodeImageBitmapToPng(bitmap: ImageBitmap): ByteArray? = runCatching {
    val out = ByteArrayOutputStream()
    val ok = bitmap.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)
    if (ok) out.toByteArray() else null
}.getOrNull()

actual fun platformShareImage(pngBytes: ByteArray, fileName: String, caption: String): Boolean {
    val ctx = AndroidShare.context ?: return false
    if (pngBytes.isEmpty()) return false
    return runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "yuji_poster.png" }
        val dir = File(ctx.cacheDir, "posters").apply { mkdirs() }
        val file = File(dir, safeName)
        file.writeBytes(pngBytes)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
            clipData = ClipData.newRawUri("yuji_poster", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(chooser)
        true
    }.getOrDefault(false)
}
