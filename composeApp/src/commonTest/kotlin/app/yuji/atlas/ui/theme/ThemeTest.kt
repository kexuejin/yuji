package app.yuji.atlas.ui.theme

import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThemeTest {

    @Test
    fun tokenHierarchyIsOrdered() {
        // 墨色四级的亮度必须单调：越淡越接近纸色。写反了界面就分不清主次。
        val ink = AtlasColors.Ink.luminance()
        val muted = AtlasColors.InkMuted.luminance()
        val faint = AtlasColors.InkFaint.luminance()
        assertTrue(ink < muted && muted < faint, "墨色层级必须递增：$ink < $muted < $faint")
        assertTrue(ink < AtlasColors.Paper.luminance(), "纸底必须比墨亮")
    }

    @Test
    fun emphasisColorsAreDistinct() {
        val emphasis = listOf(AtlasColors.Cinnabar, AtlasColors.Jade, AtlasColors.Gold)
        assertEquals(emphasis.size, emphasis.toSet().size, "强调色不得重复")
        // 水系必须与疆域绿区分，否则河流会溶进政权底色
        assertTrue(AtlasColors.Water != AtlasColors.Jade, "水系与疆域同色")
    }

    @Test
    fun multiTrackPaletteStaysWithinTokens() {
        val allowed = setOf(
            AtlasColors.Cinnabar, AtlasColors.Jade, AtlasColors.Gold,
            AtlasColors.Ink, AtlasColors.CinnabarSoft, AtlasColors.InkSoft,
        )
        assertTrue(allowed.containsAll(AtlasColors.MultiTrackPalette), "多轨色只能取自既有 token")
    }
}
