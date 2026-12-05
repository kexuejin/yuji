package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.SearchPanel
import kotlin.test.Test

/**
 * 批次 H14：搜索那条胶水的同屏端到端。
 *
 * H13 报告 §六.2 记着一条诚实边界：`UiSmokeTest` 验输入框能吃中文、`SearchOverlayTest`
 * 验浮层能画对，但中间「输入框 → onValueChange → searchAll → 浮层」从没被跑过。
 * 本文件把整块搜索（`SearchPanel`）挂起来，**真的往输入框里打字**，再断言浮层上的字。
 *
 * 为什么能这样做：这批把搜索块从 `MapScreenContent` 整段搬进 `SearchPanel`（渲染不变），
 * 于是它不再依赖整张地图与 15MB `atlas.json`——只剩一个轻量 repo。
 */
@OptIn(ExperimentalTestApi::class)
class SearchPanelTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s-403","caption":"战国","from":-403,"to":1948}],
          "lore": {
            "CITY_LORE": [{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}],
            "PLACE_GAZETTEER": [{"name":"长安","modern":"西安","aliases":[],"coord":[108.9,34.3]}]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply {
            val r = loadFromJsonText(json)
            check(r.isSuccess) { r.exceptionOrNull().toString() }
        }
    }

    @Test
    fun typingChineseReachesTheOverlayInOneScreen() = runComposeUiTest {
        val state = AppState(repo())
        setContent { MaterialTheme { Column { SearchPanel(state) } } }

        // 收拢态只有一枚胶囊；点开才出现输入框（首屏最显眼的控件不该是个空盒子）。
        onNodeWithText("搜索").performClick()
        // 真的打字，走的是 TextField.onValueChange → searchAll → SearchOverlay 这条链。
        onNodeWithText("搜地名/人物").performTextInput("长安")
        waitForIdle()

        onNodeWithText("长安（今 西安）").assertExists()
    }

    @Test
    fun clearingQueryDropsTheOverlay() = runComposeUiTest {
        val state = AppState(repo())
        setContent { MaterialTheme { Column { SearchPanel(state) } } }

        onNodeWithText("搜索").performClick()
        val field = onNodeWithText("搜地名/人物")
        field.performTextInput("长安")
        waitForIdle()
        onNodeWithText("长安（今 西安）").assertExists()

        // 点 × 收起：清空查询后浮层必须一起消失，否则会留下一张写着旧结果的纸。
        onNodeWithText("×").performClick()
        waitForIdle()
        onNodeWithText("长安（今 西安）").assertDoesNotExist()
        onNodeWithText("搜索").assertExists()
    }
}
