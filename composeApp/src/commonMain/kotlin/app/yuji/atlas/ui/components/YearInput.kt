package app.yuji.atlas.ui.components

/**
 * 「跳到某一年」的输入解析。
 *
 * 为什么需要它：全时段滑轨是 2351 年压在约 900px 上，**1 年 ≈ 0.4px**，
 * 手指拖不出「公元 755 年」这种精度；缩放能解决一部分，但用户心里有具体年份时，
 * 最直接的路是把它写出来。所以抽屉里给一个输入框，而不是再加一根滑轨。
 *
 * 认得的写法（同一件事，古与今两种写法都要认，用户不会按我们的规矩打字）：
 * - `755`、`1948`、`755年`
 * - `前755`、`-755`、`－755`
 * - `公元前755`、`公元前 755 年`、`公元755年`
 * - 全角数字 `７５５`
 *
 * 不认得的写法一律返回 null（调用方据此提示），不做模糊猜测：猜错年份比报错更糟。
 */
object YearInput {

    /** 解析不出返回 null；能解析出则返回带符号的年份（公元前为负）。 */
    fun parse(raw: String): Int? {
        val t = raw.trim().replace(" ", "").replace("\u3000", "").replace("　", "")
        if (t.isEmpty()) return null
        val digits = StringBuilder()
        for (ch in t) {
            val d = when (ch) {
                in '0'..'9' -> ch
                in '０'..'９' -> ('0' + (ch - '０'))
                else -> continue
            }
            digits.append(d)
        }
        if (digits.isEmpty()) return null
        val n = digits.toString().toIntOrNull() ?: return null
        val bc = t.startsWith("-") || t.startsWith("－") || t.startsWith("前") || t.contains("公元前")
        return if (bc) -n else n
    }

    /** 输入框下面的提示，与 [parse] 认得的写法一一对应。 */
    const val HINT: String = "可写 755、前 755、-755、公元前 755 年"

    /**
     * 年份是否落在舆图数据里。
     *
     * 另外挡掉公元 0 年：中国纪年里没有「公元 0 年」（前 1 年之后直接是公元 1 年），
     * 让 0 混进去会得到一个既不是前朝也不是后朝的年份。
     */
    fun isValid(year: Int, range: IntRange): Boolean = year != 0 && year in range
}
