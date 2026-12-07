package app.yuji.atlas.ui

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.core.ai.Citation
import app.yuji.atlas.core.ai.CitationKind
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.tabletSheetTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TabletWorkbenchTest {

    private fun emptyState(): AppState {
        val emptyAssets = object : AssetSource {
            override val id = "test-empty"
            override suspend fun read(path: String): ByteArray? = null
            override suspend fun list(prefix: String): List<String> = emptyList()
        }
        return AppState(AtlasRepository(assets = emptyAssets))
    }

    @Test
    fun opening_explore_pane_collapses_left_list_and_vice_versa() {
        val state = emptyState()
        // 原型平板首屏：工作台展开、左列表收起
        assertTrue(state.listPaneCollapsed)
        assertTrue(state.explorePaneOpen)

        // 打开右侧探索工作台 → 自动折叠左列表，保证地图视口不被挤成竖缝
        state.toggleExplorePane(true)
        assertTrue(state.explorePaneOpen)
        assertTrue(state.listPaneCollapsed)

        // 重新展开左列表 → 自动收起右侧探索工作台
        state.toggleListPane(false)
        assertFalse(state.listPaneCollapsed)
        assertFalse(state.explorePaneOpen)
    }

    @Test
    fun pack_enable_disable_toggle_updates_disabled_set() {
        val state = emptyState()
        state.togglePackEnabled("tang-detail", enabled = false)
        assertTrue("tang-detail" in state.disabledPackIds)
        state.togglePackEnabled("tang-detail", enabled = true)
        assertFalse("tang-detail" in state.disabledPackIds)
    }

    // ---------- review 补测：此前只覆盖「初值 + 一次 toggle」 ----------

    @Test
    fun opening_explore_while_list_open_collapses_list() {
        val state = emptyState()
        state.toggleListPane(false)
        assertFalse(state.listPaneCollapsed)

        // 反方向：左列表开着时打开工作台，左列表必须自动折叠。
        // 删掉 toggleExplorePane 里的 `if (open) listPaneCollapsed = true` 这条会红。
        state.toggleExplorePane(true)
        assertTrue(state.listPaneCollapsed)
        assertTrue(state.explorePaneOpen)
    }

    @Test
    fun closing_explore_does_not_change_list() {
        val state = emptyState()
        state.toggleListPane(false)
        state.toggleExplorePane(false)
        assertFalse(state.listPaneCollapsed)
        assertFalse(state.explorePaneOpen)
    }

    @Test
    fun open_explore_tab_selects_tab_and_opens_pane() {
        val state = emptyState()
        state.toggleExplorePane(false)
        state.openExploreTab(AppState.ExploreTab.Guide)
        assertEquals(AppState.ExploreTab.Guide, state.exploreTab)
        assertTrue(state.explorePaneOpen)
        assertTrue(state.listPaneCollapsed)
    }

    @Test
    fun ai_conversation_survives_host_switch_and_cancel_keeps_draft() {
        val state = emptyState()
        // 同一个端点下，离开再回来的宿主拿到的必须是同一段会话（review P1）。
        val first = state.aiGuide.sessionFor(state)
        val second = state.aiGuide.sessionFor(state)
        assertSame(first, second)

        state.aiGuide.input = "草稿"
        state.aiGuide.loading = true
        state.aiGuide.cancel()
        assertFalse(state.aiGuide.loading)
        assertEquals("草稿", state.aiGuide.input)
    }

    @Test
    fun tablet_citation_jump_returns_to_ai_conversation_on_back() {
        val state = emptyState()
        state.wideLayout = true
        val aiSheet = Sheet.AiGuide(GuideContext(year = 200), "讲讲这一年")
        state.openDetail(aiSheet)

        state.jumpToCitation(Citation(CitationKind.CITY, "changan", "长安"))
        assertEquals(Sheet.City("changan"), state.sheet)

        // 平板右栏是替换栈：没有锚点时这一下会清空右栏，回不到对话。
        assertTrue(state.systemBack())
        assertEquals(aiSheet, state.sheet)
    }

    @Test
    fun tablet_back_closes_timeline_sheet_without_leaving_screen() {
        val state = emptyState()
        state.wideLayout = true
        state.openSheet(Sheet.Timeline)
        assertTrue(state.handlesSystemBack())
        assertTrue(state.systemBack())
        assertEquals(Sheet.None, state.sheet)
        assertEquals(AtlasScreen.Chronicle, state.screen)
    }

    @Test
    fun tablet_detail_stack_replaces_instead_of_pushing() {
        val state = emptyState()
        state.wideLayout = true
        state.openDetail(Sheet.City("长安"))
        state.openDetail(Sheet.Event("e1"))
        state.closeSheet()
        assertEquals(Sheet.None, state.sheet)
    }

    @Test
    fun bare_map_back_exits_bare_map_first() {
        val state = emptyState()
        state.toggleBareMap()
        assertTrue(state.handlesSystemBack())
        assertTrue(state.systemBack())
        assertFalse(state.bareMap)
    }

    @Test
    fun tablet_sheet_host_covers_list_sheets_and_ignores_details() {
        // 宿主漏挂一个 sheet 就是「平板点了没反应」，这里逐个钉住。
        assertEquals("时间轴", tabletSheetTitle(Sheet.Timeline))
        assertEquals("同期世界 · 对照", tabletSheetTitle(Sheet.World))
        assertEquals("大事总览", tabletSheetTitle(Sheet.Events))
        assertEquals("城市", tabletSheetTitle(Sheet.Cities))
        assertEquals("关隘", tabletSheetTitle(Sheet.Passes))
        assertEquals("地标", tabletSheetTitle(Sheet.MarkerList))
        assertEquals("政权档案", tabletSheetTitle(Sheet.Polity("shu_state")))
        assertNull(tabletSheetTitle(Sheet.City("长安")))
        assertNull(tabletSheetTitle(Sheet.AiGuide(GuideContext())))
    }
}
