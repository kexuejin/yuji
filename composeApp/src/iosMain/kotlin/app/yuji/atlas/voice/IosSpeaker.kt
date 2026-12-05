package app.yuji.atlas.voice

import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance

/**
 * iOS 侧的朗读：[AVSpeechSynthesizer]（系统自带，不引任何第三方库）。
 *
 * 与 Android 的差别：
 *  - 没有异步初始化这回事，`speakUtterance` 随时可用；
 *  - 语速是 0..1 的归一值，不是每分钟词数，0.48 接近正常语速；
 *  - `stopSpeakingAtBoundary(Immediate)` 是唯一的打断方式，切年份前必须调用，
 *    否则新句子会排队等旧句子念完。
 */
class IosSpeaker : Speaker {

    private val synthesizer = AVSpeechSynthesizer()

    override fun speak(text: String) {
        if (text.isBlank()) return
        stop()
        val utterance = AVSpeechUtterance.speechUtteranceWithString(text)
        utterance.voice = AVSpeechSynthesisVoice.voiceWithLanguage("zh-CN")
        utterance.rate = SPEECH_RATE
        synthesizer.speakUtterance(utterance)
    }

    override fun stop() {
        synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
    }

    override fun shutdown() {
        stop()
    }

    private companion object {
        const val SPEECH_RATE = 0.48f
    }
}
