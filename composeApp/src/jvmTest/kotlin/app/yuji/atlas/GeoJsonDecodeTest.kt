package app.yuji.atlas

import app.yuji.atlas.model.GeoJsonDecoder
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
        // 读 committed 分片（data/baseline 整包不入库，CI 上不存在——旧写法在 CI 必红）
        val dirProp = System.getProperty("jsmap.shards")
        val dir = if (dirProp != null) File(dirProp) else File("src/commonMain/composeResources/files/atlas/snapshots")
        assertTrue(dir.isDirectory, "分片目录缺失: ${dir.absolutePath}")
        val shards = dir.listFiles { f -> f.name.endsWith(".json.gz") }?.sortedBy { it.name } ?: emptyList()
        assertTrue(shards.size >= 200, "分片数异常: ${shards.size}")

        var checked = 0
        var maxRing = 0
        var multiPolygonSeen = 0
        var polygonSeen = 0
        for (shard in shards.take(24)) {
            val bytes = KFlate.decompress(shard.readBytes(), Gzip(maxOutputSize = 64 * 1024 * 1024))
            val root = json.parseToJsonElement(bytes.decodeToString()) as JsonArray
            for (featEl in root) {
                val obj = featEl as? kotlinx.serialization.json.JsonObject ?: continue
                val geom = obj["geometry"] as? kotlinx.serialization.json.JsonObject ?: continue
                val type = (geom["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val coords = geom["coordinates"] ?: continue
                val rings = GeoJsonDecoder.allRings(coords)
                if (type == "MultiPolygon") multiPolygonSeen++
                if (type == "Polygon") polygonSeen++
                // 每个多边形/线的外环必须是完整环（几十到上千点），不能是 1
                if (rings.isNotEmpty()) {
                    val first = rings.first()
                    assertTrue(first.size > 3, "环点数异常: type=$type size=${first.size}（P0-1 退化）")
                    maxRing = maxOf(maxRing, first.size)
                    checked++
                }
            }
        }
        assertTrue(checked > 100, "检查到的环太少: $checked")
        assertTrue(maxRing > 100, "最大环仅 $maxRing 点，疑似只读首点")
        assertTrue(polygonSeen + multiPolygonSeen > 0, "分片里没有面要素")
    }
}