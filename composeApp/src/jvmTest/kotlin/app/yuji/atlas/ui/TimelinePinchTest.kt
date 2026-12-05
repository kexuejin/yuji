package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.components.TimelineWindow
import app.yuji.atlas.ui.screens.MapScrubber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 批次 H13：滑轨捏合的真手势验证。
 *
 * H11 交付了捏合，但 adb 注入不了双指（`input` 只有 tap/swipe/motionevent 单指，
 * `sendevent` 被 selinux 拦），所以那条路只有算术单测、从没被真实双指输入验过。
 * 这里用 Compose 测试的 `pinch` 真发双指事件，第一次把它验穿——并当场抓到一个真 bug：
 * 松手（up）事件不会送到 `awaitEachGesture` 的循环里，写在循环之后的吸附收尾永远不执行。
 */
@OptIn(ExperimentalTestApi::class)
class TimelinePinchTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s-403","caption":"战国","from":-403,"to":1948}],
          "lore": {"CITY_LORE":[{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}]}
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    @Test
    fun pinchInNarrowsWindowAndKeepsExactlyWhatYouPinched() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) { MapScrubber(state) }
            }
        }
        val before = state.timelineRange
        assertEquals(global, before, "起始应是全域")

        onNodeWithContentDescription("年份滑轨").performTouchInput {
            // 两指从中心向左右外扩 = 放大内容 = 窗口收窄
            pinch(start0 = center, end0 = centerLeft, start1 = center, end1 = centerRight)
        }
        waitForIdle()

        val after = state.timelineRange
        assertTrue(after.last - after.first < before.last - before.first,
            "捏合没有收窄窗口：$before -> $after")
        // 批次H15 真机改口径：松手**不吸附**。用户原话「能缩放，但松手后跳的范围不对」——
        // 吸到朝代锚点等于把手指捏出来的那段改成别的段。所以这里断言的是
        // 「窗口就是捏出来的跨度」，两缘落在锚点与否都不影响。
        // （这条同时是 finally bug 的探针：修复前 after 恒等于 before，跨度根本没变。）
        val anchors = TimelineWindow.anchors(global)
        val bothOnAnchors = after.first in anchors && after.last in anchors
        assertTrue(!bothOnAnchors || after.first - global.first <= 60,
            "捏合结果仍然被整段吸到朝代锚点上：$after（H15 之后不该再吸附）")
        assertTrue(after.first >= global.first && after.last <= global.last, "越界：$after")
    }

    @Test
    fun pinchOutCannotExceedFullRange() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        state.setTimelineRange(-225, -111) // 先缩到秦
        assertEquals(-225..-111, state.timelineRange)
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) { MapScrubber(state) }
            }
        }
        // 两指从两端向中心收 = 缩小内容 = 窗口放大
        onNodeWithContentDescription("年份滑轨").performTouchInput {
            pinch(start0 = centerLeft, end0 = center, start1 = centerRight, end1 = center)
        }
        waitForIdle()
        val after = state.timelineRange
        assertTrue(after.last - after.first >= -111 - -225, "放大后窗口反而变小：$after")
        assertTrue(after.first >= global.first && after.last <= global.last, "放大越界：$after")
    }

    @Test
    fun doubleTapZoomsInAndNarrowestDoubleTapResets() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) { MapScrubber(state) }
            }
        }
        // 批次H15：双击改成「就地放大 2×」（单指也能缩放，不依赖双指捏合——
        // 真机上「捏不动」是用户实测的第一条抱怨）。缩到最窄再双击才复位。
        onNodeWithContentDescription("年份滑轨").performTouchInput { doubleClick(center) }
        waitForIdle()
        val once = state.timelineRange
        assertTrue(once.last - once.first < (global.last - global.first) / 2 + 60, "双击后窗口是 $once，没放大")

        state.setTimelineRange(950, 970) // 20 年 = 最窄
        onNodeWithContentDescription("年份滑轨").performTouchInput { doubleClick(center) }
        waitForIdle()
        assertEquals(global, state.timelineRange, "最窄窗口下双击应复位到全域")
    }

    /**
     * 批次 H14：捏合的「力度」真的被用上了，而不只是「动了」。
     *
     * H13 只断言了「跨度变小了」。那只挡得住「捏合完全没用」，挡不住「不管怎么捏
     * 都缩同样多」——后者在真机上表现为「捏一点点就跳到最窄」，一样是坏手感。
     * 这里用两种不同的手指张幅（起始间距 100 / 80，终点间距 200 / 320，
     * 即 zoom≈2.0 与 ≈4.0）各捏一次，断言**张开得多的那次窗口更窄**。
     *
     * 为什么不钉住精确比例：松手后两缘会吸附到朝代锚点，落点由锚点决定而不是
     * 由手指决定（`TimelineWindow.zoom` 的算式已有 14 条纯逻辑单测钉住）。
     * 这一条钉的是「张幅 → 收窄量」这个单调关系，也就是手感里能被量化的那一半。
     */
    @Test
    fun widerPinchNarrowsMoreThanNarrowPinch() = runComposeUiTest {
        val state = AppState(repo())
        val global = state.repo.yearRange()
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth()) { MapScrubber(state) }
            }
        }
        val node = onNodeWithContentDescription("年份滑轨")

        // 第一次：起始间距 100 → 终点间距 200（zoom ≈ 2）
        node.performTouchInput {
            pinch(
                start0 = center + Offset(-50f, 0f), end0 = center + Offset(-100f, 0f),
                start1 = center + Offset(50f, 0f), end1 = center + Offset(100f, 0f),
            )
        }
        waitForIdle()
        val gentle = state.timelineRange
        val gentleSpan = gentle.last - gentle.first

        // 复位到全域再来一次，换更大的张幅：80 → 320（zoom ≈ 4）
        state.resetTimelineRange()
        waitForIdle()
        assertEquals(global, state.timelineRange, "复位后应回到全域")
        node.performTouchInput {
            pinch(
                start0 = center + Offset(-40f, 0f), end0 = center + Offset(-160f, 0f),
                start1 = center + Offset(40f, 0f), end1 = center + Offset(160f, 0f),
            )
        }
        waitForIdle()
        val hard = state.timelineRange
        val hardSpan = hard.last - hard.first

        assertTrue(gentleSpan < global.last - global.first, "轻捏没有收窄：$gentle")
        assertTrue(hardSpan < gentleSpan,
            "张开得更多却没有更窄（手感：捏一点点就到底）——轻 $gentle vs 重 $hard")
    }
}
