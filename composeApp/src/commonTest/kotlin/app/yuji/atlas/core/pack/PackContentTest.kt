package app.yuji.atlas.core.pack

import app.yuji.atlas.core.InMemoryAssetSource
import app.yuji.atlas.model.LandmarkEvent
import com.rafambn.kflate.KFlate
import com.rafambn.kflate.compression.Gzip
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackContentTest {
    private fun event(id: String, year: Int, zh: String) =
        LandmarkEvent(id = id, year = year, zh = zh)

    private fun manifest(id: String, merge: MergeMode = MergeMode.OVERLAY) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = listOf("春秋"), dimensions = listOf(Dimension.EVENTS)),
        license = "GPL-3.0",
        merge = merge,
    )

    @Test
    fun reads_gzipped_events_inside_pack() = runTest {
        val json = """[{"id":"own:-230","year":-230,"zh":"秦灭韩"}]"""
        val gz = KFlate.compress(json.encodeToByteArray(), Gzip())
        val assets = InMemoryAssetSource(
            "test",
            mapOf("files/atlas/packs/chunqiu-detail/events.json.gz" to gz),
        )
        val events = PackContent(assets).events(manifest("chunqiu-detail"))
        assertEquals(1, events.size)
        assertEquals("own:-230", events.single().id)
    }

    @Test
    fun reads_gzipped_persons_inside_pack() = runTest {
        val json = """[{"key":"own_xihan_pe_jingdi","zh":"汉景帝","en":"Emperor Jing","dynastyKey":"xihan","span":[-188,-141],"aliases":["刘启"]}]"""
        val gz = KFlate.compress(json.encodeToByteArray(), Gzip())
        val assets = InMemoryAssetSource(
            "test",
            mapOf("files/atlas/packs/xihan-extra/persons.json.gz" to gz),
        )
        val persons = PackContent(assets).persons(manifest("xihan-extra"))
        assertEquals(1, persons.size)
        assertEquals("汉景帝", persons.single().zh)
        assertEquals(listOf(-188, -141), persons.single().span)
    }

    @Test
    fun missing_persons_file_is_empty_not_crash() = runTest {
        val assets = InMemoryAssetSource("test", emptyMap())
        assertTrue(PackContent(assets).persons(manifest("absent")).isEmpty())
    }

    @Test
    fun missing_events_file_is_empty_not_crash() = runTest {
        val assets = InMemoryAssetSource("test", emptyMap())
        assertTrue(PackContent(assets).events(manifest("absent")).isEmpty())
    }

    @Test
    fun overlay_adds_missing_ids_only() {
        val base = listOf(event("up:1", 700, "旧"), event("up:2", 755, "安史"))
        val extra = listOf(event("up:2", 755, "安史改"), event("own:1", 755, "新增"))
        val merged = ContentMerge.merge(base, extra, MergeMode.OVERLAY)
        assertEquals(listOf("up:1", "up:2", "own:1"), merged.map { it.id })
        assertEquals("安史", merged[1].zh) // overlay 不覆盖已有内容
    }

    @Test
    fun override_replaces_same_id_and_appends_new() {
        val base = listOf(event("up:1", 700, "旧"))
        val extra = listOf(event("up:1", 700, "新"), event("own:1", 701, "补"))
        val merged = ContentMerge.merge(base, extra, MergeMode.OVERRIDE)
        assertEquals(listOf("up:1", "own:1"), merged.map { it.id })
        assertEquals("新", merged[0].zh)
    }

    @Test
    fun replace_uses_extra_only() {
        val base = listOf(event("up:1", 700, "旧"))
        val extra = listOf(event("own:1", 701, "新"))
        assertEquals(listOf("own:1"), ContentMerge.merge(base, extra, MergeMode.REPLACE).map { it.id })
    }
}
