package app.yuji.atlas.ui

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.data.AtlasRepository
import kotlin.test.Test
import kotlin.test.assertFalse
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
        assertFalse(state.listPaneCollapsed)
        assertFalse(state.explorePaneOpen)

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
}
