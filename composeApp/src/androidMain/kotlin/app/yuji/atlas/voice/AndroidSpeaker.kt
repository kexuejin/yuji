package app.yuji.atlas.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Android 侧的朗读：[android.speech.tts.TextToSpeech]（系统自带，无需任何第三方库）。
 *
 * 两个必须处理好的坑：
 *  1. **TTS 初始化是异步的**。构造后立刻 `speak` 会被静默丢掉，所以这里把首次要念的话
 *     存进 [pending]，在 `onInit` 回调里补念——否则用户第一次点朗读会以为坏了。
 *  2. **不 `shutdown` 会漏一个引擎进程**（部分 ROM 上还会常驻通知）。Activity 销毁时
 *     必须调用 [shutdown]（见 MainActivity）。
 */
class AndroidSpeaker(context: Context) : Speaker {

    private var engine: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    init {
        val app = context.applicationContext
        engine = TextToSpeech(app) { status -> onInit(status) }
    }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        ready = true
        engine?.let { t ->
            // 中文语音包不一定装齐：设不上就用系统默认，绝不因此不念。
            runCatching { t.language = Locale.SIMPLIFIED_CHINESE }
            runCatching { t.setSpeechRate(0.95f) }
        }
        pending?.let {
            pending = null
            speakNow(it)
        }
    }

    override fun speak(text: String) {
        if (text.isBlank()) return
        if (!ready) {
            // 只保留最新一句：初始化期间连点年份，念最后那一年的就够了。
            pending = text
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        // QUEUE_FLUSH：切年份时旧句子立刻让位，不排长队。
        engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
    }

    override fun stop() {
        pending = null
        engine?.stop()
    }

    override fun shutdown() {
        pending = null
        ready = false
        engine?.stop()
        engine?.shutdown()
        engine = null
    }

    private companion object {
        const val UTTERANCE_ID = "jiangshan-narration"
    }
}
