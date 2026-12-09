package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackCities
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackPolities
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.core.pack.PackSources
import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.MilestoneSource
import app.yuji.atlas.model.PackEventSource
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PolityProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证资料包在全部查询链路（搜索、城池大事、朝代事件、时间轴前后跳转、政权与轻量溯源）的端到端接入。
 */
class PackFullPipelineIntegrationTest {

    private fun baseRepo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s_tang_a0","from":618,"to":907,"caption":"唐","features":[]}],
          "lore": {
            "PLACE_LANDMARK_EVENTS": [
              {"id":"base_ev_1","dynastyKey":"tang","year":626,"zh":"玄武门之变","site":"长安","coord":[108.94,34.34],"persons":["lishimin"]}
            ],
            "CITY_LORE": [
              {"modern":"西安","coord":[108.94,34.34],"tagZh":"长安","descZh":"唐都长安"}
            ],
            "PLACE_GAZETTEER": [
              {"name":"长安","modern":"西安","coord":[108.94,34.34],"aliases":["京兆"]}
            ],
            "PERSON_PROFILES": [
              {"key":"lishimin","zh":"李世民","dynastyKey":"tang","span":[598,649]}
            ],
            "POLITY_PROFILES": [
              {"key":"tang_base","zh":"唐","from":618,"to":907}
            ]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun manifest(
        id: String,
        dim: Dimension,
        kind: PackKind = PackKind.CONTENT,
        merge: MergeMode = MergeMode.OVERLAY,
        priority: Int = 20,
    ) = PackManifest(
        id = id,
        version = 1,
        title = "唐·专题包",
        kind = kind,
        scope = PackScope(dynasties = listOf("tang"), from = 618, to = 907, dimensions = listOf(dim)),
        license = "GPL-3.0",
        merge = merge,
        priority = priority,
        reviewedBy = "tester",
    )

    @Test
    fun `searchAll 与 eventsForCity 与 eventsByDynasty 与 nearestEventAfter 全量覆盖扩展包`() {
        val r = baseRepo()
        val evManifest = manifest("tang-extra-ev", Dimension.EVENTS)
        val cityManifest = manifest("tang-extra-city", Dimension.CITIES)
        val personManifest = manifest("tang-extra-person", Dimension.PERSONS)
        val polityManifest = manifest("tang-extra-polity", Dimension.POLITIES)
        val sourceManifest = manifest("tang-extra-src", Dimension.SOURCES)

        r.installPackEvents(
            listOf(
                PackEvents(
                    evManifest,
                    listOf(
                        LandmarkEvent(
                            id = "pack_ev_640",
                            dynastyKey = "tang",
                            year = 640,
                            zh = "侯君集平高昌设安西都护府",
                            site = "长安",
                            coord = listOf(108.94, 34.34),
                            persons = listOf("own_tang_pe_houjunji"),
                        ),
                    ),
                ),
            ),
        )
        r.installPackCities(
            listOf(
                PackCities(
                    cityManifest,
                    listOf(CityLore(modern = "吐鲁番", coord = listOf(89.19, 42.95), tagZh = "高昌", descZh = "西域重镇")),
                ),
            ),
        )
        r.installPackPersons(
            listOf(
                PackPersons(
                    personManifest,
                    listOf(PersonProfile(key = "own_tang_pe_houjunji", zh = "侯君集", dynastyKey = "tang", span = listOf(600, 643))),
                ),
            ),
        )
        r.installPackPolities(
            listOf(
                PackPolities(
                    polityManifest,
                    listOf(PolityProfile(key = "tang_gaochang", zh = "高昌", from = 499, to = 640)),
                ),
            ),
        )
        r.installPackSources(
            listOf(
                PackSources(
                    sourceManifest,
                    listOf(PackEventSource(eventId = "pack_ev_640", sources = listOf(MilestoneSource(book = "旧唐书", loc = "高昌传")))),
                ),
            ),
        )

        // 1. searchAll 能搜到扩展包事件与扩展包城池
        val evSearch = r.searchAll("高昌")
        assertTrue(evSearch.events.any { it.id == "pack_ev_640" })
        assertTrue(evSearch.cities.any { it.modern == "吐鲁番" })

        // 2. eventsForCity 能查到扩展包落在长安/西安的大事
        val xianEvents = r.eventsForCity("西安")
        assertTrue(xianEvents.any { it.id == "pack_ev_640" })

        // 3. eventsByDynasty 包含扩展包事件
        assertTrue(r.eventsByDynasty()["tang"].orEmpty().any { it.id == "pack_ev_640" })

        // 4. nearestEventAfter 能命中扩展包事件
        assertEquals("pack_ev_640", r.nearestEventAfter(626)?.id)

        // 5. personsWithEvents 包含扩展包新增人物
        assertTrue("own_tang_pe_houjunji" in r.personsWithEvents())

        // 6. polities() 包含扩展包政权
        assertTrue(r.polities().any { it.key == "tang_gaochang" })

        // 7. 轻量溯源：原生事件/人物返回 null，扩展包新增条目返回对应清单
        assertNull(r.packForEvent("base_ev_1"))
        assertEquals("tang-extra-ev", r.packForEvent("pack_ev_640")?.id)
        assertNull(r.packForPerson("lishimin"))
        assertEquals("tang-extra-person", r.packForPerson("own_tang_pe_houjunji")?.id)
        assertEquals("tang-extra-src", r.packForSource("pack_ev_640")?.id)
        assertNotNull(r.findEventById("pack_ev_640"))
    }
}
