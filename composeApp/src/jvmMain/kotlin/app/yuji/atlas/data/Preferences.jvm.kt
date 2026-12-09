package app.yuji.atlas.data

import java.util.concurrent.ConcurrentHashMap
import java.util.prefs.Preferences as JvmPrefs

/**
 * 桌面/JVM 侧：java.util.prefs 存界面偏好；JVM 单测通过 `-Dyuji.prefs.memory=true`
 * 切到内存 Map，避免污染宿主机用户偏好或导致测试间串状态。
 */
actual object Preferences {
    private val inMemory: Boolean
        get() = System.getProperty("yuji.prefs.memory") == "true"

    private val memoryStore = ConcurrentHashMap<String, String>()
    private val prefs by lazy { JvmPrefs.userRoot().node("app/yuji/atlas") }

    actual fun getString(key: String): String? =
        if (inMemory) memoryStore[key] else prefs.get(key, null)

    actual fun putString(key: String, value: String) {
        if (inMemory) {
            memoryStore[key] = value
        } else {
            prefs.put(key, value)
        }
    }
}
