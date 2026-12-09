package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.model.LandmarkEvent
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 端到端：装包后事件读取真的变了，且只在该包 scope 内变。 */
class PackOverlayIntegrationTest {
    private fun manifest(dynasty: String) = PackManifest(
        id = "test-$dynasty",
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(
            dynasties = listOf(dynasty),
            from = 618,
            to = 907,
            dimensions = listOf(Dimension.EVENTS),
        ),
        license = "GPL-3.0",
        merge = MergeMode.OVERLAY,
    )

    private fun event(year: Int, dynasty: String) = LandmarkEvent(
        id = "own:test:$year",
        year = year,
        dynastyKey = dynasty,
        zh = "测试事件",
    )

    @Test
    fun installed_pack_events_are_visible_only_inside_scope() = runBlocking {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)
        val year = 755
        val base = repo.eventsForYear(year).map { it.id }

        repo.installPackEvents(listOf(PackEvents(manifest("唐"), listOf(event(year, "tang")))))
        val merged = repo.eventsForYear(year).map { it.id }
        assertEquals(base.size + 1, merged.size)
        assertTrue("own:test:$year" in merged)

        // 同一事件换个朝代声明就不该生效（755 年的快照是唐）
        repo.installPackEvents(listOf(PackEvents(manifest("明"), listOf(event(year, "ming")))))
        assertEquals(base, repo.eventsForYear(year).map { it.id })

        // 卸载后回到基线
        repo.installPackEvents(emptyList())
        assertEquals(base, repo.eventsForYear(year).map { it.id })
    }

    @Test
    fun pack_in_span_and_years_include_overlay() = runBlocking {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)
        repo.installPackEvents(listOf(PackEvents(manifest("唐"), listOf(event(755, "tang")))))
        assertTrue(repo.eventsInSpan(750, 760).any { it.id == "own:test:755" })
    }
}
