package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackResolver
import app.yuji.atlas.core.pack.PackScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NarrativeIndexTest {

    @Test
    fun world_sync_matches_bce_range_and_widens_from_25_to_50_years() {
        val han = NarrativeIndex.worldSyncForYear(-119)
        assertTrue(han.any { it.id == "ws_119bce" })

        val qing = NarrativeIndex.worldSyncForYear(1776)
        assertTrue(qing.any { it.id == "ws_1776" })

        // 空区间超过 ±50 年应返回空列表（隐藏胶囊，不展示空壳）
        val farPast = NarrativeIndex.worldSyncForYear(-600)
        assertTrue(farPast.isEmpty())
    }

    @Test
    fun relation_graph_returns_edges_and_caps_unique_nodes_at_8() {
        val weiqing = NarrativeIndex.relationsForPerson("weiqing", "卫青", maxNodes = 8)
        assertTrue(weiqing.size >= 4)
        val uniqueNodes = weiqing.flatMap { listOf(it.fromKey, it.toKey) }.toSet()
        assertTrue(uniqueNodes.size <= 8)
        assertTrue("huoqubing" in uniqueNodes)
    }

    @Test
    fun dynasty_arcs_and_resources_are_available_offline() {
        assertEquals(4, NarrativeIndex.arcForPolity("xihan", "西汉").size)
        assertEquals(4, NarrativeIndex.arcForPolity("tang", "唐").size)
        assertTrue(NarrativeIndex.resourcesFor(dynastyKey = "xihan").isNotEmpty())
        assertTrue(NarrativeIndex.resourcesFor(personKey = "libai").isNotEmpty())
    }

    @Test
    fun pack_resolver_detects_global_world_sync_conflict() {
        val a = PackManifest(
            id = "world-a",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dynasties = emptyList(), dimensions = listOf(Dimension.WORLD_SYNC)),
            license = "GPL-3.0",
            priority = 20,
            merge = MergeMode.OVERRIDE,
            reviewedBy = "author",
        )
        val b = a.copy(id = "world-b")
        val conflicts = PackResolver.conflicts(listOf(a, b))
        assertTrue(conflicts.isNotEmpty(), "全域同优先级 WORLD_SYNC 覆盖包必须报冲突")
    }

    @Test
    fun pack_overlays_dynamically_extend_and_cleanly_revert_narrative_index() {
        try {
            val extra = NarrativeOverlay(
                relations = listOf(
                    app.yuji.atlas.model.PersonRelation(
                        id = "rel_pack_demo",
                        fromKey = "sushi",
                        fromZh = "苏轼",
                        toKey = "suzhe",
                        toZh = "苏辙",
                        type = app.yuji.atlas.model.RelationType.KIN,
                        labelZh = "兄弟",
                    ),
                ),
                worldSync = listOf(
                    app.yuji.atlas.model.WorldSyncEvent(
                        id = "ws_pack_demo",
                        fromYear = -590,
                        region = app.yuji.atlas.model.WorldRegion.MIDDLE_EAST,
                        titleZh = "扩展包测试世界事件",
                    ),
                ),
                arcs = listOf(
                    app.yuji.atlas.model.PackArcEntry(
                        id = "arc_sui_rise",
                        dynastyKey = "sui",
                        stage = app.yuji.atlas.model.ArcStageKind.RISE,
                        fromYear = 581,
                        toYear = 589,
                        titleZh = "杨坚建隋与平陈统一",
                    ),
                ),
                guideHints = mapOf("sui" to listOf("重点结合大运河与科举制讲隋唐承接")),
            )
            NarrativeIndex.installPackOverlays(listOf(extra))
            assertTrue(NarrativeIndex.relationsForPerson("sushi", "苏轼").any { it.id == "rel_pack_demo" })
            assertTrue(NarrativeIndex.worldSyncForYear(-590).any { it.id == "ws_pack_demo" })
            assertTrue(NarrativeIndex.arcForPolity("sui", "隋").any { it.titleZh.contains("平陈") })
            assertTrue(NarrativeIndex.guideHintsFor("sui").any { it.contains("大运河") })
        } finally {
            NarrativeIndex.clearPackOverlays()
        }
        assertTrue(NarrativeIndex.worldSyncForYear(-590).isEmpty())
        assertTrue(NarrativeIndex.guideHintsFor("sui").isEmpty())
    }
}
