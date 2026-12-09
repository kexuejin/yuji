package app.yuji.atlas.core

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackGeometrySlice
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.model.GeoJsonDecoder
import app.yuji.atlas.map.ringSignature
import app.yuji.atlas.model.Geometry
import com.rafambn.kflate.KFlate
import com.rafambn.kflate.compression.Gzip
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerformanceOptimizationTest {

    @Test
    fun nativeGzipDecompressRoundTripsAndEnforcesLimit() {
        val original = "禹迹历史舆图测试数据".repeat(200).encodeToByteArray()
        val compressed = KFlate.compress(original, Gzip())
        val restored = gzipDecompress(compressed, maxOutputSize = 64 * 1024)
        assertEquals(original.decodeToString(), restored.decodeToString())
        assertEquals(0, gzipDecompress(ByteArray(0)).size)

        assertFailsWith<IllegalStateException> {
            gzipDecompress(compressed, maxOutputSize = 64)
        }
    }

    /**
     * Android assets 里的 composeResources 是「去掉 .gz 后缀 + 读取时透明解压」的：
     * 按去后缀路径读到的是明文 JSON，gzipDecompress 必须原样放行而不是抛异常。
     */
    @Test
    fun gzipDecompressPassesThroughAlreadyDecompressedBytes() {
        val plain = """{"schemaVersion":2}""".encodeToByteArray()
        assertFalse(looksGzipped(plain))
        assertEquals(plain.decodeToString(), gzipDecompress(plain).decodeToString())
        assertTrue(looksGzipped(KFlate.compress(plain, Gzip())))
    }

    @Test
    fun flatRingsAndCachedSignatureMatchLegacyDecoder() {
        val raw = """[[[108.94,34.26],[112.45,34.62],[113.65,34.76],[108.94,34.26]]]"""
        val element = Json.parseToJsonElement(raw)
        val geom = Geometry(type = "Polygon", coordinates = element)

        val legacyRings = GeoJsonDecoder.allRings(element)
        val flatRings = geom.flatRings()
        assertEquals(legacyRings.size, flatRings.size)
        val expectedFlat = legacyRings.single().flatMap { listOf(it.first, it.second) }
        assertEquals(expectedFlat, flatRings.single().toList())

        assertEquals(ringSignature(element), geom.ringSignature())
    }

    @Test
    fun installPackGeometriesOnlyEvictsOverlappingSnapshots() = runTest {
        val bundle = """
        {
          "snapshots": [
            {"name": "s_zhanguo", "from": -403, "to": -221, "features": []},
            {"name": "s_tang", "from": 618, "to": 907, "features": []}
          ],
          "lore": {}
        }
        """.trimIndent()
        val repo = AtlasRepository()
        assertTrue(repo.loadFromJsonText(bundle).isSuccess)
        assertTrue(repo.isSnapshotCached("s_zhanguo"))
        assertTrue(repo.isSnapshotCached("s_tang"))

        val tangPack = PackManifest(
            id = "tang-dao",
            version = 1,
            kind = PackKind.GEOMETRY,
            scope = PackScope(dynasties = listOf("tang"), from = 627, to = 755, dimensions = listOf(Dimension.GEOMETRY)),
            license = "GPL-3.0",
            priority = 30,
            merge = MergeMode.REPLACE,
        )
        repo.installPackGeometries(listOf(tangPack to listOf(PackGeometrySlice(627, 755, emptyList()))))

        // 战国快照不在唐代几何包年份区间内，不应被误淘汰
        assertTrue(repo.isSnapshotCached("s_zhanguo"))
        // 唐代快照与几何包区间重叠，必须淘汰以触发新政区生效
        assertFalse(repo.isSnapshotCached("s_tang"))
    }
}
