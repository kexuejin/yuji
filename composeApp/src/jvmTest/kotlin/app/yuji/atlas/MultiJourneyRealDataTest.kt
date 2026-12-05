package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.MultiJourneyPlayer
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 真实数据包回归：不做 mock，直接读随包 lore.json.gz。
 * 防止"模型字段没接住但测试用假数据全绿"的假绿——这正是本项目 golden 踩过的坑。
 */
class MultiJourneyRealDataTest {
    private fun realLoreJson(): String {
        val candidates = listOf(
            File("src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("../composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("/Volumes/Kapp/source/jiangshan-mobile/composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
        )
        val f = candidates.firstOrNull { it.isFile } ?: error("找不到 lore.json.gz：${candidates.map { it.path }}")
        val out = ByteArrayOutputStream()
        GZIPInputStream(f.inputStream()).use { it.copyTo(out) }
        return out.toString("UTF-8")
    }

    private fun repo(): AtlasRepository {
        val r = AtlasRepository()
        val bundle = """{"lore":${realLoreJson()},"snapshots":[]}"""
        check(r.loadFromJsonText(bundle).isSuccess)
        return r
    }

    @Test
    fun `real lore keeps persons on both journeys and events`() {
        val r = repo()
        val libai = r.journeyForPerson("libai")!!
        assertTrue(libai.stops.any { "dufu" in it.persons }, "744 洛阳/睢阳的 persons 标签必须解析出来")
        assertEquals(5, r.eventsForPerson("dufu").size, "杜甫无正式行迹，事件轨道应恰好 5 站")
        assertEquals(2, r.sharedEvents("libai", "dufu").size)
    }

    @Test
    fun `three real persons share the right epoch and meeting points`() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("libai", "dufu", "gaoshi")))
        assertEquals(3, p.tracks().size)
        assertEquals(712..762, p.sharedEpoch(), "李白∩杜甫∩高适的生卒交集")
        assertTrue(p.sharedCount() >= 2, "744 洛阳/睢阳应算交汇；实际 ${p.sharedCount()}")
        assertTrue(p.steps().any { it.shared && it.year == 744 && "dufu" in it.meeting })
    }
}
