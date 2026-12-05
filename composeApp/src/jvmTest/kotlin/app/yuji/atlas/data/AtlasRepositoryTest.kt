package app.yuji.atlas.data

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AtlasRepositoryTest {

    private fun gz(text: String): ByteArray =
        ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        }.toByteArray()

    private val indexJson = buildString {
        append('[')
        listOf(900 to 1000, 1001 to 1100, 1101 to 1200, 1201 to 1300, 1301 to 1400, 1401 to 1500)
            .forEachIndexed { i, (from, to) ->
                if (i > 0) append(',')
                append("""{"name":"s$i","from":$from,"to":$to,"bbox":[100,20,120,40]}""")
            }
        append(']')
    }

    private val loreJson = """
        {"CHINESE_ERA_SPANS":[[960,"宋",1,"太祖","Taizu"]],
         "PLACE_LANDMARK_EVENTS":[{"id":"e1","year":960,"site":"开封","persons":["p1"]}],
         "PERSON_PROFILES":[{"key":"p1","zh":"赵匡胤"}],
         "GUQIN_TRACKS":[{"key":"liu_shui","zh":"流水","file":"liu_shui.mp3"}],
         "LICENSE_NOTE":"GPL-3.0","VENDOR_COMMIT":"7debb31"}
    """.trimIndent()

    private fun shard(featureCount: Int = 2): String =
        "[" + (1..featureCount).joinToString(",") {
            """{"type":"Feature","properties":{"layer":"region","title":"f$it"},"geometry":{"type":"Point","coordinates":[$it.0,30]}}"""
        } + "]"

    private class FakeFiles(val map: MutableMap<String, ByteArray>, val failOn: String? = null) {
        val reads = mutableMapOf<String, Int>()
        suspend fun read(path: String): ByteArray {
            reads[path] = (reads[path] ?: 0) + 1
            if (path == failOn) error("boom")
            return map[path] ?: error("missing $path")
        }
    }

    private fun files(): FakeFiles = FakeFiles(
        mutableMapOf(
            "files/atlas/lore.json.gz" to gz(loreJson),
            "files/atlas/snapshots/index.json.gz" to gz(indexJson),
        ).apply {
            (0..5).forEach { put("files/atlas/snapshots/s$it.json.gz", gz(shard())) }
        },
    )

    @Test
    fun loadsLoreAndIndexOnly() = runBlocking {
        val f = files()
        val repo = AtlasRepository(readBytes = f::read)
        assertTrue(repo.load().isSuccess)
        assertTrue(repo.isLoaded)
        assertEquals(6, repo.snapshots().size)
        // 启动不读任何快照几何
        assertTrue(f.reads.keys.none { it.contains("/s0.json.gz") })
        assertEquals("宋", repo.eraForYear(960)?.era)
    }

    @Test
    fun snapshotLookupUsesYearBounds() = runBlocking {
        val repo = AtlasRepository(readBytes = files()::read)
        repo.load()
        assertEquals("s0", repo.snapshotForYear(950)?.name)
        assertEquals("s0", repo.snapshotForYear(1000)?.name)
        assertEquals("s1", repo.snapshotForYear(1001)?.name)
        assertEquals(null, repo.snapshotForYear(100))
    }

    @Test
    fun snapshotGeometryIsCachedWithBoundedLru() = runBlocking {
        val f = files()
        val repo = AtlasRepository(readBytes = f::read)
        repo.load()
        repeat(2) { repo.loadSnapshot("s0") }
        assertEquals(1, f.reads["files/atlas/snapshots/s0.json.gz"])
        // 超过上限 4 片后，最早的 s0 必须被挤掉，再次读取要重新解压
        (1..4).forEach { repo.loadSnapshot("s$it") }
        repo.loadSnapshot("s0")
        assertEquals(2, f.reads["files/atlas/snapshots/s0.json.gz"])
    }

    @Test
    fun failureRollsBackToCleanState() = runBlocking {
        val repo = AtlasRepository(readBytes = FakeFiles(mutableMapOf(), failOn = "files/atlas/lore.json.gz")::read)
        assertTrue(repo.load().isFailure)
        assertFalse(repo.isLoaded)
        assertEquals(emptyList(), repo.snapshots())
    }

    @Test
    fun optionalFilesDoNotBreakLoading() = runBlocking {
        val repo = AtlasRepository(readBytes = files()::read)
        assertTrue(repo.load().isSuccess)
        assertEquals(1, repo.eventsForYear(960).size)
        assertEquals(1, repo.guqin().size)
        assertEquals("GPL-3.0", assertNotNull(repo.bundleForMeta()).license)
    }

    @Test
    fun schemaMismatchRejectsLoad() = runBlocking {
        val f = files()
        f.map["files/atlas/manifest.json"] = """{"schemaVersion":2}""".encodeToByteArray()
        val r = AtlasRepository(readBytes = f::read).load()
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("schema"))
    }

    @Test
    fun missingManifestIsTreatedAsLegacy() = runBlocking {
        val repo = AtlasRepository(readBytes = files()::read)
        assertTrue(repo.load().isSuccess)
    }
}
