package app.yuji.atlas.ui

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.DeepLinkParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 批次 H1：详情只有一个源（抽屉栈），选中由它派生。
 *
 * 这些断言守的是「两份状态走散」那类 bug——它不会崩，只会让平板右栏、手机抽屉、
 * 时间视窗三者说的不是同一件事，而且只有真机上点几下才看得出来。
 */
class DetailStackTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [
            {"name":"a","from":-403,"to":-331,"caption":"战国","features":[]},
            {"name":"b","from":679,"to":685,"caption":"唐","features":[]}
          ],
          "lore": {
            "PERSON_PROFILES": [
              {"key":"sushi","zh":"苏轼","en":"Su Shi","span":[1037,1101]},
              {"key":"lisi","zh":"李斯","en":"Li Si","span":[-284,-208]}
            ],
            "HISTORICAL_JOURNEYS": [{
              "key":"sushi","titleZh":"苏轼行迹","stops":[
                {"year":1037,"ancientZh":"眉州","titleZh":"出生"},
                {"year":1080,"ancientZh":"黄州","titleZh":"贬黄州"}
              ]
            }],
            "CITY_LORE": [{"modern":"西安","tagZh":"汉唐帝都","coord":[108.9,34.3],"descZh":"关中"}],
            "STRATEGIC_PASSES": [{"key":"hangu","ancientZh":"函谷关","modernZh":"河南灵宝",
              "coord":[110.9,34.6],"appear":-403,"focusYear":679,"rangeZh":"战国—今",
              "chokepointZh":"关中门户"}]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    // ---------- 映射 ----------

    @Test
    fun `详情与选中互为反向映射`() {
        val details = listOf(
            Sheet.City("西安"), Sheet.Person("sushi"), Sheet.Event("e1"),
            Sheet.EventStory("qintongyi"), Sheet.PassDetail("hangu"),
            Sheet.MultiSelect, Sheet.MultiJourney,
        )
        for (d in details) {
            val sel = d.asSelection()
            assertNotNull(sel, "「$d」应当有对应选中")
            assertEquals(d, sel.asDetail(), "「$d」→ 选中 → 详情 应回到同一条")
        }
    }

    @Test
    fun `列表类抽屉与非舆图页不参与映射`() {
        // 年谱面板/城市列表/关隘列表回答的是「看哪个列表」，不是「选中了什么」
        assertNull(Sheet.None.asSelection())
        assertNull(Sheet.Timeline.asSelection())
        assertNull(Sheet.Cities.asSelection())
        assertNull(Sheet.Passes.asSelection())
        assertNull(Sheet.Events.asSelection())
        assertNull(Sheet.MarkerList.asSelection())
        // 古琴曲目与设置子页不在地图详情栈里，右栏就地渲染
        assertNull(Selection.Track("x.mp3").asDetail())
        assertNull(Selection.SettingsDeepLink.asDetail())
        assertNull(Selection.SettingsAbout.asDetail())
        assertNull(Selection.None.asDetail())
    }

    // ---------- 栈语义 ----------

    @Test
    fun `手机压栈——详情之间能退回上一层`() {
        val s = AppState(repo())
        s.wideLayout = false
        s.openDetail(Sheet.City("西安"))
        s.openDetail(Sheet.Event("e1"))
        assertEquals(Sheet.Event("e1"), s.sheet)
        // 抽屉开着时返回归 ModalBottomSheet（它自己会滑走），我们不抢那一支
        assertFalse(s.handlesSystemBack())
        s.closeSheet()
        assertEquals(Sheet.City("西安"), s.sheet)
        assertEquals(Selection.City("西安"), s.selection)
    }

    @Test
    fun `平板替换——点十个城市不必按十次返回`() {
        val s = AppState(repo())
        s.wideLayout = true
        s.openDetail(Sheet.City("西安"))
        s.openDetail(Sheet.Person("sushi"))
        assertEquals(Sheet.Person("sushi"), s.sheet)
        // 栈只有一条：平板上「返回列表」这一步本来就不存在……
        // ……但「右栏开着详情」对用户就是进了一层，返回得先出这一层（批次 H10）
        assertTrue(s.handlesSystemBack())
        assertEquals(Selection.Person("sushi"), s.selection)
    }

    // ---------- 批次 H10：系统返回 ----------

    @Test
    fun `平板返回收详情，不退出应用`() {
        val s = AppState(repo())
        s.wideLayout = true
        s.openDetail(Sheet.City("西安"))
        assertEquals(Selection.City("西安"), s.selection)

        assertTrue(s.handlesSystemBack(), "右栏开着详情，这一下返回必须归我们")
        assertTrue(s.systemBack(), "吃掉，App 不退")
        assertEquals(Sheet.None, s.sheet)
        assertEquals(Selection.None, s.selection, "右栏回到空态，选中跟着空")
        assertEquals(AtlasScreen.Chronicle, s.screen, "收详情不该顺手换页签")

        // 已经空了：这一下交回系统（退出 App）
        assertFalse(s.handlesSystemBack())
        assertFalse(s.systemBack(), "没有可收的层，别假装吃掉")
    }

    @Test
    fun `平板返回只收一层——详情换成别的详情仍算一层`() {
        val s = AppState(repo())
        s.wideLayout = true
        s.openDetail(Sheet.City("西安"))
        s.openDetail(Sheet.PassDetail("hangu"))
        assertTrue(s.systemBack())
        assertEquals(Sheet.None, s.sheet, "平板是替换不是压栈，一次收干净")
        assertFalse(s.systemBack())
    }

    @Test
    fun `手机没有抽屉时返回先回年谱`() {
        val s = AppState(repo())
        s.wideLayout = false
        s.screen = AtlasScreen.Persons
        assertTrue(s.handlesSystemBack(), "不在年谱页，返回不该直接关 App")
        assertTrue(s.systemBack())
        assertEquals(AtlasScreen.Chronicle, s.screen)
        // 回到年谱首页了，再按就是退出
        assertFalse(s.handlesSystemBack())
        assertFalse(s.systemBack())
    }

    @Test
    fun `手机年谱首页返回交给系统`() {
        val s = AppState(repo())
        s.wideLayout = false
        assertEquals(AtlasScreen.Chronicle, s.screen)
        assertFalse(s.handlesSystemBack(), "首页不该被我们吃掉——用户按返回就是要退")
        assertFalse(s.systemBack())
    }

    @Test
    fun `选中不再是第二份状态——打开详情后它跟着变`() {
        val s = AppState(repo())
        assertEquals(Selection.None, s.selection)
        s.openDetail(Sheet.City("西安"))
        assertEquals(Selection.City("西安"), s.selection)
        // 关掉详情，选中跟着空（旧实现里 clearSheets() 之后 selection 还留着旧值）
        s.clearDetail()
        assertEquals(Selection.None, s.selection)
    }

    @Test
    fun `非舆图选中会清掉舆图详情`() {
        val s = AppState(repo())
        s.wideLayout = true
        s.openDetail(Sheet.City("西安"))
        s.select(Selection.Track("guqin.mp3"))
        assertEquals(Selection.Track("guqin.mp3"), s.selection)
        assertEquals(Sheet.None, s.sheet)
    }

    // ---------- 时间视窗 ----------

    @Test
    fun `换人物保留视窗 换城池还原视窗`() {
        val s = AppState(repo())
        val before = s.timelineRange
        s.focusTimelineOn(listOf(1037, 1080))
        assertNotNull(s.eventRange)
        s.openDetail(Sheet.Person("sushi"))
        assertNotNull(s.eventRange, "还在读人物，视窗不该被撤走")

        s.openDetail(Sheet.City("西安"))
        assertNull(s.eventRange, "换到城池就不再占着视窗")
        assertEquals(before, s.timelineRange)
    }

    @Test
    fun `无行迹的人物也留得住视窗`() {
        // 李斯没有正式行迹，按生卒年收窗（F3）。旧实现只在「有行迹」时算数，
        // 于是刚收好的窗会立刻被同步逻辑还原——两处规则不一致。
        val s = AppState(repo())
        s.focusTimelineOn(listOf(-284, -208))
        s.openDetail(Sheet.Person("lisi"))
        assertNotNull(s.eventRange)
    }

    // ---------- 跳年后 —— 批次 H3 ----------

    @Test
    fun `手机跳年折成一条回执 平板就地留着`() {
        val phone = AppState(repo())
        phone.wideLayout = false
        phone.openDetail(Sheet.City("西安"))
        phone.jumpToYear(679)
        assertEquals(679, phone.timeline.year())
        assertTrue(phone.cityPeek)
        assertEquals(Sheet.City("西安"), phone.sheet, "回执条仍是这座城市，不是空栈")

        // 展开回整页
        phone.exitCityPeek()
        assertFalse(phone.cityPeek)

        val pad = AppState(repo())
        pad.wideLayout = true
        pad.openDetail(Sheet.City("西安"))
        pad.jumpToYear(679)
        assertEquals(679, pad.timeline.year())
        assertFalse(pad.cityPeek, "平板浮层不挡地图，不需要回执条")
        assertEquals(Sheet.City("西安"), pad.sheet)
    }

    @Test
    fun `打开别的详情会收起回执条`() {
        val s = AppState(repo())
        s.openDetail(Sheet.City("西安"))
        s.jumpToYear(679)
        assertTrue(s.cityPeek)
        s.openDetail(Sheet.Person("sushi"))
        assertFalse(s.cityPeek)
    }

    // ---------- 批次 H9：折叠态按城记忆 + ?pass= 深链 ----------

    @Test
    fun `此地大事的折叠态按城记，不串到别的城`() {
        val s = AppState(repo())
        // 默认折叠：H5 定的就是「先看这座城此刻归谁，大事是第二个问题」
        assertFalse(s.isCityEventsOpen("西安"))
        s.toggleCityEvents("西安")
        assertTrue(s.isCityEventsOpen("西安"))
        // 换一座城不能继承西安的展开态——记忆的键是城，不是「上一次那个开关」
        assertFalse(s.isCityEventsOpen("洛阳"))
        // 再点一次收起，且仍然按城
        s.toggleCityEvents("西安")
        assertFalse(s.isCityEventsOpen("西安"))
        assertFalse(s.isCityEventsOpen("洛阳"))
    }

    @Test
    fun `?pass= 落到关隘的 focusYear 并打开关隘卡`() {
        val s = AppState(repo())
        assertEquals(-403, s.timeline.year())
        assertTrue(s.applyDeepLink(DeepLinkParser.buildPass("hangu")))
        assertEquals(679, s.timeline.year(), "落点应是关隘自己的 focusYear，而不是当前年")
        assertEquals(Sheet.PassDetail("hangu"), s.sheet)
        assertEquals(Selection.Pass("hangu"), s.selection, "平板右栏靠选中驱动，不能只开抽屉")
    }

    @Test
    fun `?pass= 认不出的关隘要报错，不能静默开空卡`() {
        val s = AppState(repo())
        assertFalse(s.applyDeepLink("?pass=not-a-pass"))
        assertNull(s.sheet.takeIf { it != Sheet.None }, "失败不该留下任何抽屉")
        assertTrue(s.deepLinkNotice?.contains("关隘不存在") == true, "实际提示：${s.deepLinkNotice}")
    }
}
