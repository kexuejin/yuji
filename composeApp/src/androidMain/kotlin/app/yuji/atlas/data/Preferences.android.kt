package app.yuji.atlas.data

import android.content.Context
import android.content.SharedPreferences

actual object Preferences {
    private var prefs: SharedPreferences? = null

    /** 由 MainActivity 在 onCreate 里注入 applicationContext（common 代码拿不到 Context）。 */
    fun init(context: Context) {
        prefs = context.getSharedPreferences("jiangshan", Context.MODE_PRIVATE)
    }

    actual fun getString(key: String): String? = prefs?.getString(key, null)

    actual fun putString(key: String, value: String) {
        prefs?.edit()?.putString(key, value)?.apply()
    }
}
