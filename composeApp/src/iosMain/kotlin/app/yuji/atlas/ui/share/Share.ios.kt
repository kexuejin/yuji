@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.yuji.atlas.ui.share

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIImage
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

actual fun platformShare(text: String) {
    val root: UIViewController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return
    val controller = UIActivityViewController(
        activityItems = listOf(text),
        applicationActivities = null,
    )
    // iPad 上 UIActivityViewController 必须以 popover 形式出现，否则运行期直接抛异常。
    controller.popoverPresentationController?.sourceView = root.view
    root.presentViewController(controller, animated = true, completion = null)
}

actual fun encodeImageBitmapToPng(bitmap: ImageBitmap): ByteArray? = runCatching {
    Image.makeFromBitmap(bitmap.asSkiaBitmap())
        .encodeToData(EncodedImageFormat.PNG)
        ?.bytes
}.getOrNull()

actual fun platformShareImage(pngBytes: ByteArray, fileName: String, caption: String): Boolean {
    if (pngBytes.isEmpty()) return false
    val root: UIViewController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return false
    val data: NSData = pngBytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = pngBytes.size.toULong())
    }
    val image = UIImage(data = data)
    val items = buildList<Any> {
        add(image)
        if (caption.isNotBlank()) add(caption)
    }
    val controller = UIActivityViewController(
        activityItems = items,
        applicationActivities = null,
    )
    controller.popoverPresentationController?.sourceView = root.view
    root.presentViewController(controller, animated = true, completion = null)
    return true
}
