package app.yuji.atlas.data

import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.map.RegionLayer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeometryPackTest {

    @Test
    fun loadsTangDaoAndReplacesOnlyTangRegionLayer() = runTest {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)

        val loadResult = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        val geoPacks = loadResult.packs.filter { it.kind == PackKind.GEOMETRY }
        assertTrue(geoPacks.any { it.id == "tang-dao" }, "应包含 tang-dao 几何包")

        val content = PackContent(repo.assets)
        val installed = geoPacks.map { it to content.geometry(it) }
        repo.installPackGeometries(installed)

        // 1. 唐代贞观快照（s_tang_a1: 630..634，应命中 627..732 贞观十道切片）
        val zhenguanSnap = repo.loadSnapshot("s_tang_a1").getOrThrow()
        val zgRegions = RegionLayer.regions(zhenguanSnap)
        assertEquals(10, zgRegions.size, "贞观十道应恰好有 10 个政区面")
        assertTrue(zgRegions.all { it.properties.kind == "own" }, "应全部来自自绘几何包")
        val zgTitles = zgRegions.mapNotNull { it.properties.title }.toSet()
        assertTrue("关内道" in zgTitles)
        assertTrue("山南道" in zgTitles)
        assertTrue("江南道" in zgTitles)

        // 2. 唐代开元快照（s_tang_a5: 738..754，应命中 733..755 开元十五道切片）
        val tangSnap = repo.loadSnapshot("s_tang_a5").getOrThrow()
        val regions = RegionLayer.regions(tangSnap)
        assertEquals(15, regions.size, "开元十五道应恰好有 15 个政区面")
        assertTrue(regions.all { it.properties.kind == "own" }, "应全部来自自绘几何包")
        val titles = regions.mapNotNull { it.properties.title }.toSet()
        assertTrue("京畿道" in titles)
        assertTrue("都畿道" in titles)
        assertTrue("山南东道" in titles)
        assertTrue("黔中道" in titles)

        // 缩放到 2.5× 时，15 道均应进入可标注集合
        val captioned = RegionLayer.captioned(tangSnap, 2.5f)
        assertEquals(15, captioned.size)

        // 政权疆域面未受污染
        val polities = RegionLayer.polities(tangSnap)
        assertTrue(polities.isNotEmpty())
        assertFalse(polities.any { it.properties.title == "关内道" })

        // 卸载几何包后应恢复 base 的 13 道政区层（不再含 tang-dao 自绘面）
        repo.installPackGeometries(emptyList())
        val restored = repo.loadSnapshot("s_tang_a5").getOrThrow()
        val restoredRegions = RegionLayer.regions(restored)
        assertEquals(13, restoredRegions.size)
        assertTrue(restoredRegions.none { it.properties.kind == "own" })
        assertFalse(restoredRegions.any { it.properties.title == "京畿道" })
    }

    @Test
    fun doesNotAffectNonTangSnapshots() = runTest {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)
        val loadResult = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        val content = PackContent(repo.assets)
        val geoPacks = loadResult.packs.filter { it.kind == PackKind.GEOMETRY }
        repo.installPackGeometries(geoPacks.map { it to content.geometry(it) })

        val nonTangMeta = repo.snapshots().first { !it.name.startsWith("s_tang") }
        val nonTangSnap = repo.loadSnapshot(nonTangMeta.name).getOrThrow()
        assertTrue(RegionLayer.regions(nonTangSnap).none { it.properties.kind == "own" })
    }
}
