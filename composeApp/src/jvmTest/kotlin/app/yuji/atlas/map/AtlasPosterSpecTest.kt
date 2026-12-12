package app.yuji.atlas.map

import app.yuji.atlas.ui.share.JvmShareHook
import app.yuji.atlas.ui.share.platformShareImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasPosterSpecTest {
    @Test
    fun formatSealYearHandlesBceAndCeCleanly() {
        assertEquals("前221", formatSealYear(-221))
        assertEquals("元年", formatSealYear(0))
        assertEquals("744", formatSealYear(744))
        assertEquals("1948", formatSealYear(1948))
    }

    @Test
    fun posterShareCaptionIncludesTitleSubtitleQuoteAndDeepLink() {
        val spec = AtlasPosterSpec(
            mode = PosterMode.DYNASTY,
            title = "盛唐 · 公元 744 年",
            subtitle = "唐玄宗 · 天宝三载",
            quote = "李白与杜甫初遇洛阳",
            sealTop = "禹迹",
            sealBottom = "744",
            year = 744,
            deepLink = "yuji://atlas?year=744",
            fileName = "yuji_atlas_744.png",
        )
        val caption = posterShareCaption(spec)
        assertTrue(caption.contains("盛唐 · 公元 744 年｜唐玄宗 · 天宝三载"))
        assertTrue(caption.contains("「李白与杜甫初遇洛阳」"))
        assertTrue(caption.contains("yuji://atlas?year=744"))
        assertTrue(caption.contains("#禹迹"))
    }

    @Test
    fun posterAspectsMatchSocialDimensions() {
        assertEquals(960, PosterAspect.Portrait3x4.width)
        assertEquals(1280, PosterAspect.Portrait3x4.height)
        assertEquals(1280, PosterAspect.Landscape4x3.width)
        assertEquals(960, PosterAspect.Landscape4x3.height)
    }

    @Test
    fun platformShareImageRejectsEmptyPayloadAndInvokesHook() {
        assertFalse(platformShareImage(ByteArray(0), "empty.png", ""))
        var capturedName = ""
        var capturedSize = 0
        JvmShareHook.onShareImage = { bytes, name, _ ->
            capturedName = name
            capturedSize = bytes.size
            true
        }
        try {
            val ok = platformShareImage(byteArrayOf(1, 2, 3, 4), "yuji_atlas_744.png", "caption")
            assertTrue(ok)
            assertEquals("yuji_atlas_744.png", capturedName)
            assertEquals(4, capturedSize)
        } finally {
            JvmShareHook.onShareImage = null
        }
    }
}
