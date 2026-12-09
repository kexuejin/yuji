package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackJourneys
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.JourneyStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** JOURNEYS 维度：扩展包可新增行旅路线，播放器按 `journeyForPerson` 取用，卸载即回退。 */
class JourneyPackOverlayTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s_tang_a0","from":618,"to":907,"caption":"唐","features":[]}],
          "lore": {
            "HISTORICAL_JOURNEYS": [
              {"key":"dufu","dynastyKey":"tang","titleZh":"杜甫行迹","stops":[{"year":744,"coord":[112.45,34.62]}]}
            ]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun manifest(id: String, merge: MergeMode = MergeMode.OVERLAY) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.JOURNEYS)),
        license = "GPL-3.0",
        merge = merge,
        priority = 20,
        reviewedBy = "tester",
    )

    private fun journey(key: String, title: String) = Journey(
        key = key,
        dynastyKey = "tang",
        titleZh = title,
        stops = listOf(JourneyStop(year = 744, coord = listOf(112.45, 34.62), titleZh = "洛阳")),
    )

    @Test
    fun `行旅包新增路线可被播放器取到`() {
        val r = repo()
        r.installPackJourneys(listOf(PackJourneys(manifest("tang-journeys"), listOf(journey("libai", "李白行迹")))))
        assertNotNull(r.journeyForPerson("libai"))
        assertEquals(2, r.journeys().size)
    }

    @Test
    fun `OVERRIDE 同 key 替换且卸载后回退`() {
        val r = repo()
        r.installPackJourneys(
            listOf(PackJourneys(manifest("tang-journeys", MergeMode.OVERRIDE), listOf(journey("dufu", "杜甫行迹（订正）")))),
        )
        assertEquals("杜甫行迹（订正）", r.journeyForPerson("dufu")?.titleZh)
        r.installPackJourneys(emptyList())
        assertEquals("杜甫行迹", r.journeyForPerson("dufu")?.titleZh)
        assertNull(r.journeyForPerson("libai"))
    }
}
