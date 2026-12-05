package app.yuji.atlas.data

import java.util.prefs.Preferences as JvmPrefs

/** 桌面/JVM 侧：java.util.prefs 足够存一个界面偏好，不额外引依赖。 */
actual object Preferences {
    private val prefs = JvmPrefs.userRoot().node("app/jiangshan/atlas")

    actual fun getString(key: String): String? = prefs.get(key, null)

    actual fun putString(key: String, value: String) {
        prefs.put(key, value)
    }
}
