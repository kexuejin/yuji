package app.yuji.atlas.voice

/**
 * 朗读引擎的平台接口（网页版 `act-narrator` 的对应能力）。
 *
 * 为什么不引第三方库：本仓库要开源，而机器上现成的 `kapp-lib` 系列（speech-tts 等）
 * **没有开源**，不能在开源项目里当依赖。所以这里只留一个最小的接口，
 * 两端各自用系统能力实现——Android 的 `android.speech.tts.TextToSpeech`、
 * iOS 的 `AVSpeechSynthesizer`（见 androidMain / iosMain 的同名实现）。
 *
 * JVM 单测不实现它：默认就用 [NoSpeaker]，朗读计划（[NarrationPlan]）与节流
 * （[TtsController]）都是纯逻辑，不需要真的出声。
 */
interface Speaker {
    /** 说一句。实现方负责排队/打断策略；重复调用同一句不算错。 */
    fun speak(text: String)

    /** 立刻停下（切年份、退出朗读都要能立刻静音）。 */
    fun stop()

    /** 释放底层资源（Android 的 TTS 不 shutdown 会漏一个引擎进程）。 */
    fun shutdown()
}

/** 没有朗读实现时的占位：所有调用都是空操作，绝不抛异常。 */
object NoSpeaker : Speaker {
    override fun speak(text: String) = Unit
    override fun stop() = Unit
    override fun shutdown() = Unit
}
