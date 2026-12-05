package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.TimelineEngine
import app.yuji.atlas.ui.components.ChronicleBand
import app.yuji.atlas.ui.components.ChronicleData
import app.yuji.atlas.ui.components.TimelineWindow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 批次 H16：书脊点击 = 进入该朝时间窗。
 *
 * 这是 H15 之后**唯一「一根手指就能缩放」**的入口（捏合要两只手，双击只能就地 2×），
 * 而它挂在一块 Canvas 上——行高只有 9–257px，没有子节点、没有单独的可点区域，
 * uiautomator 点不到，golden 也只能靠固定坐标（不同密度就飘）。
 * 所以它必须由 Compose 测试来验：真的发一次点击，看窗口有没有变成那一朝。
 *
 * 原先覆盖这件事的 golden（android-map-phone-zoom-qin）用「朝代」下拉作入口，
 * H15 把下拉删掉之后它就没法准备了；改由本文件承担「点了真的进得去」，
 * 视觉（选中染色、改写后年份标签）仍由 android-timeline-sheet-phone 与
 * android-map-phone 两张基准覆盖。
 */
@OptIn(ExperimentalTestApi::class)
class ChronicleBandTapTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s-403","caption":"战国","from":-403,"to":1948}],
          "lore": {"CITY_LORE":[{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}]}
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    /** 某朝在书脊上的纵向中点比例：段高按年数加权，与绘制口径一致。 */
    private fun centerFraction(index: Int): Float {
        val dynasties = ChronicleData.dynasties
        val before = dynasties.take(index).sumOf { it.years }
        val mid = before + dynasties[index].years / 2f
        return mid / dynasties.sumOf { it.years }.toFloat()
    }

    @Test
    fun tappingDynastyOnTheBandEntersItsWindow() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        setContent {
            MaterialTheme {
                ChronicleBand(
                    timeline = TimelineEngine(state.repo),
                    yearRange = global,
                    viewRange = state.timelineRange,
                    modifier = Modifier.height(800.dp),
                    onDynastyPick = { state.enterDynastySlot(it) },
                )
            }
        }
        assertEquals(global, state.timelineRange, "起始应是全域")

        val qin = ChronicleData.dynasties.indexOfFirst { it.name == "秦" }
        onNodeWithContentDescription("编年带", substring = true).performTouchInput {
            click(androidx.compose.ui.geometry.Offset(centerX, height * centerFraction(qin)))
        }
        waitForIdle()

        assertEquals(
            TimelineWindow.slotOf(qin, global), state.timelineRange,
            "点秦应把窗口设成秦那一段（${-225}..${-111}），实际 ${state.timelineRange}",
        )
    }

    @Test
    fun tappingTheSameDynastyAgainGoesBackToFullRange() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        setContent {
            MaterialTheme {
                ChronicleBand(
                    timeline = TimelineEngine(state.repo),
                    yearRange = global,
                    viewRange = state.timelineRange,
                    modifier = Modifier.height(800.dp),
                    onDynastyPick = { state.enterDynastySlot(it) },
                )
            }
        }
        val han = ChronicleData.dynasties.indexOfFirst { it.name == "汉" }
        val at = centerFraction(han)
        val node = onNodeWithContentDescription("编年带", substring = true)

        node.performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, height * at)) }
        waitForIdle()
        assertEquals(TimelineWindow.slotOf(han, global), state.timelineRange, "第一次点应进汉")

        node.performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, height * at)) }
        waitForIdle()
        assertEquals(global, state.timelineRange, "再点同一朝应回全域")
    }
}
