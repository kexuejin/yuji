package app.yuji.atlas.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

class ThemeContrastTest {

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun lightSchemeTokensMeetWcagAa() {
        val inkOnPaper = contrastRatio(AtlasColors.Ink, AtlasColors.Paper)
        assertTrue(inkOnPaper >= 4.5, "Ink on Paper 对比度不足：$inkOnPaper")

        val inkOnSurface = contrastRatio(AtlasColors.Ink, AtlasColors.Surface)
        assertTrue(inkOnSurface >= 4.5, "Ink on Surface 对比度不足：$inkOnSurface")

        val inkSoftOnSurface = contrastRatio(AtlasColors.InkSoft, AtlasColors.Surface)
        assertTrue(inkSoftOnSurface >= 4.5, "InkSoft on Surface 对比度不足：$inkSoftOnSurface")

        val cinnabarOnSurface = contrastRatio(AtlasColors.Cinnabar, AtlasColors.Surface)
        assertTrue(cinnabarOnSurface >= 4.5, "Cinnabar on Surface 对比度不足：$cinnabarOnSurface")

        val whiteOnCinnabar = contrastRatio(Color.White, AtlasColors.Cinnabar)
        assertTrue(whiteOnCinnabar >= 4.5, "White on Cinnabar 对比度不足：$whiteOnCinnabar")
    }

    @Test
    fun darkSchemeTokensMeetWcagAa() {
        val darkSurface = Color(0xFF382F27)
        val onDarkPaper = contrastRatio(AtlasColors.OnPaperDark, AtlasColors.PaperDark)
        assertTrue(onDarkPaper >= 4.5, "OnPaperDark on PaperDark 对比度不足：$onDarkPaper")

        val onDarkSurface = contrastRatio(AtlasColors.OnPaperDark, darkSurface)
        assertTrue(onDarkSurface >= 4.5, "OnPaperDark on DarkSurface 对比度不足：$onDarkSurface")
    }
}
