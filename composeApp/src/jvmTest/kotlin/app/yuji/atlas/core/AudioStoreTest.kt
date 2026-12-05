package app.yuji.atlas.core

import app.yuji.atlas.core.media.AudioStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlinx.coroutines.test.runTest

/** 按需下载的本地路径：file:// 源足以覆盖「下载→校验→落盘→复用」全链路。 */
class AudioStoreTest {
    private var root: String? = null

    @AfterTest
    fun tearDown() {
        AudioStore.rootOverride = null
        root?.let { File(it).deleteRecursively() }
    }

    private fun oggBytes(size: Int = 200_000): ByteArray =
        ByteArray(size).also { b ->
            "OggS".toByteArray().copyInto(b)
            for (i in 4 until size) b[i] = (i % 251).toByte()
        }

    @Test
    fun fileNameComesFromMp3Path() {
        assertEquals("liu_shui.ogg", AudioStore.fileName("assets/audio/liu_shui.mp3"))
        assertEquals("pingsha_luoyan.ogg", AudioStore.fileName("assets/audio/pingsha_luoyan.mp3"))
    }

    @Test
    fun downloadsThenReusesLocalCopy() = runTest {
        val dir = Files.createTempDirectory("yuji-audio").toString()
        root = dir
        AudioStore.rootOverride = dir
        val source = File(dir, "source.ogg").apply { writeBytes(oggBytes()) }

        val uri = AudioStore.ensure("liu_shui.ogg", source.toURI().toString())
        assertEquals("file", uri.substringBefore(':'))
        assertNotNull(AudioStore.localUri("liu_shui.ogg"))

        // 源文件删掉后再取：必须命中本地副本，而不是重新下载失败
        source.delete()
        assertEquals(uri, AudioStore.ensure("liu_shui.ogg", source.toURI().toString()))
    }

    @Test
    fun rejectsNonOggPayload() = runTest {
        val dir = Files.createTempDirectory("yuji-audio").toString()
        root = dir
        AudioStore.rootOverride = dir
        val bad = File(dir, "bad.ogg").apply { writeBytes(ByteArray(200_000) { 7 }) }
        assertFailsWith<IllegalStateException> {
            AudioStore.ensure("bad.ogg", bad.toURI().toString())
        }
    }

    @Test
    fun failsWhenNoRemoteSource() = runTest {
        val dir = Files.createTempDirectory("yuji-audio").toString()
        root = dir
        AudioStore.rootOverride = dir
        assertFailsWith<IllegalStateException> {
            AudioStore.ensure("missing.ogg", null)
        }
    }
}
