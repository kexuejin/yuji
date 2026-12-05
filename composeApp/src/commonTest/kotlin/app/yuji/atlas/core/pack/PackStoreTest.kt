package app.yuji.atlas.core.pack

import app.yuji.atlas.core.InMemoryAssetSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackStoreTest {

    private fun manifest(
        id: String = "tang-detail",
        kind: String = "CONTENT",
        merge: String = "OVERLAY",
        priority: Int = 20,
    ): String = """
        {"id":"$id","version":1,"kind":"$kind",
         "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS"]},
         "license":"GPL-3.0","priority":$priority,"merge":"$merge","files":[]}
    """.trimIndent()

    private fun store(
        packs: Map<String, String>,
        index: String? = """{"schemaVersion":1,"packs":[{"id":"tang-detail","path":"tang-detail"}]}""",
    ): PackStore {
        val files = mutableMapOf<String, ByteArray>()
        if (index != null) files["files/atlas/packs/index.json"] = index.encodeToByteArray()
        packs.forEach { (id, m) ->
            files["files/atlas/packs/$id/manifest.json"] = m.encodeToByteArray()
        }
        return PackStore(InMemoryAssetSource("test", files))
    }

    @Test
    fun `合法包被装载`() = runTest {
        val result = store(mapOf("tang-detail" to manifest())).load()
        assertEquals(1, result.packs.size)
        assertEquals("tang-detail", result.packs.single().id)
        assertTrue(result.rejected.isEmpty())
    }

    @Test
    fun `几何包不允许 overlay`() = runTest {
        val result = store(mapOf("tang-detail" to manifest(kind = "GEOMETRY", merge = "OVERLAY"))).load()
        assertTrue(result.packs.isEmpty())
        assertEquals(1, result.rejected.size)
        assertTrue(result.rejected.single().reasons.any { it.contains("GEOMETRY") || it.contains("REPLACE") })
    }

    @Test
    fun `没有索引时返回空且不报错`() = runTest {
        val result = store(emptyMap(), index = null).load()
        assertTrue(result.packs.isEmpty())
        assertTrue(result.rejected.isEmpty())
    }

    @Test
    fun `高优先级包被选中`() = runTest {
        val result = store(
            mapOf(
                "tang-detail" to manifest(),
                "tang-errata" to manifest(id = "tang-errata", merge = "OVERLAY", priority = 10),
            ),
            index = """{"schemaVersion":1,"packs":[
                {"id":"tang-detail","path":"tang-detail"},
                {"id":"tang-errata","path":"tang-errata"}]}""",
        ).load()
        val decision = result.select("tang", 700, Dimension.EVENTS)
        assertTrue(decision is PackResolver.Decision.Apply)
        assertEquals("tang-detail", (decision as PackResolver.Decision.Apply).winners.single().id)
    }

    @Test
    fun `索引版本过高整包拒绝`() = runTest {
        val result = store(
            mapOf("tang-detail" to manifest()),
            index = """{"schemaVersion":9,"packs":[]}""",
        ).load()
        assertTrue(result.packs.isEmpty())
        assertEquals(1, result.rejected.size)
    }

    @Test
    fun `未知字段必须被拒而不是静默忽略`() = runTest {
        val bad = """{"id":"tang-detail","version":1,"kind":"CONTENT",
             "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS"]},
             "license":"GPL-3.0","priority":20,"merge":"OVERLAY","mystery":1}"""
        val result = store(mapOf("tang-detail" to bad)).load()
        assertTrue(result.packs.isEmpty())
        assertEquals(1, result.rejected.size)
    }
}
