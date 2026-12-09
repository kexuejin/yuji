package app.yuji.atlas

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.core.ai.AiOrchestrator
import app.yuji.atlas.core.ai.AiOutcome
import app.yuji.atlas.core.ai.AiSession
import app.yuji.atlas.core.ai.AtlasQueryTools
import app.yuji.atlas.core.ai.AtlasTool
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.core.ai.GuidedStoryStrategy
import app.yuji.atlas.core.ai.LlmErrorKind
import app.yuji.atlas.core.ai.LlmProvider
import app.yuji.atlas.core.ai.LlmRequest
import app.yuji.atlas.core.ai.LlmToolCall
import app.yuji.atlas.core.ai.LlmTurn
import app.yuji.atlas.core.ai.ToolRegistry
import app.yuji.atlas.core.ai.ToolResult
import app.yuji.atlas.core.ai.ToolSpec
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.NarrativeOverlay
import app.yuji.atlas.data.NarrativeStore
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.engine.GeoMath
import app.yuji.atlas.engine.JourneyPlayer
import app.yuji.atlas.engine.MultiJourneyPlayer
import app.yuji.atlas.engine.TimelineEngine
import app.yuji.atlas.map.PlaceProbeCache
import app.yuji.atlas.map.Viewport
import app.yuji.atlas.model.ArcStageKind
import app.yuji.atlas.model.GeoProperties
import app.yuji.atlas.model.GeoFeature
import app.yuji.atlas.model.Geometry
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop
import app.yuji.atlas.model.PackArcEntry
import app.yuji.atlas.model.Snapshot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 代码 Review 定位的 P0/P1 引擎与数据层回归用例。 */
class ReviewRegressionTest {

    private val sampleBundle = """
        {
          "snapshots": [
            {"name": "s_tang_a", "caption": "唐", "from": 618, "to": 907},
            {"name": "s_open_end", "caption": "现代", "from": 1949}
          ],
          "lore": {
            "PERSON_PROFILES": [
              {"key": "libai", "zh": "李白", "span": [701, 762]},
              {"key": "dufu", "zh": "杜甫", "span": [712, 770]}
            ],
            "PLACE_LANDMARK_EVENTS": [
              {"id": "e1", "year": 744, "zh": "洛阳相会", "coord": [112.45, 34.62], "persons": ["libai", "dufu"]},
              {"id": "e2", "year": 755, "zh": "安史之乱", "coord": [116.40, 39.90], "persons": ["libai"]},
              {"id": "e3", "year": 759, "zh": "成都草堂", "coord": [104.06, 30.67], "persons": ["dufu"]}
            ]
          }
        }
    """.trimIndent()

    @Test
    fun eventsInSpanAndEventsNearDoNotFreezeOnExtremeRange() = runTest {
        val repo = AtlasRepository()
        assertTrue(repo.loadFromJsonText(sampleBundle).isSuccess)

        val all = repo.eventsInSpan(Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
        assertEquals(3, all.size)

        val tool = AtlasQueryTools(repo).eventsNear()
        val res = tool.run(
            buildJsonObject {
                put("lat", JsonPrimitive(34.62))
                put("lon", JsonPrimitive(112.45))
                put("radiusKm", JsonPrimitive(100.0))
            },
        )
        assertTrue(res.ok)
        assertEquals(1, res.citations.size)
        assertEquals("e1", res.citations.first().id)
    }

    @Test
    fun snapshotCoveringMatchesOpenEndedSnapshot() {
        val repo = AtlasRepository()
        assertTrue(repo.loadFromJsonText(sampleBundle).isSuccess)

        val open = repo.snapshotCovering(2025)
        assertNotNull(open)
        assertEquals("s_open_end", open.name)
    }

    @Test
    fun arcForPolityPreservesEnglishAndAvoidsDynastyMisrouting() {
        val store = NarrativeStore()

        // 英文 policyEn / causeEn 不得在转换中丢失
        val tang = store.arcForPolity("tang", "唐")
        assertTrue(tang.isNotEmpty())
        assertTrue(tang.any { it.policyEn.isNotBlank() || it.causeEn.isNotBlank() })

        // 东汉 / 南宋 / 南唐 不应被模糊子串误归为西汉 / 北宋 / 唐
        assertTrue(store.arcForPolity("donghan", "东汉").isEmpty())
        assertTrue(store.arcForPolity("nansong", "南宋").isEmpty())
        assertTrue(store.arcForPolity("nantang", "南唐").isEmpty())

        // 扩展包提供脉络时应整体替换 seed（保留英文 policyEn/causeEn 字段）
        store.installPackOverlays(
            listOf(
                NarrativeOverlay(
                    arcs = listOf(
                        PackArcEntry(
                            id = "pack_tang_peak",
                            dynastyKey = "tang",
                            stage = ArcStageKind.PEAK,
                            fromYear = 713,
                            toYear = 741,
                            titleZh = "开元全盛（扩展）",
                            policyZh = "均田府兵",
                            policyEn = "Equal-field and fubing",
                            causeZh = "吏治清明",
                            causeEn = "Clean governance",
                        ),
                    ),
                ),
            ),
        )
        val overlaid = store.arcForPolity("tang", "唐")
        assertEquals(1, overlaid.size)
        assertEquals("开元全盛（扩展）", overlaid.first().titleZh)
        assertEquals("Equal-field and fubing", overlaid.first().policyEn)
    }

    @Test
    fun packScopeCoversMatchesDynastyAliasesAndChineseLabels() {
        val scope = PackScope(
            dynasties = listOf("唐", "nanbeichao"),
            from = 420,
            to = 907,
            dimensions = listOf(Dimension.GEOMETRY),
        )
        assertTrue(scope.covers("tang", 744, Dimension.GEOMETRY))
        assertTrue(scope.covers("nanbei", 500, Dimension.GEOMETRY))
        assertFalse(scope.covers("ming", 744, Dimension.GEOMETRY))
    }

    @Test
    fun timelineAndJourneyPlayersGuardBounds() {
        val emptyRepo = AtlasRepository()
        val timeline = TimelineEngine(emptyRepo)
        timeline.seekSnapshot(0) // 空快照不应抛异常

        val player = JourneyPlayer(emptyRepo)
        val j = Journey(
            key = "libai",
            stops = listOf(
                JourneyStop(year = 744, ancientZh = "洛阳", coord = listOf(112.45, 34.62)),
                JourneyStop(year = 755, ancientZh = "幽州", coord = listOf(116.40, 39.90)),
            ),
        )
        player.load(j)
        player.togglePlaying()
        assertTrue(player.isPlaying)
        player.load(j)
        assertFalse(player.isPlaying)

        assertNull(player.prev())
        assertEquals(0, player.index())
        assertNotNull(player.next())
        assertEquals(1, player.index())
        assertNull(player.next())
        assertEquals(1, player.index())
    }

    @Test
    fun multiJourneyToggleSharedOnlyClampsIndex() {
        val repo = AtlasRepository()
        assertTrue(repo.loadFromJsonText(sampleBundle).isSuccess)
        val mp = MultiJourneyPlayer(repo)
        assertTrue(mp.load(listOf("libai", "dufu")))
        mp.seek(mp.size() - 1)
        assertTrue(mp.index() > 0)

        mp.toggleSharedOnly()
        assertTrue(mp.sharedOnly)
        assertNotNull(mp.current())
        assertTrue(mp.index() in 0 until mp.size())
    }

    @Test
    fun aiOrchestratorCatchesToolExceptionAndSessionClearsSingleTurnOnOverflow() = runTest {
        val crashingTool = object : AtlasTool {
            override val spec = ToolSpec("boom", "会抛异常的工具", JsonObject(emptyMap()))
            override suspend fun run(args: JsonObject): ToolResult = error("simulated failure")
        }
        var calls = 0
        val provider = object : LlmProvider {
            override val id = "fake"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                calls++
                return if (calls == 1) {
                    LlmTurn(
                        text = null,
                        toolCalls = listOf(LlmToolCall("boom", JsonObject(emptyMap()), callId = "c1")),
                    )
                } else {
                    LlmTurn(text = "工具异常后正常降级回答")
                }
            }
        }
        val orch = AiOrchestrator(ToolRegistry(listOf(crashingTool)), provider)
        val out = orch.ask("测试", GuidedStoryStrategy, GuideContext(year = 744))
        assertTrue(out is AiOutcome.Ok)

        // AiSession：仅 1 轮历史遇 CONTEXT_LENGTH_EXCEEDED 时应清空历史再重试
        val seenHistorySizes = mutableListOf<Int>()
        var sessionCall = 0
        val overflowProvider = object : LlmProvider {
            override val id = "overflow"
            override suspend fun complete(request: LlmRequest): LlmTurn {
                sessionCall++
                seenHistorySizes += request.history.size
                return when (sessionCall) {
                    1 -> LlmTurn(text = "第一轮回答")
                    2 -> LlmTurn(text = null, error = "too long", errorKind = LlmErrorKind.CONTEXT_LENGTH_EXCEEDED)
                    else -> LlmTurn(text = "清空历史后重试成功")
                }
            }
        }
        val session = AiSession(AiOrchestrator(ToolRegistry(emptyList()), overflowProvider))
        assertTrue(session.ask("第一问", GuidedStoryStrategy, GuideContext()) is AiOutcome.Ok)
        val second = session.ask("第二问", GuidedStoryStrategy, GuideContext())
        assertTrue(second is AiOutcome.Ok)
        // 第二问初次携带 2 条历史消息，溢出重试时应清空为 0 条
        assertEquals(listOf(0, 2, 0), seenHistorySizes)
    }

    @Test
    fun placeProbeCacheInvalidatesOnSameNameGeometryUpgrade() {
        val square = Json.parseToJsonElement("[[[100.0,30.0],[110.0,30.0],[110.0,40.0],[100.0,40.0],[100.0,30.0]]]")
        val baseSnap = Snapshot(
            name = "s_tang_a",
            caption = "唐",
            fromYear = 618,
            toYear = 907,
            features = listOf(
                GeoFeature(
                    geometry = Geometry("Polygon", square),
                    properties = GeoProperties(layer = "polity", role = "main", title = "唐"),
                ),
            ),
        )
        val upgradedSnap = baseSnap.copy(
            features = listOf(
                GeoFeature(
                    geometry = Geometry("Polygon", square),
                    properties = GeoProperties(layer = "polity", role = "main", title = "唐"),
                ),
                GeoFeature(
                    geometry = Geometry("Polygon", square),
                    properties = GeoProperties(layer = "region", title = "关内道"),
                ),
            ),
        )

        val cache = PlaceProbeCache()
        assertNull(cache.shapesFor(baseSnap).regionAt(105.0, 35.0))
        assertEquals("关内道", cache.shapesFor(upgradedSnap).regionAt(105.0, 35.0))
    }

    @Test
    fun mathProjectionDeepLinkAndPackStoreBoundaryGuards() = runTest {
        // 对跖点不应出现 NaN
        val antipodal = GeoMath.haversineKm(listOf(0.0, 0.0), listOf(180.0, 0.0))
        assertTrue(antipodal.isFinite() && antipodal > 20_000.0)

        // 零尺寸视口 fromScreen 不应除零返回 NaN/Infinity
        val zeroVp = Viewport(listOf(70.0, 15.0, 140.0, 55.0), 0f, 0f, 1f, 0f, 0f)
        val (lon, lat) = zeroVp.fromScreen(0f, 0f)
        assertTrue(lon.isFinite() && lat.isFinite())

        // DeepLink 拒绝 %-1 / %+1 非法带符号十六进制
        val parsed = DeepLinkParser.parse("?year=744&place=%-1abc")
        assertNotNull(parsed)
        assertEquals(listOf("%-1abc"), parsed.places)

        // PackStore 拦截路径穿越
        val maliciousAssets = object : AssetSource {
            override val id = "test-malicious"
            override suspend fun read(path: String): ByteArray? = when (path) {
                PackStore.INSTALLED_INDEX_PATH -> """{"packs":[{"id":"evil","path":"../secret"}]}""".encodeToByteArray()
                else -> null
            }
            override suspend fun list(prefix: String): List<String> = emptyList()
        }
        val result = PackStore(maliciousAssets).load()
        assertTrue(result.packs.isEmpty())
        assertTrue(result.rejected.any { it.reasons.any { r -> "非法包路径" in r } })
    }
}
