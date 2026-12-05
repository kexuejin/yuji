package app.yuji.atlas.core

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DirectoryAssetSourceTest {

    @Test
    fun readsAndLists() = runBlocking {
        val root = Files.createTempDirectory("yuji").toFile()
        root.resolve("files/atlas").mkdirs()
        root.resolve("files/atlas/a.txt").writeText("hi")
        val source = DirectoryAssetSource(root.absolutePath)
        assertEquals("hi", source.read("files/atlas/a.txt")?.decodeToString())
        assertEquals(listOf("files/atlas/a.txt"), source.list("files/atlas"))
        assertNull(source.read("files/atlas/missing.txt"))
    }

    @Test
    fun rejectsTraversal() = runBlocking {
        val root = Files.createTempDirectory("yuji").toFile()
        val source = DirectoryAssetSource(root.absolutePath)
        assertNull(source.read("../../etc/passwd"))
    }
}
