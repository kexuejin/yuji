package app.yuji.atlas.ui.share

import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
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
