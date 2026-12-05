package app.yuji.atlas.ui.components

/**
 * 大事页的 18 朝分组名表（批次 H12）。
 *
 * 为什么是 18 朝而不是 [ChronicleData] 的 14 朝：`LandmarkEvent.dynastyKey` 本来就是 18 个值，
 * 直接用零映射；14 朝会把北宋南宋合成「宋」，而靖康前后是两段完全不同的局面，
 * 读者在「宋 319 条大事」里分不出谁是谁。
 *
 * 未知 key **原样返回**：上游加一朝时，事件仍进列表、名字显示成 key 本身，
 * 而不是被静默丢弃——静默少几十条是最难查的那种 bug。
 */
object EventGroups {

    /** 按时间顺序的 18 朝；`first` 与 `LandmarkEvent.dynastyKey` 一一对应。 */
    val all: List<Pair<String, String>> = listOf(
        "zhanguo" to "战国",
        "qin" to "秦",
        "xihan" to "西汉",
        "donghan" to "东汉",
        "sanguo" to "三国",
        "xijin" to "西晋",
        "dongjin" to "东晋",
        "nanbei" to "南北朝",
        "sui" to "隋",
        "tang" to "唐",
        "wudai" to "五代",
        "beisong" to "北宋",
        "nansong" to "南宋",
        "yuan" to "元",
        "ming" to "明",
        "qing" to "清",
        "roc" to "民国",
        // 数据里这 7 条事件是 1956—2018 年，超出疆域全域（止于 1948）。
        // 叫「当代」而不是「中华人民共和国」：它是列表里一段的标题，短比全称有用。
        "prc" to "当代",
    )

    /** 未知 key 原样返回，不返回空串、不抛异常。 */
    fun zhOf(key: String): String = all.firstOrNull { it.first == key }?.second ?: key

    /** 排序用；未知 key 排最后（返回 `all.size`，不越界）。 */
    fun orderOf(key: String): Int = all.indexOfFirst { it.first == key }.let { if (it < 0) all.size else it }
}
