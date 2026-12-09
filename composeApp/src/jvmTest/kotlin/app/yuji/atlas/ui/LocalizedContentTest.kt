package app.yuji.atlas.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.NarrativeSeed
import app.yuji.atlas.model.ArcStage
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PackArcEntry
import app.yuji.atlas.ui.text.AppLocale
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 内容层的双语回落：事件白话故事（storyZh/storyEn）与兴衰脉络三栏（policy/cause）。
 *
 * 规则只有一条、两处共用：**英文界面优先用英文，缺译文回退中文**；
 * 中文界面永远用中文（有英文也不显示）。
 */
@OptIn(ExperimentalTestApi::class)
class LocalizedContentTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun repo(): AtlasRepository {
        val data = """
        {
          "snapshots": [{"name":"s-605","caption":"隋","from":581,"to":618}],
          "lore": {"CITY_LORE":[{"modern":"西安","tagZh":"帝都","coord":[108.9,34.3],"descZh":"关中"}]}
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(data).isSuccess) }
    }

    private fun event(storyZh: String?, storyEn: String?) = LandmarkEvent(
        id = "own_sui_ev_605",
        year = 605,
        site = "洛阳",
        zh = "隋炀帝始建进士科。",
        storyZh = storyZh,
        storyEn = storyEn,
    )

    @Test
    fun englishStoryIsPreferredInEnglishAndChineseStaysChinese() = runComposeUiTest {
        val state = AppState(repo())
        // 语言偏好会写进 Preferences（跨测试用例共享），先钉回中文再加断言。
        state.chooseLocale(AppLocale.Hans)
        val withBoth = event("他把考试变成了做官的台阶。", "He turned the examinations into a ladder to office.")

        assertEquals("他把考试变成了做官的台阶。", state.eventStory(withBoth), "中文界面不该显示英文故事")
        state.chooseLocale(AppLocale.En)
        assertEquals("He turned the examinations into a ladder to office.", state.eventStory(withBoth))

        // 只有中文故事时，英文界面回退中文——半句英文配半句中文更难读。
        state.chooseLocale(AppLocale.Hans)
        val zhOnly = event("他把考试变成了做官的台阶。", null)
        assertEquals("他把考试变成了做官的台阶。", state.eventStory(zhOnly))
        assertEquals(null, state.eventStory(event(null, null)), "没有故事时界面不该出现「史实/白话」切换")
    }

    @Test
    fun arcFieldsFollowLocaleAndFallBackToChinese() = runComposeUiTest {
        val state = AppState(repo())
        state.chooseLocale(AppLocale.Hans)
        val arc = ArcStage(
            stage = app.yuji.atlas.model.ArcStageKind.RISE,
            fromYear = 618,
            toYear = 649,
            titleZh = "贞观之治",
            titleEn = "Reign of Zhenguan",
            policyZh = "三省六部",
            policyEn = "Three Departments and Six Ministries",
            causeZh = "轻徭纳谏",
            causeEn = "Light taxes and open criticism",
        )

        assertEquals("贞观之治", state.arcTitle(arc))
        assertEquals("三省六部", state.arcPolicy(arc))
        state.chooseLocale(AppLocale.En)
        assertEquals("Reign of Zhenguan", state.arcTitle(arc))
        assertEquals("Three Departments and Six Ministries", state.arcPolicy(arc))
        assertEquals("Light taxes and open criticism", state.arcCause(arc))

        // 只补了标题、政策/因果没译文的历史包：回退中文，不显示空白。
        state.chooseLocale(AppLocale.Hans)
        val partial = arc.copy(policyEn = "", causeEn = "")
        state.chooseLocale(AppLocale.En)
        assertEquals("三省六部", state.arcPolicy(partial))
        assertEquals("轻徭纳谏", state.arcCause(partial))
    }

    @Test
    fun seedArcsAllCarryEnglish() {
        // 内置种子脉络（6 朝 24 段）也要有英文，否则英文界面在没装扩展包时仍是中文。
        val stages = NarrativeSeed.dynastyArcs.values.flatten()
        assertEquals(24, stages.size, "内置脉络应为 6 朝 × 4 段")
        stages.forEach {
            assertTrue(it.policyEn.isNotBlank(), "${it.titleZh} 缺 policyEn")
            assertTrue(it.causeEn.isNotBlank(), "${it.titleZh} 缺 causeEn")
            assertTrue(!it.policyEn.contains('。') && !it.causeEn.contains('。'), "${it.titleZh} 的英文里混进了中文标点")
        }
    }

    @Test
    fun packArcEntryDeserializesEnglishFields() {
        val raw = """
        {"id":"own_tang_arc_rise","dynastyKey":"tang","stage":"RISE","fromYear":618,"toYear":649,
         "titleZh":"贞观之治","titleEn":"Reign of Zhenguan",
         "policyZh":"三省六部","policyEn":"Three Departments and Six Ministries",
         "causeZh":"轻徭纳谏","causeEn":"Light taxes and open criticism"}
        """.trimIndent()
        val entry = json.decodeFromString(PackArcEntry.serializer(), raw)
        val stage = entry.toArcStage()
        assertEquals("Three Departments and Six Ministries", stage.policyEn)
        assertEquals("Light taxes and open criticism", stage.causeEn)
    }

    @Test
    fun eventStoryEnDeserializesAndOldPacksStillLoad() {
        val withEn = """{"id":"e1","year":605,"zh":"正文","storyZh":"白话","storyEn":"Plain English story."}"""
        assertEquals("Plain English story.", json.decodeFromString(LandmarkEvent.serializer(), withEn).storyEn)

        // 老包没有 storyEn 字段：必须照旧能反序列化（缺省 null），否则整屏空白。
        val legacy = """{"id":"e2","year":605,"zh":"正文","storyZh":"白话"}"""
        val ev = json.decodeFromString(LandmarkEvent.serializer(), legacy)
        assertEquals(null, ev.storyEn)
        assertEquals("白话", ev.storyZh)
    }

    @Test
    fun journeyEnglishFallsBackPerField() = runComposeUiTest {
        val state = AppState(repo())
        val stop = JourneyStop(
            year = 755,
            ancientZh = "长安",
            ancientEn = "Chang'an",
            titleZh = "出奔",
            titleEn = "Flight from the capital",
            descZh = "玄宗夜出延秋门。",
            descEn = "Xuanzong left through the Yancheng Gate by night.",
        )
        val journey = Journey(
            key = "own_tang_p_xuanzong",
            dynastyKey = "tang",
            shortZh = "唐玄宗",
            shortEn = "Xuanzong",
            titleZh = "唐玄宗行迹",
            titleEn = "Itinerary of Xuanzong",
            spanZh = "755 — 756 年",
            spanEn = "755 CE — 756 CE",
            stops = listOf(stop),
        )

        state.chooseLocale(AppLocale.Hans)
        assertEquals("唐玄宗行迹", state.journeyTitle(journey), "中文界面不该显示英文标题")
        assertEquals("长安", state.stopAncient(stop))

        state.chooseLocale(AppLocale.En)
        assertEquals("Itinerary of Xuanzong", state.journeyTitle(journey))
        assertEquals("755 CE — 756 CE", state.journeySpan(journey))
        assertEquals("Chang'an", state.stopAncient(stop))
        assertEquals("Flight from the capital", state.stopTitle(stop))
        assertEquals("Xuanzong left through the Yancheng Gate by night.", state.stopDesc(stop))

        // 单字段缺译：只有该字段回退中文，其余仍走英文（不能整条退回中文）。
        val partial = journey.copy(spanEn = "", stops = listOf(stop.copy(descEn = "")))
        assertEquals("755 — 756 年", state.journeySpan(partial))
        assertEquals("Flight from the capital", state.stopTitle(partial.stops.first()))
        assertEquals("玄宗夜出延秋门。", state.stopDesc(partial.stops.first()))
    }

    @Test
    fun journeyStopDeserializesEnglishFields() {
        val raw = """
        {"year":-138,"ancientZh":"长安","ancientEn":"Chang'an","modernZh":"陕西西安","modernEn":"Xi'an, Shaanxi",
         "titleZh":"奉诏募使","titleEn":"Imperial Commission","descZh":"张骞应募。","descEn":"Zhang Qian volunteered.",
         "quoteZh":"《史记》","quoteEn":"Records of the Grand Historian"}
        """.trimIndent()
        val stop = json.decodeFromString(JourneyStop.serializer(), raw)
        assertEquals("Chang'an", stop.ancientEn)
        assertEquals("Imperial Commission", stop.titleEn)

        // 老包没有英文站点字段：必须照旧能反序列化，否则整个行旅打不开。
        val legacy = """{"year":-138,"ancientZh":"长安","titleZh":"奉诏募使"}"""
        val old = json.decodeFromString(JourneyStop.serializer(), legacy)
        assertEquals("", old.ancientEn)
        assertEquals("长安", old.ancientZh)
    }
}
