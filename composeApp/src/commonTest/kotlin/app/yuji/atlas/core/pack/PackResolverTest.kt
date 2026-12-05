package app.yuji.atlas.core.pack

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackResolverTest {

    private fun manifest(
        id: String,
        kind: PackKind = PackKind.CONTENT,
        merge: MergeMode = MergeMode.OVERLAY,
        priority: Int = 20,
        scope: PackScope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.EVENTS)),
        reviewedBy: String? = null,
    ) = PackManifest(
        id = id,
        version = 1,
        kind = kind,
        scope = scope,
        license = "GPL-3.0",
        priority = priority,
        merge = merge,
        reviewedBy = reviewedBy,
    )

    @Test
    fun `scope 按朝代 年份 维度判定`() {
        val scope = PackScope(dynasties = listOf("tang"), from = 618, to = 907, dimensions = listOf(Dimension.EVENTS))
        assertTrue(scope.covers("tang", 700, Dimension.EVENTS))
        assertTrue(!scope.covers("song", 700, Dimension.EVENTS))
        assertTrue(!scope.covers("tang", 600, Dimension.EVENTS))
        assertTrue(!scope.covers("tang", 700, Dimension.CITIES))
    }

    @Test
    fun `几何包必须是 REPLACE`() {
        val errors = PackResolver.validate(
            manifest("geo", kind = PackKind.GEOMETRY, merge = MergeMode.OVERLAY)
        )
        assertTrue(errors.any { "GEOMETRY" in it })
    }

    @Test
    fun `REPLACE 必须声明完整年份区间`() {
        val errors = PackResolver.validate(
            manifest("geo", kind = PackKind.GEOMETRY, merge = MergeMode.REPLACE, scope = PackScope(dynasties = listOf("tang")))
        )
        assertTrue(errors.any { "from/to" in it })
    }

    @Test
    fun `OVERRIDE 必须经人审`() {
        val errors = PackResolver.validate(manifest("edit", merge = MergeMode.OVERRIDE))
        assertTrue(errors.any { "reviewedBy" in it })
    }

    @Test
    fun `同优先级覆盖包冲突时拒绝`() {
        val a = manifest("a", merge = MergeMode.OVERRIDE, priority = 20, reviewedBy = "alice")
        val b = manifest("b", merge = MergeMode.OVERRIDE, priority = 20, reviewedBy = "bob")
        val decision = PackResolver.select(listOf(a, b), "tang", 700, Dimension.EVENTS)
        assertTrue(decision is PackResolver.Decision.Reject)
    }

    @Test
    fun `高优先级覆盖包胜出`() {
        val base = manifest("detail", merge = MergeMode.OVERRIDE, priority = 20, reviewedBy = "alice")
        val errata = manifest("errata", kind = PackKind.ERRATA, merge = MergeMode.OVERRIDE, priority = 30, reviewedBy = "bob")
        val decision = PackResolver.select(listOf(base, errata), "tang", 700, Dimension.EVENTS)
        assertTrue(decision is PackResolver.Decision.Apply)
        assertEquals(listOf("errata"), (decision as PackResolver.Decision.Apply).winners.map { it.id })
    }

    @Test
    fun `多个 OVERLAY 可以同时生效`() {
        val a = manifest("a", priority = 20)
        val b = manifest("b", priority = 20)
        val decision = PackResolver.select(listOf(a, b), "tang", 700, Dimension.EVENTS)
        assertTrue(decision is PackResolver.Decision.Apply)
        assertEquals(2, (decision as PackResolver.Decision.Apply).winners.size)
    }

    @Test
    fun `没有包覆盖时给出明确原因`() {
        val decision = PackResolver.select(emptyList(), "tang", 700, Dimension.EVENTS)
        assertTrue(decision is PackResolver.Decision.Reject)
        assertTrue((decision as PackResolver.Decision.Reject).reason.isNotBlank())
    }
}
