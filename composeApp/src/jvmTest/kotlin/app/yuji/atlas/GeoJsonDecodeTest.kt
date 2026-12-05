package app.yuji.atlas

import app.yuji.atlas.map.GeoJsonDecoder
import com.rafambn.kflate.KFlate
import com.rafambn.kflate.decompression.Gzip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * review P0-1 回归门禁：从 committed 真实数据包读取，断言 GeoJSON 环解析正确。
 * 旧实现 firstRing 只返回 1 点 → 疆域多边形全被跳过 → 地图只剩点位。本测试必须能抓住该退化。
 */
class GeoJsonDecodeTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun realSnapshotsDecodeToFullRings() {
        // 基线绝对路径由 Gradle systemProperty 传入，不猜工作目录
        val path = System.getProperty("jsmap.baseline")
        assert(path != null) { "未设置 jsmap.baseline（检查 composeApp/build.gradle.kts jvmTest 配置）" }
        val gz = File(path!!)
        assertTrue(gz.exists(), "committed 基线缺失: ${gz.absolutePath}")
        val bytes = KFlate.decompress(gz.readBytes(), Gzip(maxOutputSize = 200 * 1024 * 1024))
        val root = json.parseToJsonElement(bytes.decodeToString())
        val snaps = (root as kotlinx.serialization.json.JsonObject)["snapshots"] as JsonArray

        var checked = 0
        var maxRing = 0
        var multiPolygonSeen = 0
        for (snapEl in snaps) {
            val feats = (snapEl as kotlinx.serialization.json.JsonObject)["features"] as? JsonArray ?: continue
            for (featEl in feats) {
                val obj = featEl as kotlinx.serialization.json.JsonObject
                val geom = obj["geometry"] as? kotlinx.serialization.json.JsonObject ?: continue
                val type = (geom["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val coords = geom["coordinates"] ?: continue
                val rings = GeoJsonDecoder.allRings(coords)
                if (type == "MultiPolygon") multiPolygonSeen++
                // 每个多边形/线的外环必须是完整环（几十到上千点），不能是 1
                if (rings.isNotEmpty()) {
                    val first = rings.first()
                    assertTrue(first.size > 3, "环点数异常: type=$type size=${first.size}（P0-1 退化）")
                    maxRing = maxOf(maxRing, first.size)
                    checked++
                }
            }
            if (checked >= 200) break // 覆盖足够样本即可，避免测试过慢
        }
        assertTrue(checked >= 100, "校验样本不足: $checked")
        assertTrue(maxRing > 100, "最大环点数异常: $maxRing")
        assertTrue(multiPolygonSeen > 0, "未覆盖 MultiPolygon 飞地")
    }

    @Test
    fun syntheticPolygonAndMultiPolygon() {
        // Polygon: 一个三角形外环 → 应完整返回 3 点
        val polygon = json.parseToJsonElement(
            """{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,0]]]}"""
        ) as kotlinx.serialization.json.JsonObject
        val ring = GeoJsonDecoder.firstRing(polygon["coordinates"]!!)
        assertTrue(ring.size == 4, "Polygon 外环应 4 点，实际 ${ring.size}")

        // MultiPolygon: 两个 polygon → allRings 应返回 2 个环，不丢第二个（飞地）
        val multi = json.parseToJsonElement(
            """{"type":"MultiPolygon","coordinates":[[[[0,0],[1,0],[1,1],[0,0]]],[[[10,10],[11,10],[11,11],[10,10]]]]}"""
        ) as kotlinx.serialization.json.JsonObject
        val rings = GeoJsonDecoder.allRings(multi["coordinates"]!!)
        assertTrue(rings.size == 2, "MultiPolygon 应有 2 个环，实际 ${rings.size}")
        assertTrue(rings.all { it.size == 4 }, "每环应 4 点")
    }
}
