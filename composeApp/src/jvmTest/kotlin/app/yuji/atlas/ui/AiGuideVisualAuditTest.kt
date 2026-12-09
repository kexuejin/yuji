package app.yuji.atlas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import app.yuji.atlas.core.ai.*
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.screens.AiGuideSheet
import app.yuji.atlas.ui.theme.AtlasTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

@OptIn(InternalComposeUiApi::class, ExperimentalTestApi::class)
class AiGuideVisualAuditTest {

    companion object {
        init {
            System.setProperty("java.awt.headless", "true")
            System.setProperty("skiko.renderApi", "SOFTWARE")
        }
    }

    private fun renderPng(
        filename: String,
        widthDp: Int,
        heightDp: Int,
        darkTheme: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        val density = 2f
        val scene = ImageComposeScene(
            width = (widthDp * density).toInt(),
            height = (heightDp * density).toInt(),
            density = Density(density),
        ) {
            AtlasTheme(darkTheme = darkTheme) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    content()
                }
            }
        }
        try {
            val img = scene.render(nanoTime = 0L)
            val bytes = img.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("PNG encode failed for $filename")
            val dir = File("build/visual-audit").apply { mkdirs() }
            File(dir, filename).writeBytes(bytes)
        } finally {
            scene.close()
        }
    }

    private fun buildRichState(configured: Boolean = true): AppState {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        kotlinx.coroutines.runBlocking { repo.load() }
        val state = AppState(repo)
        if (configured) {
            val opencode = AiEndpointProfile.fromPreset("opencode-audit", AiProviderPreset.OPENCODE)
            state.saveAiProfile(opencode, newToken = "sk-visual-audit-dummy-token")
        } else {
            val empty = AiEndpointProfile.fromPreset("empty-audit", AiProviderPreset.CUSTOM)
            state.saveAiProfile(empty, clearToken = true)
        }
        return state
    }

    private fun sampleTurns(): List<AiSession.TurnRecord> {
        val citations = listOf(
            Citation(CitationKind.EVENT, "tang:755", "三镇节度使安禄山于范阳起兵南下，安史之乱爆发", 755),
            Citation(CitationKind.EVENT, "tang:755b", "渤海文王大钦茂迁都上京龙泉府，仿唐长安形制筑城，号海东盛国", 755),
            Citation(CitationKind.EVENT, "tang:755c", "杜甫困守长安十年，赴奉先探亲闻幼子饿死作咏怀长诗", 755),
            Citation(CitationKind.EVENT, "tang:755d", "范阳叛军南下河北瓦解，平原太守颜真卿首举义旗传檄讨贼", 755),
            Citation(CitationKind.EVENT, "ws_750", "阿拔斯王朝建立与怛罗斯之战", 750),
            Citation(CitationKind.PERSON, "anlushan", "安禄山", 755),
            Citation(CitationKind.PERSON, "libai", "李白", 744),
            Citation(CitationKind.PLACE, "长安", "长安", 755),
        )
        val turn1 = AiSession.TurnRecord(
            userQuestion = "公元755年发生了什么大事？",
            answer = Answer(
                text = "**天宝十四载（755）**是盛唐的转折点：身兼三镇节度使的安禄山在范阳起兵南下。\n- 河北州县望风瓦解，唯平原太守颜真卿首举义旗。\n- 长安城中杜甫赴奉先探亲，留下《自京赴奉先县咏怀五百字》。",
                citations = citations,
                mode = AiMode.GUIDED_STORY,
                followUps = listOf(
                    FollowUpPrompt("旧轮追问不应再显示", FollowUpIntent.CAUSALITY, anchorYear = 755),
                ),
            ),
        )
        val turn2 = AiSession.TurnRecord(
            userQuestion = "这件事和李白有什么关联？",
            answer = Answer(
                text = "安史之乱爆发时，**李白**早已赐金放还、漫游宣城与庐山。至德元载（756）他怀着“为君谈笑静胡沙”的抱负入永王李璘幕府，却因皇室相疑受牵连下狱浔阳、长流夜郎。\n\n759年行至白帝城遇赦东归，写下《早发白帝城》，轻舟疾驰的背后其实是劫后余生。",
                citations = citations.take(6),
                mode = AiMode.GUIDED_STORY,
                followUps = listOf(
                    FollowUpPrompt("杜甫与高适在乱中境遇如何？", FollowUpIntent.PERSON_LINK, CitationKind.PERSON, "dufu", 755),
                    FollowUpPrompt("安史之乱如何引发藩镇割据？", FollowUpIntent.CAUSALITY, anchorYear = 763),
                    FollowUpPrompt("同期阿拔斯王朝发生了什么？", FollowUpIntent.WORLD_SYNC, anchorYear = 751),
                ),
            ),
        )
        return listOf(turn1, turn2)
    }

    @Test
    fun captureVisualAuditScreenshots() {
        val ctx = GuideContext(year = 755, dynastyKey = "tang", entityLabel = "安史之乱", locale = "zh-Hans")

        // 1. 平板右侧工作台：多轮对话 + 富文本 + 折叠载籍 + 最新轮追问 + 浅色宣纸
        val s1 = buildRichState(configured = true)
        s1.aiGuide.turns = sampleTurns()
        renderPng("01_tablet_workbench_multiturn_light.png", 360, 800, darkTheme = false) {
            AiGuideSheet(state = s1, context = ctx, onClose = null, cancelOnLeave = false, fillHeight = true)
        }

        // 2. 手机抽屉：即时上屏问题 + 多步工具进度胶囊 + 流式预览 + 停止按钮
        val s2 = buildRichState(configured = true)
        s2.aiGuide.loading = true
        s2.aiGuide.pendingQuestion = "公元755年长安和河北分别发生了什么？"
        s2.aiGuide.completedTools = listOf("events_by_year", "snapshot_for_year")
        s2.aiGuide.activeTool = "person"
        s2.aiGuide.statusHint = "正在翻检本地载籍（人物档案）…"
        s2.aiGuide.streamingPreview = "**天宝十四载（755）**冬，范阳节度使安禄山起兵南下，河北二十四郡望风瓦解……"
        renderPng("02_phone_streaming_tools_light.png", 390, 740, darkTheme = false) {
            AiGuideSheet(state = s2, context = ctx, onClose = {}, cancelOnLeave = false, fillHeight = false)
        }

        // 3. 手机抽屉：失败恢复态（保留原问题 + 重试 + 回到输入框）
        val s3 = buildRichState(configured = true)
        s3.aiGuide.turns = sampleTurns().take(1)
        s3.aiGuide.errorMsg = "服务商返回 429：请求过于频繁，请稍后重试"
        s3.aiGuide.failedQuestion = "颜真卿在平原郡是如何起兵抗击叛军的？"
        renderPng("03_phone_error_recovery_light.png", 390, 680, darkTheme = false) {
            AiGuideSheet(state = s3, context = ctx, onClose = {}, cancelOnLeave = false, fillHeight = false)
        }

        // 4. 平板工作台：深色墨韵主题多轮对话
        renderPng("04_tablet_multiturn_dark.png", 360, 800, darkTheme = true) {
            AiGuideSheet(state = s1, context = ctx, onClose = null, cancelOnLeave = false, fillHeight = true)
        }

        // 5. 离线未配置兜底态
        val s5 = buildRichState(configured = false)
        renderPng("05_offline_fallback_light.png", 390, 560, darkTheme = false) {
            AiGuideSheet(state = s5, context = ctx, onClose = {}, cancelOnLeave = false, fillHeight = false)
        }
    }

    @Test
    fun interactiveCitationsFoldAndResetWork() = runComposeUiTest {
        val state = buildRichState(configured = true)
        state.aiGuide.turns = sampleTurns()
        val ctx = GuideContext(year = 755, dynastyKey = "tang", entityLabel = "安史之乱", locale = "zh-Hans")

        setContent {
            AtlasTheme(darkTheme = false) {
                AiGuideSheet(state = state, context = ctx, onClose = {}, cancelOnLeave = false, fillHeight = true)
            }
        }

        // 最新轮折叠了 6 条中的 3 条 -> 展示 "+3 条载籍"
        onAllNodesWithText("+3 条载籍").onFirst().assertExists().performClick()
        onAllNodesWithText("收起载籍").onFirst().assertExists()

        // 旧轮次的追问按钮已隐藏，最新轮次的追问按钮可见
        onNodeWithText("旧轮追问不应再显示").assertDoesNotExist()
        onNodeWithText("杜甫与高适在乱中境遇如何？").assertExists()

        // 点击「新对话」清空历史并回到开场引导
        onNodeWithText("新对话").performClick()
        onNodeWithText("选一个切入点开始：").assertExists()
    }

    @Test
    fun citationJumpFocusesMapAndMarkdownMentionsHighlight() {
        val state = buildRichState(configured = true)

        // 1. AI 正文 Markdown + MentionIndex 融合保留加粗并命中真实实体（李白 / 杜甫 / 长安等）
        val md = app.yuji.atlas.ui.screens.renderSimpleMarkdown(
            "安史之乱爆发时，**李白**与杜甫均卷入动荡，长安与潼关相继陷落。",
        )
        val mentions = state.mentionIndex().annotate(md.text, "tang")
        kotlin.test.assertTrue(mentions.isNotEmpty(), "Expected MentionIndex to match entities in AI answer")
        val merged = app.yuji.atlas.ui.screens.applyMentionsToMarkdown(md, mentions, focusKey = "libai")
        kotlin.test.assertTrue(merged.spanStyles.size > md.spanStyles.size, "Expected entity styles layered onto Markdown")

        // 2. 点击古地名引文「长安」：自动归一到城池沿革并触发地图单点聚焦
        state.jumpToCitation(Citation(CitationKind.PLACE, "长安", "长安", 755))
        kotlin.test.assertEquals(755, state.timeline.year())
        kotlin.test.assertTrue(state.sheet is Sheet.City, "Expected PLACE citation to open City sheet, got ${state.sheet}")
        val focus = state.mapCamera.focusRequest
        kotlin.test.assertNotNull(focus, "Expected jumpToCitation to emit a map focusRequest")
        val fit = app.yuji.atlas.map.centerOnPoint(
            world = listOf(58.0, 2.0, 152.0, 62.0),
            lon = focus.lon,
            lat = focus.lat,
            targetZoom = 2.6f,
            w = 1080f,
            h = 1920f,
        )
        kotlin.test.assertEquals(2.6f, fit.zoom)
    }
}
