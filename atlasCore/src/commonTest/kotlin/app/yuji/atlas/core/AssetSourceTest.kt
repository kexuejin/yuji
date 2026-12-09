package app.yuji.atlas.core

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AssetSourceTest {

    private fun bytes(text: String) = text.encodeToByteArray()

    @Test
    fun `组合来源先命中者生效`() = runBlocking {
        val bundled = InMemoryAssetSource("bundled", mapOf("a.txt" to bytes("base")))
        val external = InMemoryAssetSource("external", mapOf("a.txt" to bytes("new"), "b.txt" to bytes("only-ext")))
        val composite = CompositeAssetSource(listOf(external, bundled))

        assertEquals("new", composite.read("a.txt")?.decodeToString())
        assertEquals("only-ext", composite.read("b.txt")?.decodeToString())
        assertEquals("external", composite.originOf("a.txt"))
    }

    @Test
    fun `外部缺失时回退内置`() = runBlocking {
        val bundled = InMemoryAssetSource("bundled", mapOf("a.txt" to bytes("base")))
        val external = InMemoryAssetSource("external", emptyMap())
        val composite = CompositeAssetSource(listOf(external, bundled))

        assertEquals("base", composite.read("a.txt")?.decodeToString())
        assertEquals("bundled", composite.originOf("a.txt"))
    }

    @Test
    fun `缺失文件返回 null 而不是抛异常`() = runBlocking {
        val source = InMemoryAssetSource("empty", emptyMap())
        assertNull(source.read("missing.gz"))
    }

    @Test
    fun `list 合并去重并排序`() = runBlocking {
        val a = InMemoryAssetSource("a", mapOf("p/1" to ByteArray(0), "p/2" to ByteArray(0)))
        val b = InMemoryAssetSource("b", mapOf("p/2" to ByteArray(0), "p/3" to ByteArray(0)))
        assertEquals(listOf("p/1", "p/2", "p/3"), CompositeAssetSource(listOf(a, b)).list("p/"))
    }

    @Test
    fun `组合来源不能为空`() {
        assertFailsWith<IllegalArgumentException> { CompositeAssetSource(emptyList()) }
    }
}
