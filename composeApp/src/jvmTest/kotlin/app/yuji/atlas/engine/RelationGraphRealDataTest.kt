package app.yuji.atlas.engine

import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.NarrativeOverlay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelationGraphRealDataTest {

    private suspend fun loadedRealRepo(): AtlasRepository {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)
        val packs = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        val content = PackContent(repo.assets)
        val contentPacks = packs.packs.filter { it.kind == PackKind.CONTENT }
        repo.installPackEvents(
            contentPacks.map { app.yuji.atlas.core.pack.PackEvents(it, runCatching { content.events(it) }.getOrDefault(emptyList())) },
        )
        repo.installPackPersons(
            contentPacks.map { app.yuji.atlas.core.pack.PackPersons(it, runCatching { content.persons(it) }.getOrDefault(emptyList())) },
        )
        repo.narrative.installPackOverlays(
            contentPacks.map { pack ->
                NarrativeOverlay(
                    relations = runCatching { content.relations(pack) }.getOrDefault(emptyList()),
                    resources = runCatching { content.resources(pack) }.getOrDefault(emptyList()),
                    worldSync = runCatching { content.worldSync(pack) }.getOrDefault(emptyList()),
                    arcs = runCatching { content.arcs(pack) }.getOrDefault(emptyList()),
                    mergeMode = pack.merge,
                    priority = pack.priority,
                )
            },
        )
        return repo
    }

    private fun assertLayoutInsideBounds(model: RelationGraphModel, w: Float, h: Float) {
        val net = RelationGraphLayout.computeNetworkLayout(model, w, h)
        assertTrue(net.nodePositions.isNotEmpty())
        net.nodePositions.values.forEach { pt ->
            assertTrue(pt.x in 0f..w && pt.y in 0f..h, "节点越界: $pt in ($w,$h)")
        }
        net.edgeLabelPoints.values.forEach { pt ->
            assertTrue(pt.x in 0f..w && pt.y in 0f..h, "边胶囊越界: $pt in ($w,$h)")
        }
        val story = RelationGraphLayout.computeStorylineLayout(model, w, h)
        val hubYears = story.hubs.map { it.intersection.year }
        assertTrue(hubYears == hubYears.sorted(), "交汇轨年份未升序: $hubYears")
        assertTrue(story.tracks.isNotEmpty(), "交汇轨轨迹不能为空")
        story.tracks.forEach { tr ->
            tr.points.forEach { pt ->
                assertTrue(pt.x.isFinite() && pt.y.isFinite() && pt.x in 0f..w && pt.y in 0f..h, "轨迹点越界: $pt")
            }
        }
        story.hubs.forEach { hb ->
            assertTrue(hb.center.x.isFinite() && hb.center.y.isFinite() && hb.center.x in 0f..w && hb.center.y in 0f..h, "交汇站越界: $hb")
        }
        story.tickPositions.forEach { (_, x) ->
            assertTrue(x.isFinite() && x in 0f..w, "年份刻度越界: $x")
        }
    }

    @Test
    fun buildsAllFiveRealDataFocusViewsWithoutDanglingIds() = runTest {
        val repo = loadedRealRepo()

        // 1. 单人视角：卫青（含显式关系与锚定事件）
        val weiqing = RelationGraphBuilder.build(repo, GraphFocus.Person("weiqing"))
        assertFalse(weiqing.isEmpty)
        assertTrue(weiqing.nodes.any { it.label == "卫青" && it.isCore })
        assertTrue(weiqing.nodes.any { it.label == "霍去病" })
        assertTrue(weiqing.edges.any { !it.isDerived && it.eventId != null }, "显式关系应绑定真实事件")
        assertTrue(weiqing.summarySegments.any { it is RichSegment.EventLink })
        assertLayoutInsideBounds(weiqing, 360f, 300f)
        assertLayoutInsideBounds(weiqing, 760f, 340f)

        // 2. 单人视角（无显式关系，靠 base 事件共现自动派生）：秦始皇 / 刘秀等
        val liuxiu = RelationGraphBuilder.build(repo, GraphFocus.Person("qinshihuang"))
        assertTrue(liuxiu.nodes.isNotEmpty())
        if (liuxiu.edges.isNotEmpty()) {
            // 派生边由事件共现生成，必须锚定事件；扩展包里的显式关系边可以不锚事件
            // （RelationGraphView 对 eventId 为 null 的边已有降级处理），但不能悬空。
            assertTrue(liuxiu.edges.filter { it.isDerived }.all { it.eventId != null })
            liuxiu.edges.mapNotNull { it.eventId }.forEach { eid ->
                assertTrue(repo.findEventById(eid) != null, "图谱边引用了不存在的事件: $eid")
            }
            assertLayoutInsideBounds(liuxiu, 360f, 300f)
        }

        // 3. 多人视角：李白 × 杜甫 × 高适
        val trio = RelationGraphBuilder.build(repo, GraphFocus.Persons(listOf("libai", "dufu", "gaoshi")))
        assertFalse(trio.isEmpty)
        assertTrue(trio.nodes.count { it.isCore } == 3)
        assertTrue(trio.intersections.any { it.year == 744 || it.year == 760 })
        assertLayoutInsideBounds(trio, 360f, 300f)

        // 4. 事件视角：赤壁之战 (donghan:208)
        val chibi = RelationGraphBuilder.build(repo, GraphFocus.Event("donghan:208"))
        assertFalse(chibi.isEmpty)
        assertTrue(chibi.nodes.any { it.kind == GraphNodeKind.EVENT_HUB })
        assertTrue(chibi.nodes.any { it.label == "曹操" } || chibi.nodes.any { it.label == "周瑜" })
        assertLayoutInsideBounds(chibi, 360f, 300f)

        // 5. 城池视角：洛阳、长安
        val luoyang = RelationGraphBuilder.build(repo, GraphFocus.Place("洛阳"))
        assertFalse(luoyang.isEmpty)
        assertTrue(luoyang.nodes.any { it.kind == GraphNodeKind.PLACE_HUB && it.label == "洛阳" })
        assertTrue(luoyang.edges.any { it.isDerived })
        assertLayoutInsideBounds(luoyang, 360f, 300f)

        val changan = RelationGraphBuilder.build(repo, GraphFocus.Place("长安"))
        assertFalse(changan.isEmpty)
        assertLayoutInsideBounds(changan, 760f, 340f)

        // 6. 时代切片视角：盛唐 744 年
        val era = RelationGraphBuilder.build(repo, GraphFocus.Era("tang", 744))
        assertFalse(era.isEmpty)
        assertLayoutInsideBounds(era, 360f, 300f)

        // 7. 校验图谱中全部引用 eventId 真实存在
        val allGraphEdges = weiqing.edges + trio.edges + chibi.edges + luoyang.edges + era.edges
        allGraphEdges.mapNotNull { it.eventId }.forEach { eid ->
            assertTrue(repo.findEventById(eid) != null, "图谱边引用了不存在的事件: $eid")
        }
    }
}
