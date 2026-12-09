package app.yuji.atlas.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 旁白的开关与节流。
 *
 * 只做两件平台无关的事：
 *  1. **开关**：关掉时连平台引擎都不该被调用（用户关掉朗读后不该再有半声）。
 *  2. **同一句不重复念**：年份变化会带动整棵树重组，旁白若挂在重组里而没有这层去重，
 *     一句话会被念几十遍。
 *
 * 平台差异全部收在 [Speaker] 后面，所以这一层可以在 JVM 上用一个记文稿的假引擎测。
 */
class TtsController(private val speaker: Speaker = NoSpeaker) {

    /** 是否开启朗读。默认关——突然出声是惊吓，不是功能。 */
    var enabled by mutableStateOf(false)
        private set

    /** 是否正在念（只用于界面显示「朗读中」）。 */
    var speaking by mutableStateOf(false)
        private set

    /** 上一句念过的文本，用来挡住重组导致的重念。 */
    private var lastSpoken: String? = null

    // 名字不能叫 setEnabled：`var enabled` 的私有 setter 在 JVM 上正好也叫 setEnabled，
    // 会撞成 Platform declaration clash（编译期就报）。
    fun enable(on: Boolean) {
        if (enabled == on) return
        enabled = on
        if (!on) stop()
    }

    fun toggle() = enable(!enabled)

    /**
     * 若与上一句不同则念出来。空串直接忽略（该年既无年号也无大事时不出声）。
     *
     * 关闭状态下**不写** [lastSpoken]：先关再开时，同一句应当能被重新念出来。
     */
    fun speakOnce(text: String) {
        if (!enabled) return
        val line = text.trim()
        if (line.isEmpty() || line == lastSpoken) return
        lastSpoken = line
        speaking = true
        speaker.speak(line)
    }

    /** 用户显式点击「朗读」某段内容时直接播报，不受时间轴自动旁白开关限制。 */
    fun speakNow(text: String) {
        val line = text.trim()
        if (line.isEmpty()) return
        lastSpoken = line
        speaking = true
        speaker.speak(line)
    }

    fun stop() {
        speaker.stop()
        speaking = false
        lastSpoken = null
    }

    /** App 退到后台或 Activity 销毁时调用：停声 + 释放引擎。 */
    fun shutdown() {
        speaker.stop()
        speaker.shutdown()
        speaking = false
        lastSpoken = null
        enabled = false
    }
}
