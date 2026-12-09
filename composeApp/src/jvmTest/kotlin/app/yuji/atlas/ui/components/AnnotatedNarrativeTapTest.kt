package app.yuji.atlas.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.engine.Mention
import app.yuji.atlas.engine.MentionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 正文「内容高亮点击」的 UI 门禁（真机截屏之外的确定性验证）。
 *
 * 背景：实机验证时「点正文实体」既可能什么都没发生、也可能穿透到下层地图，靠截图难以分辨
 * 是没命中还是没跳转。这里把渲染合成一个小 composable，直接点文本中心，断言回调拿到的是
 * 正确实体——不依赖 AppState、不依赖设备。
 */
@OptIn(ExperimentalTestApi::class)
class AnnotatedNarrativeTapTest {

    private fun clickableText(
        text: String,
        mentions: List<Mention>,
        onOpen: (Mention) -> Unit,
    ) = @androidx.compose.runtime.Composable {
        MaterialTheme {
            Box {
                MentionText(
                    text = text,
                    mentions = mentions,
                    focusKey = null,
                    modifier = Modifier.testTag("narrative"),
                    onOpen = onOpen,
                )
            }
        }
    }

    @Test
    fun tapping_the_only_mention_reports_it() = runComposeUiTest {
        val person = Mention(0, 2, MentionKind.PERSON, "liu_bang", "刘邦")
        var opened: Mention? = null
        setContent(clickableText("刘邦入关", listOf(person)) { opened = it })
        onNodeWithTag("narrative").performTouchInput { click(percentOffset(0.25f, 0.5f)) }
        waitForIdle()
        assertEquals(person, opened, "点正文左半边的「刘邦」应回调人物")
    }

    @Test
    fun tapping_a_gap_between_mentions_opens_nothing() = runComposeUiTest {
        // 「刘邦」+「，」+「入关」：标点不属于任何实体
        val person = Mention(0, 2, MentionKind.PERSON, "liu_bang", "刘邦")
        var opened: Mention? = null
        setContent(clickableText("刘邦，入关", listOf(person)) { opened = it })
        onNodeWithTag("narrative").performTouchInput { click(percentOffset(0.5f, 0.5f)) }
        waitForIdle()
        assertNull(opened, "点标点/空白不应打开任何档案")
    }

    @Test
    fun mention_at_offset_is_half_open_and_boundary_aware() {
        val person = Mention(0, 2, MentionKind.PERSON, "liu_bang", "刘邦")
        val city = Mention(3, 5, MentionKind.CITY, "长安", "长安")
        val mentions = listOf(person, city)
        assertEquals(person, mentionAt(mentions, 0))
        assertEquals(person, mentionAt(mentions, 1), "区间右端 -1 仍属于该实体")
        assertNull(mentionAt(mentions, 2), "半开区间：右端不属于该实体")
        assertEquals(city, mentionAt(mentions, 3))
        assertNull(mentionAt(mentions, 999), "越界下标返回 null")
        assertNull(mentionAt(emptyList(), 0))
    }
}
