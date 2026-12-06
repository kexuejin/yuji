package app.yuji.atlas.core.pack

import app.yuji.atlas.core.InMemoryAssetSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * base schema 兼容性（WP-23 「旧包兼容」验收）。
 *
 * 规则只有一条：包声明的 requiresBaseSchema 高于当前应用 → 拒绝并说明原因；
 * 低于或等于 → 放行（否则每次 base 升版都要重发所有内容包）。
 */
class SchemaVersionTest {

    private fun manifest(requires: Int): String = """
        {"id":"tang-detail","version":1,"kind":"CONTENT",
         "scope":{"dynasties":["tang"],"from":618,"to":907,"dimensions":["EVENTS"]},
         "license":"GPL-3.0","priority":20,"merge":"OVERLAY",
         "requiresBaseSchema":$requires,"files":[]}
    """.trimIndent()

    private fun store(requires: Int): PackStore {
        val files = mapOf(
            "files/atlas/packs/index.json" to
                """{"schemaVersion":1,"packs":[{"id":"tang-detail","path":"tang-detail"}]}""".encodeToByteArray(),
            "files/atlas/packs/tang-detail/manifest.json" to manifest(requires).encodeToByteArray(),
        )
        return PackStore(InMemoryAssetSource("test", files))
    }

    @Test
    fun `旧包（requiresBaseSchema 更低）仍然被接受`() = runTest {
        val result = store(requires = PackSchema.BASE_VERSION - 1).load()
        assertTrue(result.rejected.isEmpty(), "旧包不应被拒：${result.rejected}")
        assertEquals("tang-detail", result.packs.single().id)
    }

    @Test
    fun `需要更新 base schema 的包被拒并说明原因`() = runTest {
        val result = store(requires = PackSchema.BASE_VERSION + 1).load()
        assertTrue(result.packs.isEmpty())
        val reason = result.rejected.single().reasons.joinToString("；")
        assertTrue("base schema" in reason, reason)
    }

    @Test
    fun `清单默认按当前 base schema 声明`() {
        val m = PackManifest(
            id = "x",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.EVENTS)),
            license = "GPL-3.0",
        )
        assertEquals(PackSchema.BASE_VERSION, m.requiresBaseSchema)
    }

    @Test
    fun `resolver 对更新的 base 需求报错 对旧版本放行`() {
        fun m(requires: Int) = PackManifest(
            id = "x",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.EVENTS)),
            license = "GPL-3.0",
            requiresBaseSchema = requires,
        )
        assertTrue(
            PackResolver.validate(m(PackSchema.BASE_VERSION + 1))
                .any { "base schema" in it },
            "更新 base 需求必须报错",
        )
        assertTrue(
            PackResolver.validate(m(PackSchema.BASE_VERSION - 1)).isEmpty(),
            "旧包必须放行",
        )
    }
}
