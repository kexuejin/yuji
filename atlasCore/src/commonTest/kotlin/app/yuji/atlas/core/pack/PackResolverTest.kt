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

    // ---- v0.3 新维度（RELATIONS/RESOURCES/WORLD_SYNC）冲突判定：正反都要有 ----

    @Test
    fun `新维度全域覆盖包同优先级被判冲突`() {
        // WORLD_SYNC 是全时段全朝代对照轨，空 dynasties 视为全域；同优先级两个覆盖包必须报冲突，
        // 否则运行期 select 随机胜出，用户看到哪份数据全凭装载顺序。
        val a = manifest(
            "ws-a", kind = PackKind.CONTENT, merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = emptyList(), dimensions = listOf(Dimension.WORLD_SYNC)),
            reviewedBy = "alice",
        )
        val b = manifest(
            "ws-b", kind = PackKind.CONTENT, merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = emptyList(), dimensions = listOf(Dimension.WORLD_SYNC)),
            reviewedBy = "bob",
        )
        val conflicts = PackResolver.conflicts(listOf(a, b))
        assertTrue(conflicts.isNotEmpty(), "全域 WORLD_SYNC 覆盖包冲突必须被报出")
        assertTrue("同优先级" in conflicts.single(), conflicts.single())
    }

    @Test
    fun `维度不同不误报冲突`() {
        val rel = manifest(
            "rel", kind = PackKind.CONTENT, merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.RELATIONS)),
            reviewedBy = "alice",
        )
        val res = manifest(
            "res", kind = PackKind.CONTENT, merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.RESOURCES)),
            reviewedBy = "bob",
        )
        assertTrue(PackResolver.conflicts(listOf(rel, res)).isEmpty(), "不同维度不应报冲突")
    }

    @Test
    fun `年份不重叠不误报冲突`() {
        val early = manifest(
            "early", merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = listOf("tang"), from = 618, to = 700, dimensions = listOf(Dimension.EVENTS)),
            reviewedBy = "alice",
        )
        val late = manifest(
            "late", merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = listOf("tang"), from = 701, to = 907, dimensions = listOf(Dimension.EVENTS)),
            reviewedBy = "bob",
        )
        assertTrue(PackResolver.conflicts(listOf(early, late)).isEmpty(), "年份不重叠不应报冲突")
    }

    @Test
    fun `RELATIONS 与 WORLD_SYNC 互不冲突且 OVERLAY 不报`() {
        val overlay = manifest("overlay", priority = 20, scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.WORLD_SYNC)))
        val rel = manifest(
            "rel", merge = MergeMode.OVERRIDE, priority = 20,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.RELATIONS)),
            reviewedBy = "alice",
        )
        assertTrue(PackResolver.conflicts(listOf(overlay, rel)).isEmpty(), "OVERLAY 不参与冲突且维度不同")
    }

    @Test
    fun `manifest id 含路径穿越或非法字符必须拒绝`() {
        assertTrue(PackResolver.validate(manifest("../evil")).any { "路径" in it || "id" in it })
        assertTrue(PackResolver.validate(manifest("foo/bar")).any { "路径" in it || "id" in it })
        assertTrue(PackResolver.validate(manifest(".hidden")).any { "路径" in it || "id" in it })
        assertTrue(PackResolver.validate(manifest("tang-shi")).isEmpty())
    }
}
