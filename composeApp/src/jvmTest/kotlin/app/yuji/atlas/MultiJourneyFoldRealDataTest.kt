package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.MultiJourneyPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 折带的真实数据回归：切点、站数分布、放大倍数、护栏回退都按随包 lore.json.gz 断言。
 * 合成数据只能证明算法自洽，证明不了「这条路线该折在哪」——本项目吃过假绿的亏。
 */
class MultiJourneyFoldRealDataTest {
    private fun repo(): AtlasRepository {
        val candidates = listOf(
            File("src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("../composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
            File("/Volumes/Kapp/source/jiangshan-mobile/composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"),
        )
        val f = candidates.firstOrNull { it.isFile } ?: error("找不到 lore.json.gz")
        val out = ByteArrayOutputStream()
        GZIPInputStream(f.inputStream()).use { it.copyTo(out) }
        val r = AtlasRepository()
        check(r.loadFromJsonText("""{"lore":${out.toString("UTF-8")},"snapshots":[]}""").isSuccess)
        return r
    }

    private val w = 393f
    private val h = w * 2.17f

    @Test
    fun `libai dufu gaoshi folds at the shu exit gap`() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("libai", "dufu", "gaoshi")))
        val panels = p.folds(w, h)
        assertEquals(2, panels.size, "应折成两折，实际 ${panels.map { it.stopCount }}")
        // 折痕只能落在绵州 104.74°E 与渝州 106.55°E 之间——李白出蜀那一段
        val cut = panels[0].lonHi
        assertTrue(cut > 104.74 && cut < 106.55, "折痕应在出蜀空档里，实际 $cut")
        assertEquals(4, panels[0].stopCount, "西折：碎叶 + 成都两站 + 绵州")
        assertEquals(18, panels[1].stopCount, "东折：中原—吴越 18 站")
        // 两折合计高度应约 483dp（162 + 321），远低于现单带的 118dp——这正是折带的价值也是代价
        val total = panels.sumOf { it.naturalHeight(w).toDouble() }
        assertTrue(abs(total - 483.0) < 8.0, "两折自然高合计约 483dp，实际 $total")
        // 放大倍数：西折 1.5×、东折 3.4×
        val base = w / 44.12f
        assertTrue(panels[0].scale(w) / base > 1.4f, "西折至少放大 1.4 倍")
        assertTrue(panels[1].scale(w) / base > 3.0f, "东折应放大 3 倍以上，实际 ${panels[1].scale(w) / base}")
    }

    @Test
    fun `folded tracks are split by panel without losing stops`() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("libai", "dufu", "gaoshi")))
        val panels = p.folds(w, h)
        val totalStops = p.tracks().sumOf { it.stops.size }
        val sum = panels.sumOf { panel -> p.tracksIn(panel).sumOf { it.stops.size } }
        assertEquals(
            totalStops, sum,
            "两折副本站数之和必须等于原轨道：原 $totalStops 折后 $sum，" +
                "各轨 " + p.tracks().joinToString { "${it.personKey}=${it.stops.size}" } +
                "，切点 ${panels.map { it.lonHi }}，" +
                "坐标缺失 " + p.tracks().sumOf { t -> t.stops.count { it.coord.size < 2 } },
        )
        // 李白 碎叶→绵州 应在西折，渝州之后应在东折
        val west = p.tracksIn(panels[0]).first { it.personKey == "libai" }.stops
        assertTrue(west.any { it.ancientZh.contains("碎叶") }, "碎叶城必须留在西折")
        assertTrue(west.none { it.ancientZh.contains("扬州") }, "扬州不该出现在西折")
    }

    @Test
    fun `cross era pairs fall back to a single band`() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("sushi", "wangyangming")))
        // 儋州 19.5°N 把纬度撑到 20°+，两折自然高合计 1545dp，护栏必须拦下
        assertEquals(1, p.folds(w, h).size, "苏轼+王阳明应回退单带")
    }

    @Test
    fun `active step maps into exactly one panel`() {
        val p = MultiJourneyPlayer(repo())
        assertTrue(p.load(listOf("libai", "dufu", "gaoshi")))
        val panels = p.folds(w, h)
        var hits = 0
        repeat(p.size()) { i ->
            p.seek(i)
            val actives = panels.map { p.activeIndexIn(it) }.filter { it >= 0 }
            assertEquals(1, actives.size, "第 ${i + 1} 步应恰好落在一条折带里")
            hits++
        }
        assertEquals(p.size(), hits)
    }
}
