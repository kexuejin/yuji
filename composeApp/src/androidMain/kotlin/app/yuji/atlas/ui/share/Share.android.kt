package app.yuji.atlas.ui.share

import android.content.Context
import android.content.Intent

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
