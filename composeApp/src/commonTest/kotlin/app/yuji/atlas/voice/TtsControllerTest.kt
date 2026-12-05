package app.yuji.atlas.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 节流与开关的行为测试，用一个记稿的假引擎替代平台 TTS。
 *
 * 两个真机上一定会踩到的场景都写成了用例：
 *  - 重组导致同一句被反复请求（地图每秒都在重组）；
 *  - 关掉朗读后不该再有半声。
 */
class TtsControllerTest {

    private class FakeSpeaker : Speaker {
        val spoken = mutableListOf<String>()
        var stops = 0
        var shutdowns = 0
        override fun speak(text: String) {
            spoken += text
        }

        override fun stop() {
            stops++
        }

        override fun shutdown() {
            shutdowns++
        }
    }

    @Test
    fun 关闭时一声不吭且不记稿() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.speakOnce("公元 755 年。")
        assertTrue(fake.spoken.isEmpty())
    }

    @Test
    fun 同一句只念一次() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.enable(true)
        repeat(20) { c.speakOnce("公元 755 年。") }
        assertEquals(listOf("公元 755 年。"), fake.spoken)
    }

    @Test
    fun 换了年份就念新的() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.enable(true)
        c.speakOnce("公元 755 年。")
        c.speakOnce("公元 756 年。")
        assertEquals(2, fake.spoken.size)
    }

    @Test
    fun 关掉时会停声再开能重念同一句() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.enable(true)
        c.speakOnce("公元 755 年。")
        c.enable(false)
        assertEquals(1, fake.stops)
        assertFalse(c.enabled)
        c.enable(true)
        c.speakOnce("公元 755 年。")
        assertEquals(listOf("公元 755 年。", "公元 755 年。"), fake.spoken)
    }

    @Test
    fun 空串不念() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.enable(true)
        c.speakOnce("   ")
        assertTrue(fake.spoken.isEmpty())
    }

    @Test
    fun 销毁会释放引擎并回到关闭态() {
        val fake = FakeSpeaker()
        val c = TtsController(fake)
        c.enable(true)
        c.shutdown()
        assertEquals(1, fake.shutdowns)
        assertFalse(c.enabled)
        assertFalse(c.speaking)
    }
}
