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
        val store = NarrativeStore()
        val han = store.worldSyncForYear(-119)
        assertTrue(han.any { it.id == "ws_119bce" })

        val qing = store.worldSyncForYear(1776)
        assertTrue(qing.any { it.id == "ws_1776" })

        // 空区间超过 ±50 年应返回空列表（隐藏胶囊，不展示空壳）
        val farPast = store.worldSyncForYear(-600)
        assertTrue(farPast.isEmpty())
    }

    @Test
    fun relation_graph_returns_edges_and_caps_unique_nodes_at_8() {
        val store = NarrativeStore()
        val weiqing = store.relationsForPerson("weiqing", "卫青", maxNodes = 8)
        assertTrue(weiqing.size >= 4)
        val uniqueNodes = weiqing.flatMap { listOf(it.fromKey, it.toKey) }.toSet()
        assertTrue(uniqueNodes.size <= 8)
        assertTrue("huoqubing" in uniqueNodes)
    }

    @Test
    fun dynasty_arcs_and_resources_are_available_offline() {
        val store = NarrativeStore()
        assertEquals(4, store.arcForPolity("xihan", "西汉").size)
        assertEquals(4, store.arcForPolity("tang", "唐").size)
        assertTrue(store.resourcesFor(dynastyKey = "xihan").isNotEmpty())
        assertTrue(store.resourcesFor(personKey = "libai").isNotEmpty())
    }

    @Test
    fun errata_overlay_is_merged_last_even_with_lower_priority() {
        val store = NarrativeStore()
        val content = NarrativeOverlay(
            themes = listOf(app.yuji.atlas.model.PackTheme(id = "theme-1", titleZh = "内容层")),
            mergeMode = MergeMode.OVERRIDE,
            priority = 20,
        )
        val errata = NarrativeOverlay(
            themes = listOf(app.yuji.atlas.model.PackTheme(id = "theme-1", titleZh = "纠错层")),
            mergeMode = MergeMode.OVERRIDE,
            priority = 10,
            errata = true,
        )
        store.installPackOverlays(listOf(content, errata))
        assertEquals("纠错层", store.themes().single { it.id == "theme-1" }.titleZh)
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
    fun pack_arcs_replace_seed_storyline_instead_of_stacking() {
        val store = NarrativeStore()
        // 真实回归：6 个内置朝代（qin/xihan/tang/beisong/ming/qing）本来就有 seed 脉络，
        // 详包再给 4 段，按 id 叠加会变成 8 段（兴起/鼎盛各两份）。包应整体替换。
        val baseline = store.arcForPolity("qin").size
        assertTrue(baseline >= 4, "内置秦脉络应有 seed")
        val packArcs = app.yuji.atlas.model.ArcStageKind.entries.mapIndexed { i, kind ->
            app.yuji.atlas.model.PackArcEntry(
                id = "own_qin_arc_${kind.name.lowercase()}",
                dynastyKey = "qin",
                stage = kind,
                fromYear = -356 + i * 30,
                toYear = -326 + i * 30,
                titleZh = "包内第 $i 段",
            )
        }
        store.installPackOverlays(listOf(NarrativeOverlay(arcs = packArcs)))
        val stages = store.arcForPolity("qin")
        assertEquals(4, stages.size, "包内脉络应替换 seed，而不是与其叠加")
        assertTrue(stages.all { it.titleZh.startsWith("包内第") }, "应显示包内脉络")
        store.clearPackOverlays()
        assertEquals(baseline, store.arcForPolity("qin").size)
    }

    @Test
    fun pack_overlays_dynamically_extend_and_cleanly_revert_narrative_index() {
        val store = NarrativeStore()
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
        store.installPackOverlays(listOf(extra))
        assertTrue(store.relationsForPerson("sushi", "苏轼").any { it.id == "rel_pack_demo" })
        assertTrue(store.worldSyncForYear(-590).any { it.id == "ws_pack_demo" })
        assertTrue(store.arcForPolity("sui", "隋").any { it.titleZh.contains("平陈") })
        assertTrue(store.guideHintsFor("sui").any { it.contains("大运河") })
        store.clearPackOverlays()
        assertTrue(store.worldSyncForYear(-590).isEmpty())
        assertTrue(store.guideHintsFor("sui").isEmpty())
    }
}
