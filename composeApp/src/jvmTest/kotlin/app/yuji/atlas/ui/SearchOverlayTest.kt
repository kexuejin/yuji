package app.yuji.atlas.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.SearchOverlay
import kotlin.test.Test

/**
 * 批次 H13：中文查询 → 结果浮层的渲染链路。
 *
 * H12 把「长安 → 西安」做进了 `PlaceNames`，但**只有单测**：真机上 `adb shell input text`
 * 输不了中文，那条路从没被一条带中文的断言走过。这里把 `SearchOverlay` 提成 internal，
 * 用真实 repo 的 `searchAll("长安")` 驱动它，断言浮层上写的是「长安（今 西安）」。
 *
 * 注意边界：输入框本身（接受中文）由 `UiSmokeTest.textFieldAcceptsChineseInput` 验，
 * 浮层由本文件验；两者不是同一屏的端到端（那需要整张地图 + 15MB 数据）。
 */
@OptIn(ExperimentalTestApi::class)
class SearchOverlayTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s-403","caption":"战国","from":-403,"to":1948}],
          "lore": {
            "CITY_LORE": [{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}],
            "PLACE_GAZETTEER": [{"name":"长安","modern":"西安","aliases":[],"coord":[108.9,34.3]}],
            "PLACE_LANDMARK_EVENTS": [
              {"id":"ev-755-1","year":755,"zh":"安禄山于范阳起兵南下，安史之乱爆发","site":"范阳（北京）","dynastyKey":"tang"}
            ]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply {
            val r = loadFromJsonText(json)
            check(r.isSuccess) { r.exceptionOrNull().toString() }
        }
    }

    @Test
    fun chineseQueryShowsModernName() = runComposeUiTest {
        val state = AppState(repo())
        val results = state.repo.searchAll("长安")
        setContent { MaterialTheme { SearchOverlay(state, results) {} } }
        // 标题写「长安（今 西安）」：古名进去、今名出来，读者才知道自己搜到了哪儿。
        onNodeWithText("长安（今 西安）").assertExists()
    }

    @Test
    fun unknownNameSaysNotFound() = runComposeUiTest {
        val state = AppState(repo())
        val results = state.repo.searchAll("广寒宫")
        setContent { MaterialTheme { SearchOverlay(state, results) {} } }
        onNodeWithText("未找到「广寒宫」").assertExists()
    }

    @Test
    fun yearQueryLandsInEventsGroup() = runComposeUiTest {
        val state = AppState(repo())
        val results = state.repo.searchAll("755")
        setContent { MaterialTheme { SearchOverlay(state, results) {} } }
        onNodeWithText("大事").assertExists()
    }
}
