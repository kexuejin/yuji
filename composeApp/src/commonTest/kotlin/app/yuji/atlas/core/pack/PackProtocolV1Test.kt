package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackProtocolV1Test {

    private fun storeWith(entries: List<String>, manifests: Map<String, String>): PackStore {
        val index = """{"schemaVersion":1,"packs":[${entries.joinToString(",") { """{"id":"$it","path":"$it"}""" }}]}"""
        val assets = object : AssetSource {
            override val id: String = "test"
            override suspend fun read(path: String): ByteArray? = when (path) {
                PackStore.INDEX_PATH -> index.encodeToByteArray()
                else -> manifests.entries.firstOrNull { path == "${PackStore.PACKS_DIR}/${it.key}/manifest.json" }
                    ?.value?.encodeToByteArray()
            }
            override suspend fun list(prefix: String): List<String> = emptyList()
        }
        return PackStore(assets)
    }

    @Test
    fun `多优先级 OVERLAY 全部按升序叠加而不丢失低优先级包`() {
        val low = PackManifest(
            id = "wikidata-rel",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.RELATIONS)),
            license = "CC0-1.0",
            priority = 15,
            merge = MergeMode.OVERLAY,
        )
        val high = PackManifest(
            id = "tang-shi",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dynasties = listOf("tang"), dimensions = listOf(Dimension.RELATIONS)),
            license = "GPL-3.0",
            priority = 25,
            merge = MergeMode.OVERLAY,
        )
        val decision = PackResolver.select(listOf(high, low), "tang", 750, Dimension.RELATIONS)
        assertTrue(decision is PackResolver.Decision.Apply)
        assertEquals(listOf("wikidata-rel", "tang-shi"), (decision as PackResolver.Decision.Apply).winners.map { it.id })
    }

    @Test
    fun `跨包 dependencies 缺失时拒绝装载并在满足时放行`() = runTest {
        val baseManifest = """{
          "protocolVersion":1,"id":"tang-shi","version":1,"kind":"CONTENT",
          "scope":{"dynasties":["tang"],"dimensions":["EVENTS"]},"license":"GPL-3.0"
        }"""
        val addonManifest = """{
          "protocolVersion":1,"id":"tang-addon","version":1,"kind":"CONTENT",
          "dependencies":[{"id":"tang-shi","minVersion":1}],
          "scope":{"dynasties":["tang"],"dimensions":["RELATIONS"]},"license":"GPL-3.0"
        }"""

        val missingDep = storeWith(listOf("tang-addon"), mapOf("tang-addon" to addonManifest)).load()
        assertTrue(missingDep.packs.isEmpty())
        assertTrue(missingDep.rejected.single().reasons.any { "缺少前置依赖包 tang-shi" in it })

        val satisfied = storeWith(
            listOf("tang-shi", "tang-addon"),
            mapOf("tang-shi" to baseManifest, "tang-addon" to addonManifest),
        ).load()
        assertTrue(satisfied.rejected.isEmpty())
        assertEquals(listOf("tang-shi", "tang-addon"), satisfied.packs.map { it.id })
    }

    @Test
    fun `解压体积超 8 MiB 上限与非法文件路径被拒绝`() {
        val badSize = PackManifest(
            id = "oversized",
            version = 1,
            kind = PackKind.CONTENT,
            scope = PackScope(dimensions = listOf(Dimension.EVENTS)),
            license = "GPL-3.0",
            files = listOf(
                PackFile(
                    path = "../escape.json.gz",
                    dimension = "EVENTS",
                    sha256 = "0".repeat(64),
                    bytes = 100L,
                    uncompressedBytes = PackSchema.MAX_UNCOMPRESSED_FILE_BYTES + 1L,
                ),
            ),
        )
        val errs = PackResolver.validate(badSize)
        assertTrue(errs.any { "非法文件路径" in it })
        assertTrue(errs.any { "超出上限" in it })
    }

    @Test
    fun `清单与远端目录保留说明 作者与展示版本号元数据`() = runTest {
        val m = """{
          "protocolVersion":1,"id":"tang-shi","version":2,"versionName":"1.2.0",
          "title":"盛唐诗路专题包","summary":"一句摘要",
          "description":"详细史料说明","author":"禹迹社区","updatedAt":"2026-12-06",
          "homepage":"https://github.com/kexuejin/yuji",
          "kind":"CONTENT","scope":{"dynasties":["tang"],"dimensions":["EVENTS"]},"license":"GPL-3.0"
        }"""
        val loaded = storeWith(listOf("tang-shi"), mapOf("tang-shi" to m)).load()
        assertTrue(loaded.rejected.isEmpty())
        val pack = loaded.packs.single()
        assertEquals("1.2.0", pack.versionName)
        assertEquals("禹迹社区", pack.author)
        assertEquals("详细史料说明", pack.description)
        assertEquals("2026-12-06", pack.updatedAt)
        assertEquals("https://github.com/kexuejin/yuji", pack.homepage)
    }
}
