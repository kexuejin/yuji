package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.MapScrubber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * 批次H16：横屏的朝代横带。
 *
 * 横屏没有书脊（365dp 高、十四朝里最短的秦只剩 1px），缩放入口只剩捏合与双击——
 * 捏合还是脚本验不了的手势。横带把「点一朝进那一朝」补回横屏，这里钉住两件事：
 * 十四朝都在（含没有字的窄朝），点下去窗口真的变成那一朝。
 */
@OptIn(ExperimentalTestApi::class)
class DynastyRailTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s-403","caption":"战国","from":-403,"to":1948}],
          "lore": {"CITY_LORE":[{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}]}
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.content(state: AppState) {
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) { MapScrubber(state, showDynastyRail = true) }
            }
        }
    }

    @Test
    fun everyDynastyIsTappableIncludingTheOnesWithoutRoomForAGlyph() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        // 秦只有 15 年，在竖带上是 9px、连字都放不下；横带里它和一朝一样宽
        listOf("战国", "秦", "汉", "三国", "晋", "南北朝", "隋", "唐", "五代", "宋", "元", "明", "清", "民国")
            .forEach { onNodeWithContentDescription("进入$it").assertExists() }
    }

    @Test
    fun tappingShortDynastyEntersItsWindow() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        onNodeWithContentDescription("进入秦").performClick()
        waitForIdle()
        assertEquals(-225..-111, state.timelineRange, "点秦应把视窗设成秦那一段")
        assertNotEquals(state.repo.yearRange(), state.timelineRange)
    }

    @Test
    fun tappingTheSameDynastyAgainGoesBackToFullRange() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        onNodeWithContentDescription("进入五代").performClick()
        waitForIdle()
        assertEquals(955..975, state.timelineRange)
        onNodeWithContentDescription("进入五代").performClick()
        waitForIdle()
        assertEquals(state.repo.yearRange(), state.timelineRange, "再点一次同一朝回全域")
    }
}
