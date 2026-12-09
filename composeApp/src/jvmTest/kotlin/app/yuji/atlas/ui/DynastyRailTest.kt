package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.MapScrubber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * v0.4 朝代编年尺与国祚快选测试（原 H16 横带升级）：
 * 十四朝（含极短的秦 15 年、五代 53 年）在「国祚快选」弹窗里均可直达，
 * 点选后时间轴聚焦至该朝区间，点缩放胶囊「跨度年」可一键退回全域。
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

    private fun androidx.compose.ui.test.ComposeUiTest.openDynastyPicker() {
        onNode(hasText("▾", substring = true)).performClick()
        waitForIdle()
    }

    @Test
    fun everyDynastyIsTappableIncludingTheOnesWithoutRoomForAGlyph() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        openDynastyPicker()
        // 秦只有 15 年，在比例带上极窄；国祚快选弹窗里十四朝均独立成卡可直达
        listOf("战国", "秦", "汉", "三国", "晋", "南北朝", "隋", "唐", "五代", "宋", "元", "明", "清", "民国")
            .forEach {
                onNode(hasText("$it  ", substring = true)).performScrollTo().assertExists()
            }
    }

    @Test
    fun tappingShortDynastyEntersItsWindow() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        openDynastyPicker()
        onNode(hasText("秦  ", substring = true)).performScrollTo().performClick()
        waitForIdle()
        assertEquals(-221..-203, state.timelineRange, "点秦应把视窗设成秦那一段")
        assertNotEquals(state.repo.yearRange(), state.timelineRange)
    }

    @Test
    fun tappingSpanPillAfterFocusingDynastyGoesBackToFullRange() = runComposeUiTest {
        val state = AppState(repo())
        content(state)
        openDynastyPicker()
        onNode(hasText("五代  ", substring = true)).performScrollTo().performClick()
        waitForIdle()
        assertEquals(907..959, state.timelineRange)
        onNodeWithText("52年").performClick()
        waitForIdle()
        assertEquals(state.repo.yearRange(), state.timelineRange, "点视窗跨度胶囊应退回全域")
    }
}
