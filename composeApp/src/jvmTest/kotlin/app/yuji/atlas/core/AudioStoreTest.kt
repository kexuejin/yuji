package app.yuji.atlas.core

import app.yuji.atlas.core.media.AudioStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** 内置音频首播落盘：注入读取器即可覆盖「读内置→校验→落盘→复用」全链路，不需要真 APK。 */
class AudioStoreTest {
    private var root: String? = null

    @AfterTest
    fun tearDown() {
        AudioStore.rootOverride = null
        AudioStore.bundledReader = null
        root?.let { File(it).deleteRecursively() }
    }

    private fun tempRoot(): String =
        Files.createTempDirectory("yuji-audio").toString().also {
            root = it
            AudioStore.rootOverride = it
        }

    /** 真 m4a 的前 4 字节是盒长度，第 4..8 字节是 "ftyp"（与 ffmpeg 产出一致）。 */
    private fun m4aBytes(size: Int = 200_000): ByteArray =
        ByteArray(size).also { b ->
            "ftyp".toByteArray().copyInto(b, 4)
            for (i in 8 until size) b[i] = (i % 251).toByte()
        }

    @Test
    fun fileNameComesFromMp3Path() {
        assertEquals("liu_shui.m4a", AudioStore.fileName("assets/audio/liu_shui.mp3"))
        assertEquals("pingsha_luoyan.m4a", AudioStore.fileName("assets/audio/pingsha_luoyan.mp3"))
    }

    @Test
    fun savesBundledAudioThenReusesLocalCopy() = runTest {
        val dir = tempRoot()
        var reads = 0
        AudioStore.bundledReader = { path ->
            reads++
            assertEquals("files/atlas/audio/liu_shui.m4a", path)
            m4aBytes()
        }

        val uri = AudioStore.ensure("liu_shui.m4a")
        assertEquals("file", uri.substringBefore(':'))
        assertEquals(1, reads)
        assertNotNull(AudioStore.localUri("liu_shui.m4a"))
        assertTrue(File(dir, "audio/liu_shui.m4a").isFile)

        // 第二次：命中本地副本，不再读内置资产（内置资产缺失也不影响已缓存的曲目）
        AudioStore.bundledReader = { error("本地已有却还去读内置资产") }
        assertEquals(uri, AudioStore.ensure("liu_shui.m4a"))
        assertEquals(1, reads)
    }

    @Test
    fun rejectsNonM4aPayload() = runTest {
        tempRoot()
        AudioStore.bundledReader = { ByteArray(200_000) { 7 } }
        assertFailsWith<IllegalStateException> { AudioStore.ensure("bad.m4a") }
    }

    @Test
    fun reportsMissingBundledAssetWithActionableMessage() = runTest {
        tempRoot()
        AudioStore.bundledReader = { throw IllegalStateException("MissingResourceException") }
        val e = assertFailsWith<IllegalStateException> { AudioStore.ensure("missing.m4a") }
        assertTrue(e.message!!.contains("未装配"), e.message)
        assertTrue(e.message!!.contains("fetch-atlas.sh"), e.message)
    }
}
