package app.yuji.atlas.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 批次 H20：播放倍速。
 *
 * 网页版时间轴播放有 0.5 / 1 / 2 / 4× 四档；移动端三个播放器（行迹 / 并看 / 事件）
 * 都写死 2.2 秒一站，战国那种一年一动和唐那种十年一动只能靠等。
 *
 * 四档共用一份状态：用户调过一次，三个播放器都跟着变——同一个 App 里
 * 「快一点」不该是三个地方各调一次。不写盘：倍速是当前心情，不是长期偏好。
 */
object PlaySpeed {

    /** 原速 2.2 秒一站，与网页版 1× 的节奏一致。 */
    const val BASE_MS: Long = 2200L

    val steps: List<Float> = listOf(1f, 2f, 4f, 0.5f)

    var factor: Float by mutableStateOf(1f)
        private set

    /** 下一档：1 → 2 → 4 → 0.5 → 1。 */
    fun cycle() {
        val i = steps.indexOf(factor)
        factor = steps[(if (i < 0) 0 else i + 1) % steps.size]
    }

    /** 当前档位下每站该停多久。 */
    fun delayMs(): Long = baseDelay(BASE_MS)

    /** 给定原速时长，算出当前档位下的时长（下限 60ms，避免 4× 变成不给看）。 */
    fun baseDelay(baseMs: Long): Long = (baseMs / factor).toLong().coerceAtLeast(60L)

    /** 显示用：1× / 2× / 4× / 0.5×。 */
    fun label(): String = if (factor == factor.toLong().toFloat()) "${factor.toLong()}×"
    else "${factor}×"

    /** 单测复位用（UI 之外没有别的写入口）。 */
    internal fun resetForTest() { factor = 1f }
}
