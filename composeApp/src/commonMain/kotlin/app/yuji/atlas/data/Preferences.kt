package app.yuji.atlas.data

/**
 * 极小的键值存储：只存「用户明确选过的偏好」（现在只有界面文字）。
 *
 * 为什么不引库：需求只有读写一个字符串，而项目要求全部依赖开源可审计；
 * 平台各有一行现成实现（SharedPreferences / NSUserDefaults），引一个
 * 跨平台设置库不划算。
 */
expect object Preferences {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}
