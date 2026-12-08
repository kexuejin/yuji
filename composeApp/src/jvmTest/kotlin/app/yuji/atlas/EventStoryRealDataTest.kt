package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.EventJourneyPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 真实数据包回归：事件行旅（双阵营）、每站带阵营与行军几何；站数按随包数据钉死。 */
class EventStoryRealDataTest {
    private fun repo(): AtlasRepository {
        val candidates = listOf(
            File("src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("../composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("/Volumes/Kapp/source/jiangshan-mobile/composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
        )
        val f = candidates.firstOrNull { it.isFile } ?: error("找不到 lore.json.gz：${candidates.map { it.path }}")
        val out = ByteArrayOutputStream()
        GZIPInputStream(f.inputStream()).use { it.copyTo(out) }
        val r = AtlasRepository()
        check(r.loadFromJsonText("""{"lore":${out.toString("UTF-8")},"snapshots":[]}""").isSuccess)
        return r
    }

    @Test
    fun storiesPinStopsAndTwoCamps() {
        val r = repo()
        val stories = r.stories()
        // 上游 2026-12 把事件行旅从 5 条扩到 8 条（新增 太平天国 / 靖难 / 赤壁），站数也不再统一 10 站。
        // 站数按随包数据钉死：上游再改数就在这里红，届时按「跟数据」或「查漏」逐条判断。
        assertEquals(
            mapOf(
                "qintongyi" to 10, "chuhan" to 10, "anshi" to 10, "jingkang" to 10, "changzheng" to 10,
                "taiping" to 10, "jingnan" to 7, "chibi" to 8,
            ),
            stories.associate { it.key to it.stops.size },
        )
        stories.forEach { s ->
            assertEquals(2, s.camps.size, "${s.key} 应有双阵营")
            assertTrue(s.stops.all { it.coord.size >= 2 }, "${s.key} 每站必须有坐标")
            assertTrue(
                s.stops.count { it.fromCoord.isNotEmpty() } >= s.stops.size - 2,
                "${s.key} 除首尾外站点应有来路",
            )
        }
    }

    @Test
    fun eventActorsMissingUpstreamHaveLocalProfiles() {
        // 上游 PERSON_PROFILES 没收这 4 人；补丁必须真的进包，否则事件里只能显示纯文本
        val r = repo()
        listOf("neishiteng", "jingke", "wangben", "xiangyan").forEach { key ->
            val p = assertNotNull(r.findPerson(key), "缺少人物补丁：$key")
            assertTrue(p.courtesyZh.isNotBlank(), "$key 缺少身份抬头")
            assertTrue(p.descZh.isNotBlank(), "$key 缺少小传")
            assertTrue(r.eventsForPerson(key).isNotEmpty(), "$key 没有关联史料大事")
        }
    }

    @Test
    fun qintongyiPlaysAndFramesTheWholeWar() {
        val p = EventJourneyPlayer(repo())
        assertTrue(p.load("qintongyi"))
        assertEquals(10, p.size())
        assertEquals("秦军", p.camp(p.currentStop()!!.camp)?.zh)
        val b = p.bbox()
        assertEquals(4, b.size)
        assertTrue(b[2] - b[0] > 10.0, "秦灭六国从咸阳到襄平横跨 14° 经度，bbox 不应是单点")
        repeat(9) { p.next() }
        assertTrue(!p.hasNext())
    }
}
