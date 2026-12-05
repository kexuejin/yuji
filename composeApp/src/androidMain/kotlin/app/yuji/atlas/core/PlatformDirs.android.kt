package app.yuji.atlas.core

import android.content.Context

private var appContext: Context? = null

/** 由 MainActivity 在 onCreate 注入（与 Preferences.init 同款做法）。 */
fun initPlatformDirs(context: Context) {
    appContext = context.applicationContext
}

actual fun platformDataDir(): String? = appContext?.filesDir?.absolutePath
