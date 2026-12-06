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
        reviewedBy: String? = null,
    ): String {
        val rev = if (reviewedBy != null) ""","reviewedBy":"$reviewedBy"""" else ""
        return """
        {"id":"$id","version":1,"kind":"$kind",
         "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS"]},
         "license":"GPL-3.0","priority":$priority,"merge":"$merge"$rev,"files":[]}
    """.trimIndent()
    }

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
                "tang-detail" to manifest(merge = "OVERRIDE", reviewedBy = "alice"),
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
    fun `新增可选字段向前兼容且未知必选维度必须被拒`() = runTest {
        val additive = """{"protocolVersion":1,"id":"tang-detail","version":1,"kind":"CONTENT",
             "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS","FUTURE_OPT"],
             "optionalDimensions":["FUTURE_OPT"]},
             "license":"GPL-3.0","priority":20,"merge":"OVERLAY","futureField":1}"""
        val ok = store(mapOf("tang-detail" to additive)).load()
        assertEquals(1, ok.packs.size, "小版本新增字段及 optionalDimensions 内的未知维度应平滑降级")
        assertTrue(ok.rejected.isEmpty())

        val requiredUnknown = """{"protocolVersion":1,"id":"tang-detail","version":1,"kind":"CONTENT",
             "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS","FUTURE_REQ"]},
             "license":"GPL-3.0","priority":20,"merge":"OVERLAY"}"""
        val rej = store(mapOf("tang-detail" to requiredUnknown)).load()
        assertTrue(rej.packs.isEmpty())
        assertEquals(1, rej.rejected.size)
        assertTrue(rej.rejected.single().reasons.any { "未识别的必选维度" in it })
    }
}
